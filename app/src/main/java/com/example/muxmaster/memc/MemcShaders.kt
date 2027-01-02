package com.example.muxmaster.memc

/**
 * MEMC GLSL ES 3.0 shader'ları (v4: iki yönlü hareket alanı). Tüm hesap GPU'da yapılır.
 *
 * İki ayrı alan hesaplanır, her biri GERÇEK bir karenin ızgarasında (nesne sınırları bilinen yerde):
 *   Fc(x) : sonraki karedeki x noktasının önceki karedeki yeri  -> Cur(x) ~= Prev(x + Fc)
 *   Fp(x) : önceki karedeki x noktasının sonraki karedeki yeri  -> Prev(x) ~= Cur(x + Fp)
 * Ara karede t anındaki v vektörü (Fc yönünde): önceki kare x + v*t, sonraki kare x - v*(1-t).
 * Tüm vektörler UV birimindedir.
 */
internal object MemcShaders {
    private const val HEADER = """#version 300 es
precision highp float;
precision highp sampler2D;
"""

    const val VERTEX = HEADER + """
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aUv;
out vec2 vUv;
void main() {
    gl_Position = vec4(aPos, 0.0, 1.0);
    vUv = aUv;
}
"""

    const val VERTEX_OES = HEADER + """
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aUv;
uniform mat4 uTexMatrix;
out vec2 vUv;
void main() {
    gl_Position = vec4(aPos, 0.0, 1.0);
    vUv = (uTexMatrix * vec4(aUv, 0.0, 1.0)).xy;
}
"""

    private const val COLOR_FILTERS = """
uniform vec4 uColorA; // (brightness, contrast, saturation, gammaExp)
uniform vec4 uColorB; // (hueRad, enabled, 0, 0)
vec3 applyColorFilters(vec3 c) {
    if (uColorB.y < 0.5) return c;
    c = clamp(c + uColorA.x, 0.0, 1.0);
    c = clamp((c - 0.5) * uColorA.y + 0.5, 0.0, 1.0);
    float luma = dot(c, vec3(0.2126, 0.7152, 0.0722));
    c = clamp(mix(vec3(luma), c, uColorA.z), 0.0, 1.0);
    float h = uColorB.x;
    if (abs(h) > 0.001) {
        float cosA = cos(h);
        float sinA = sin(h);
        vec3 k = vec3(0.57735027);
        c = clamp(c * cosA + cross(k, c) * sinA + k * dot(k, c) * (1.0 - cosA), 0.0, 1.0);
    }
    c = pow(max(c, vec3(0.0)), vec3(uColorA.w));
    return clamp(c, 0.0, 1.0);
}
"""

    private const val MV_CODEC = """
uniform int uHalfFloat;
vec4 mvEncode(vec2 v) {
    if (uHalfFloat == 1) return vec4(v, 0.0, 1.0);
    // RGBA8 yedeği: her bileşen 16 bit (doğrusal filtrelemeyle uyumlu)
    vec2 e = clamp(v + 0.5, 0.0, 1.0) * 255.0;
    vec2 hi = floor(e);
    vec2 lo = e - hi;
    return vec4(hi.x / 255.0, lo.x, hi.y / 255.0, lo.y);
}
vec2 mvDecode(vec4 c) {
    if (uHalfFloat == 1) return c.xy;
    return vec2(c.r + c.g / 255.0, c.b + c.a / 255.0) - 0.5;
}
"""

    const val COPY_OES = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform samplerExternalOES uTex;
""" + COLOR_FILTERS + """
void main() {
    fragColor = vec4(applyColorFilters(texture(uTex, vUv).rgb), 1.0);
}
"""

    const val BLIT = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uTex;
""" + COLOR_FILTERS + """
void main() {
    fragColor = vec4(applyColorFilters(texture(uTex, vUv).rgb), 1.0);
}
"""


    /**
     * Analiz piramidi: R = luma, G/B = renk farkı (kenar kılavuzu), A = geçerlilik.
     * Alan ortalamalı küçültme (tek örnekli küçültme gürültü/moiré üretip MV'yi bozar).
     */
    const val LUMA_DOWN = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uTex;
uniform vec2 uDstTexel;
uniform int uTaps;
uniform int uFromRgb;
void main() {
    vec4 sum = vec4(0.0);
    float n = float(uTaps);
    for (int j = 0; j < uTaps; j++) {
        for (int i = 0; i < uTaps; i++) {
            vec2 o = (vec2(float(i), float(j)) + 0.5) / n - 0.5;
            sum += texture(uTex, vUv + o * uDstTexel);
        }
    }
    sum /= n * n;
    if (uFromRgb == 1) {
        float y = dot(sum.rgb, vec3(0.2126, 0.7152, 0.0722));
        sum = vec4(y, (sum.b - y) * 0.5389 + 0.5, (sum.r - y) * 0.635 + 0.5, 1.0);
    }
    fragColor = sum;
}
"""

    /**
     * Genel (kamera) hareketi, 1. adım: 33x33 aday vektörün hatası.
     * Adımlar merkeze yakın yarım texel (ince desende doğru kayma bulunur), uzakta 1.5 texel
     * (+-16 texel aralık). Kısa vektöre öncelik: tekrarlı desende "katlanmış" kayma seçilmez.
     */
    const val GLOBAL_OFFSET = """
vec2 globalOffset(vec2 k) {
    vec2 a = abs(k);
    return sign(k) * mix(a * 0.5, 4.0 + (a - 8.0) * 1.5, step(8.0, a));
}
"""

    const val GLOBAL_COST = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uPrev;
uniform sampler2D uCurr;
uniform vec2 uTexel;
""" + GLOBAL_OFFSET + """
void main() {
    vec2 d = globalOffset(vec2(ivec2(gl_FragCoord.xy) - 16));
    vec2 v = d * uTexel;
    float s = 0.0;
    for (int y = 0; y < 18; y++) {
        for (int x = 0; x < 32; x++) {
            vec2 q = (vec2(float(x), float(y)) + 0.5) / vec2(32.0, 18.0);
            s += min(abs(texture(uPrev, q + v * 0.5).r - texture(uCurr, q - v * 0.5).r), 0.2);
        }
    }
    s = s / 576.0 + 0.0009 * min(length(d), 14.0);
    float e = clamp(s * 4.0, 0.0, 1.0) * 255.0;
    fragColor = vec4(floor(e) / 255.0, fract(e), 0.0, 1.0);
}
"""

    /**
     * Genel hareket, 2. adım: en düşük hatalı aday + parabol ile alt-piksel (1x1 çıktı).
     * Tekrarlı desende (dama, parmaklık, pencere dizisi) uzak birkaç kayma neredeyse aynı puanı alır;
     * puanı en iyiye çok yakın olanlardan önceki kare çiftinin kamera hareketine en yakını seçilir.
     */
    const val GLOBAL_PICK = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uCost;
uniform vec2 uTexel;
uniform sampler2D uPrevGlobal;
uniform int uHasPrev;
""" + MV_CODEC + GLOBAL_OFFSET + """
float cost(ivec2 p) {
    vec4 c = texelFetch(uCost, clamp(p, ivec2(0), ivec2(32)), 0);
    return c.r + c.g / 255.0;
}
void main() {
    float best = 1e9;
    ivec2 bc = ivec2(16);
    for (int y = 0; y < 33; y++) {
        for (int x = 0; x < 33; x++) {
            float s = cost(ivec2(x, y));
            if (s < best) {
                best = s;
                bc = ivec2(x, y);
            }
        }
    }
    if (cost(ivec2(16)) < best * 1.35 + 0.002) {
        fragColor = mvEncode(vec2(0.0));
        return;
    }
    if (uHasPrev == 1) {
        vec2 was = mvDecode(texelFetch(uPrevGlobal, ivec2(0), 0)) / uTexel;
        float limit = best * 1.1 + 0.0015;
        float nearest = length(globalOffset(vec2(bc - 16)) - was);
        ivec2 sc = bc;
        for (int y = 0; y < 33; y++) {
            for (int x = 0; x < 33; x++) {
                float s = cost(ivec2(x, y));
                if (s > limit) continue;
                float dist = length(globalOffset(vec2(ivec2(x, y) - 16)) - was);
                if (dist > nearest - 1.0) continue;
                // Yalnızca ayrı bir vadi dibi (komşularından düşük) aday olabilir
                if (s <= cost(ivec2(x - 1, y)) && s <= cost(ivec2(x + 1, y))
                    && s <= cost(ivec2(x, y - 1)) && s <= cost(ivec2(x, y + 1))) {
                    nearest = dist;
                    sc = ivec2(x, y);
                }
            }
        }
        bc = sc;
        best = cost(bc);
    }
    float l = cost(bc - ivec2(1, 0)), r = cost(bc + ivec2(1, 0));
    float d = cost(bc - ivec2(0, 1)), u = cost(bc + ivec2(0, 1));
    vec2 k = vec2(bc - 16);
    float dx = l + r - 2.0 * best, dy = d + u - 2.0 * best;
    if (dx > 0.0001) k.x += clamp(0.5 * (l - r) / dx, -0.5, 0.5);
    if (dy > 0.0001) k.y += clamp(0.5 * (d - u) / dy, -0.5, 0.5);
    fragColor = mvEncode(globalOffset(k) * uTexel);
}
"""

    /**
     * Sabit katman (gömülü altyazı / logo) sayacı.
     * R: "tohum" = yerinde duran keskin kenar, kamera hareketiyle AÇIKLANAMIYOR.
     * G: piksel kaç kare çiftidir hiç değişmiyor.
     * Birkaç kare boyunca sürmesi gerekir; tesadüfi eşleşmeler maskelenmez.
     */
    const val OVERLAY = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uPrev;
uniform sampler2D uCurr;
uniform sampler2D uState;     // önceki çiftin sayacı
uniform sampler2D uGlobal;
uniform vec2 uTexel;
uniform int uHasState;
""" + MV_CODEC + """
float dif(vec3 a, vec3 b) {
    vec3 d = abs(a - b);
    return max(d.x, max(d.y, d.z));
}
void main() {
    vec3 c = texture(uCurr, vUv).rgb;
    if (dif(texture(uPrev, vUv).rgb, c) > 0.035) {
        fragColor = vec4(0.0, 0.0, 0.0, 1.0);
        return;
    }
    vec2 st = uHasState == 1 ? texture(uState, vUv).rg : vec2(0.0);
    float l = texture(uCurr, vUv - vec2(uTexel.x, 0.0)).r, r = texture(uCurr, vUv + vec2(uTexel.x, 0.0)).r;
    float d = texture(uCurr, vUv - vec2(0.0, uTexel.y)).r, u = texture(uCurr, vUv + vec2(0.0, uTexel.y)).r;
    float edge = max(max(abs(l - c.x), abs(r - c.x)), max(abs(u - c.x), abs(d - c.x)));
    vec2 g = mvDecode(texture(uGlobal, vec2(0.5)));
    float seed = 0.0;
    if (edge > 0.12 && length(g / uTexel) > 0.75 && abs(texture(uPrev, vUv + g).r - c.x) > 0.08) seed = 1.0;
    // Doğrulanmış yazı pikseli hiç değişmediği sürece doğrulanmış kalır (değişince G yukarıda sıfırlanır)
    float s = seed > 0.5 ? min(st.r + 0.4, 1.0) : (st.r > 0.6 ? st.r : st.r * 0.85);
    fragColor = vec4(s, min(st.g + 0.4, 1.0), 0.0, 1.0);
}
"""

    /**
     * Sabit katmanı analiz görüntülerinden çıkarır (A = 0): blok eşleştirme yazıyı görmez,
     * arkasındaki arka planın hareketini yazı bozamaz.
     */
    const val OVERLAY_APPLY = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 outPrev;
layout(location = 1) out vec4 outCurr;
uniform sampler2D uPrev;
uniform sampler2D uCurr;
uniform sampler2D uState;
uniform vec2 uTexel;
void main() {
    float valid = 1.0;
    if (texture(uState, vUv).g > 0.6) {
        float seed = 0.0;
        for (int y = -2; y <= 2; y++) {
            for (int x = -2; x <= 2; x++) {
                seed = max(seed, texture(uState, vUv + vec2(float(x), float(y)) * uTexel).r);
            }
        }
        if (seed > 0.6) valid = 0.0;
    }
    outPrev = vec4(texture(uPrev, vUv).rgb, valid);
    outCurr = vec4(texture(uCurr, vUv).rgb, valid);
}
"""

    /**
     * Kademeli blok eşleştirme, TEK YÖNLÜ: uA(x) ~= uR(x + v). İki yön için dokular yer değiştirir.
     * Referans bloğu bir kez okunur, her aday yalnızca karşı kareyi okur.
     * uStage: 0 = kaba arama, 1 = orta, 2 = ince + alt-piksel, 3 = komşu yayılımı.
     */
    const val MATCH = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uA;         // hedef (R luma, A geçerlilik)
uniform sampler2D uR;         // aranan kare
uniform sampler2D uPred;      // kaba kademe (yayılımda: kendisi)
uniform sampler2D uTemporal;  // önceki kare çiftinin aynı yönlü alanı
uniform sampler2D uGlobal;
uniform vec2 uTexel;          // bu kademedeki luma texel boyu
uniform vec2 uPredTexel;
uniform float uGlobalSign;
uniform sampler2D uOther;     // diğer yönün orta kademe alanı
uniform int uHasOther;
uniform int uStage;
uniform int uHasTemporal;
""" + MV_CODEC + """
float aY[16];
vec2 aC[16];
float aW[16];
int nSamples;
float spacing;
vec2 bestV;
float bestC;
vec2 predV;
vec2 globalV;

float sad(vec2 v) {
    float s = 0.0, n = 0.0;
    int side = nSamples == 16 ? 4 : 3;
    float mid = float(side - 1) * 0.5;
    for (int i = 0; i < nSamples; i++) {
        vec2 o = (vec2(float(i % side), float(i / side)) - mid) * spacing * uTexel;
        vec4 r = texture(uR, vUv + o + v);
        float w = aW[i] * r.a;
        // Renk de karşılaştırılır: aynı parlaklıktaki farklı renkli yüzeyler birbirine eşlenmez
        // (GB aynı doku okumasında gelir, ek okuma yok)
        vec2 dc = abs(aC[i] - r.gb);
        s += w * min(abs(aY[i] - r.r) + 2.0 * (dc.x + dc.y), 0.35);
        n += w;
    }
    return n > 2.5 ? s / n : 0.08;
}

float contrast;
float lambda;   // keskin dokuda hata farkları büyük: ceza da büyümeli

float penalty(vec2 v) {
    float smoothW = uStage == 0 ? 0.008 : 0.016;
    return lambda * (smoothW * min(length((v - predV) / uTexel), 4.0) / 4.0
        + 0.008 * min(length((v - globalV) / uTexel), 2.0) / 2.0
        + 0.0015 * min(length((v - globalV) / uTexel), 14.0));
}

vec2 field(sampler2D s, vec2 p) {
    vec2 n = vec2(textureSize(s, 0));
    return mvDecode(texture(s, (floor(p * n) + 0.5) / n));
}

void consider(vec2 v) {
    if (length((v - bestV) / uTexel) < 0.2) return;
    float c = sad(v) + penalty(v);
    if (c < bestC) {
        bestC = c;
        bestV = v;
    }
}

void main() {
    nSamples = uStage >= 2 ? 9 : 16;
    // Blok ayak izi: kaba/orta geniş (belirsizlik az), ince dar (kenarda hale az),
    // yayılım geniş (komşudan gelen yanlış vektör küçük pencerede tutunamaz)
    spacing = uStage >= 2 ? 1.0 : 1.5;
    if (uStage == 3) spacing = 2.0;
    int side = uStage >= 2 ? 3 : 4;
    float mid = float(side - 1) * 0.5;
    float total = 0.0, lo = 1.0, hi = 0.0;
    for (int i = 0; i < nSamples; i++) {
        vec2 o = (vec2(float(i % side), float(i / side)) - mid) * spacing * uTexel;
        vec4 a = texture(uA, vUv + o);
        aY[i] = a.r;
        aC[i] = a.gb;
        aW[i] = a.a;
        total += a.a;
        lo = min(lo, a.r);
        hi = max(hi, a.r);
    }
    contrast = hi - lo;
    lambda = 0.4 + 2.0 * contrast;
    globalV = uGlobalSign * mvDecode(texture(uGlobal, vec2(0.5)));
    if (total < 2.5) {
        // Blok tamamen sabit yazının altında: arkadaki arka plan kamerayla hareket eder
        fragColor = mvEncode(globalV);
        return;
    }
    vec2 p0 = vec2(0.0), pl = vec2(0.0), pr = vec2(0.0), pd = vec2(0.0), pu = vec2(0.0);
    if (uStage == 0) {
        predV = uHasTemporal == 1 ? mvDecode(texture(uTemporal, vUv)) : globalV;
    } else {
        p0 = field(uPred, vUv);
        pl = field(uPred, vUv - vec2(uPredTexel.x, 0.0));
        pr = field(uPred, vUv + vec2(uPredTexel.x, 0.0));
        pd = field(uPred, vUv - vec2(0.0, uPredTexel.y));
        pu = field(uPred, vUv + vec2(0.0, uPredTexel.y));
        if (uHasOther == 1 && contrast < 0.04) {
            // Düz bölge: iki yön aynı başlangıçtan gelsin ki birbirini doğrulayabilsin
            p0 = -field(uOther, vUv);
            pl = -field(uOther, vUv - vec2(uPredTexel.x, 0.0));
            pr = -field(uOther, vUv + vec2(uPredTexel.x, 0.0));
            pd = -field(uOther, vUv - vec2(0.0, uPredTexel.y));
            pu = -field(uOther, vUv + vec2(0.0, uPredTexel.y));
        }
        predV = max(min(p0, max(min(pl, pr), min(max(pl, pr), pu))), min(max(p0, max(min(pl, pr), min(max(pl, pr), pu))), pd));
    }

    bestV = uStage == 3 ? p0 : vec2(0.0);
    bestC = sad(bestV) + penalty(bestV);

    if (uStage == 3) {
        // Yayılım: komşuların bulduğu iyi vektörleri dene (3DRS ilkesi)
        if (bestC > 0.018 || length((p0 - predV) / uTexel) > 0.75) {
            consider(pl);
            consider(pr);
            consider(pd);
            consider(pu);
            consider(mvDecode(texture(uPred, vUv + uPredTexel * vec2(3.0, 3.0))));
            consider(mvDecode(texture(uPred, vUv + uPredTexel * vec2(-3.0, -3.0))));
            consider(mvDecode(texture(uPred, vUv + uPredTexel * vec2(7.0, 0.0))));
            consider(mvDecode(texture(uPred, vUv - uPredTexel * vec2(7.0, 0.0))));
            consider(mvDecode(texture(uPred, vUv + uPredTexel * vec2(0.0, 7.0))));
            consider(mvDecode(texture(uPred, vUv - uPredTexel * vec2(0.0, 7.0))));
            consider(globalV);
        }
    } else {
        // Durağan blok: arama yapma (GPU tasarrufu + titreşim yok)
        if (sad(vec2(0.0)) < 0.0045) {
            fragColor = mvEncode(vec2(0.0));
            return;
        }
        if (uHasTemporal == 1) consider(mvDecode(texture(uTemporal, vUv)));
        consider(globalV);
        if (uStage == 0) {
            // +-4 texel: çift adımlarla tara, en iyisinin çevresini tek adımla düzelt
            // (daha büyük hareket için zamansal ve kamera adayları var)
            for (int y = -2; y <= 2; y++) {
                for (int x = -2; x <= 2; x++) consider(vec2(float(x), float(y)) * 2.0 * uTexel);
            }
        } else {
            consider(predV);
            consider(p0);
            consider(pl);
            consider(pr);
            consider(pd);
            consider(pu);
        }
        vec2 c0 = bestV;
        if (uStage == 0) {
            for (int y = -1; y <= 1; y++) {
                for (int x = -1; x <= 1; x++) consider(c0 + vec2(float(x), float(y)) * uTexel);
            }
        } else {
            consider(c0 + vec2(uTexel.x, 0.0));
            consider(c0 - vec2(uTexel.x, 0.0));
            consider(c0 + vec2(0.0, uTexel.y));
            consider(c0 - vec2(0.0, uTexel.y));
        }
        if (uStage == 0) {
            // Kaba kademede küçük hareket yarım texel: kamera hareketi çevresi de denenir
            for (int y = -1; y <= 1; y++) {
                for (int x = -1; x <= 1; x++) consider(globalV + vec2(float(x), float(y)) * 0.5 * uTexel);
            }
        }
    }

    if (uStage >= 2) {
        // Alt-piksel hassasiyet (yavaş kaydırmalarda titremeyi önler)
        vec2 base = bestV;
        float m = sad(base);
        if (m > 0.004) {
            vec2 ex = vec2(uTexel.x * 0.5, 0.0);
            vec2 ey = vec2(0.0, uTexel.y * 0.5);
            float l = sad(base - ex), r = sad(base + ex);
            float d = sad(base - ey), u = sad(base + ey);
            float dx = max(l, r) - min(min(l, r), m);
            float dy = max(d, u) - min(min(d, u), m);
            if (dx > 0.0001) bestV.x += clamp(0.5 * (l - r) / dx, -1.0, 1.0) * ex.x;
            if (dy > 0.0001) bestV.y += clamp(0.5 * (d - u) / dy, -1.0, 1.0) * ey.y;
        }
    }
    fragColor = mvEncode(bestV);
}
"""

    /**
     * İleri-geri tutarlılık: bir noktadan gidip geri dönünce başa gelmiyorsa o nokta karşı
     * karede kapalıdır (occlusion) ya da eşleşme yanlıştır. R: Fc güveni, G: Fp güveni.
     */
    const val CHECK = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uPrev;
uniform sampler2D uCurr;
uniform sampler2D uFc;
uniform sampler2D uFp;
uniform vec2 uTexel;
""" + MV_CODEC + """
vec2 field(sampler2D s, vec2 p) {
    vec2 n = vec2(textureSize(s, 0));
    return mvDecode(texture(s, (floor(p * n) + 0.5) / n));
}
float reliability(sampler2D a, sampler2D b, vec2 v, vec2 back) {
    vec4 me = texture(a, vUv);
    float err = length((v + back) / uTexel);
    float res = 0.0, lo = me.r, hi = me.r;
    for (int i = 0; i < 4; i++) {
        vec2 o = vec2(i < 2 ? (i == 0 ? -1.0 : 1.0) : 0.0, i >= 2 ? (i == 2 ? -1.0 : 1.0) : 0.0) * uTexel;
        vec3 sa = texture(a, vUv + o).rgb;
        float s = sa.r;
        vec3 d = abs(sa - texture(b, vUv + v + o).rgb);
        res += d.x + d.y + d.z;
        lo = min(lo, s);
        hi = max(hi, s);
    }
    vec3 dm = abs(me.rgb - texture(b, vUv + v).rgb);
    res = (res + dm.x + dm.y + dm.z) / 5.0;
    float r = (1.0 - smoothstep(1.0, 2.5, err)) * (1.0 - smoothstep(0.025, 0.09, res - 0.08 * (hi - lo)));
    // Dokusuz blokta eşleşme anlamsız: komşu kenarların vektörü baskın olsun
    r *= 0.15 + 0.85 * smoothstep(0.015, 0.06, hi - lo);
    vec2 p = vUv + v;
    if (p.x < 0.0 || p.y < 0.0 || p.x > 1.0 || p.y > 1.0) r *= 0.3;
    return r * me.a;
}
void main() {
    vec2 vc = mvDecode(texture(uFc, vUv));
    vec2 vp = mvDecode(texture(uFp, vUv));
    float rc = reliability(uCurr, uPrev, vc, field(uFp, vUv + vc));
    float rp = reliability(uPrev, uCurr, vp, field(uFc, vUv + vp));
    fragColor = vec4(rc, rp, 0.0, 1.0);
}
"""

    /**
     * Güvenilmez (kapanan/açılan/dokusuz) vektörleri doldur: yalnızca AYNI RENKTEKİ güvenilir
     * komşulardan. Açılan arka plan böylece nesnenin değil arka planın hareketini alır.
     */
    const val FILL = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 outMv;
layout(location = 1) out vec4 outRel;
uniform sampler2D uMv;
uniform sampler2D uRel;
uniform sampler2D uGuide;     // alanın ait olduğu karenin analiz görüntüsü
uniform vec2 uTexel;
uniform vec2 uMvTexel;
uniform float uStep;
uniform vec4 uChannel;
uniform sampler2D uGlobal;
uniform float uGlobalSign;
""" + MV_CODEC + """
void main() {
    float mine = dot(texture(uRel, vUv), uChannel);
    vec4 center = texture(uMv, vUv);
    if (mine > 0.75) {
        outMv = center;
        outRel = vec4(mine * uChannel.rgb, 1.0);
        return;
    }
    vec3 g = texture(uGuide, vUv).rgb;
    vec2 gm = uGlobalSign * mvDecode(texture(uGlobal, vec2(0.5)));
    vec2 v[9];
    float w[9];
    float best = 0.0;
    int k = 0;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            vec2 q = vUv + vec2(float(x), float(y)) * uMvTexel * uStep;
            v[k] = mvDecode(texture(uMv, q));
            vec4 s = texture(uGuide, q);
            vec3 d = s.rgb - g;
            float r = dot(texture(uRel, q), uChannel);
            w[k] = r * r * exp(-(abs(d.x) + 1.5 * (abs(d.y) + abs(d.z))) * 14.0) * s.a
                + (x == 0 && y == 0 ? 0.02 : 0.0) + 0.0005;
            w[k] /= 1.0 + 0.25 * min(length((v[k] - gm) / uTexel), 4.0);
            best = max(best, w[k]);
            k++;
        }
    }
    vec2 pick = v[4];
    float pickD = 1e9;
    for (int i = 0; i < 9; i++) {
        if (w[i] < best * 0.1) continue;
        float s = 0.0;
        for (int j = 0; j < 9; j++) s += w[j] * min(length((v[i] - v[j]) / uTexel), 6.0);
        if (s < pickD) {
            pickD = s;
            pick = v[i];
        }
    }
    outMv = mvEncode(pick);
    outRel = vec4(max(mine, min(sqrt(best) * 0.85, 0.8)) * uChannel.rgb, 1.0);
}
"""

    /**
     * 2x yoğun alana renk kılavuzlu büyütme: vektör sınırı görüntüdeki nesne kenarına oturur,
     * iki farklı hareket asla ortalanmaz (ağırlıklı vektör medyanı).
     */
    const val UPSAMPLE = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uMv;
uniform sampler2D uRel;
uniform sampler2D uGuide;
uniform vec2 uTexel;
uniform vec2 uMvSize;
uniform vec4 uChannel;
uniform sampler2D uRef;       // alanın gösterdiği karşı kare
""" + MV_CODEC + """
void main() {
    vec2 t = 1.0 / uMvSize;
    vec2 base = (floor(vUv * uMvSize) + 0.5) * t;
    vec2 v[9];
    vec2 lo = vec2(1e9), hi = vec2(-1e9);
    int k = 0;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            v[k] = mvDecode(texture(uMv, base + vec2(float(x), float(y)) * t));
            lo = min(lo, v[k]);
            hi = max(hi, v[k]);
            k++;
        }
    }
    if (length((hi - lo) / uTexel) < 0.6) {
        fragColor = mvEncode(mvDecode(texture(uMv, vUv)));
        return;
    }
    vec3 g = texture(uGuide, vUv).rgb;
    float w[9];
    float best = 0.0;
    k = 0;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            vec2 q = base + vec2(float(x), float(y)) * t;
            vec4 s = texture(uGuide, q);
            vec3 d = s.rgb - g;
            vec2 sp = (q - vUv) * uMvSize;
            w[k] = exp(-(abs(d.x) + 1.5 * (abs(d.y) + abs(d.z))) * 16.0 - dot(sp, sp) * 0.7)
                * (0.1 + dot(texture(uRel, q), uChannel)) * (0.2 + 0.8 * s.a);
            best = max(best, w[k]);
            k++;
        }
    }
    vec2 pick = v[4];
    float pickD = 1e9;
    for (int i = 0; i < 9; i++) {
        if (w[i] < best * 0.15) continue;
        float s = 0.0;
        for (int j = 0; j < 9; j++) s += w[j] * min(length((v[i] - v[j]) / uTexel), 6.0);
        if (s < pickD) {
            pickD = s;
            pick = v[i];
        }
    }
    // Sınır inceltme: blok eşleştirme nesneyi birkaç piksel "şişirir". Komşu vektörler,
    // yalnızca merkezle AYNI RENKTEKİ piksellerle yeniden sınanır (uyarlanır destek ağırlığı).
    vec3 ay[9];
    float aw[9];
    float wsum = 0.0;
    for (int i = 0; i < 9; i++) {
        vec2 o = (vec2(float(i % 3), float(i / 3)) - 1.0) * uTexel * 1.25;
        vec4 s = texture(uGuide, vUv + o);
        ay[i] = s.rgb;
        vec3 d = s.rgb - g;
        aw[i] = exp(-(abs(d.x) + 1.5 * (abs(d.y) + abs(d.z))) * 18.0) * s.a;
        wsum += aw[i];
    }
    if (wsum > 0.5) {
        vec2 tried[4];
        int nt = 0;
        float bc = 1e9;
        vec2 bm = pick;
        for (int c = 0; c < 10; c++) {
            vec2 cand = c == 9 ? pick : v[c];
            bool seen = false;
            for (int j = 0; j < 4; j++) {
                if (j < nt && length((cand - tried[j]) / uTexel) < 1.0) seen = true;
            }
            if (seen || nt >= 4) continue;
            tried[nt++] = cand;
            float e = 0.0;
            for (int i = 0; i < 9; i++) {
                vec2 o = (vec2(float(i % 3), float(i / 3)) - 1.0) * uTexel * 1.25;
                vec3 d = abs(ay[i] - texture(uRef, vUv + o + cand).rgb);
                e += aw[i] * min(d.x + d.y + d.z, 0.3);
            }
            e /= wsum;
            e += 0.002 * min(length((cand - pick) / uTexel), 4.0);
            if (e < bc) {
                bc = e;
                bm = cand;
            }
        }
        // Hiçbir aday tutmuyorsa nokta karşı karede kapalıdır: renk kılavuzlu oylama kalır
        if (bc < 0.07) pick = bm;
    }
    fragColor = mvEncode(pick);
}
"""

    /**
     * Sahne kesmesi / eşleşmeyen alan ölçüsü (mipmap ortalaması).
     * Eşik yerel dokuya göre ölçeklenir: ince detaylı sahneler yanlışlıkla kesme sayılmaz.
     */
    const val STAT = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uPrev;
uniform sampler2D uCurr;
uniform sampler2D uMv;
uniform sampler2D uMask;      // A = 0: sabit yazı
uniform vec2 uTexel;
""" + MV_CODEC + """
void main() {
    vec2 b = vUv;
    vec2 a = vUv + mvDecode(texture(uMv, vUv));
    float act = max(
        abs(texture(uCurr, b + vec2(uTexel.x, 0.0)).r - texture(uCurr, b - vec2(uTexel.x, 0.0)).r),
        abs(texture(uCurr, b + vec2(0.0, uTexel.y)).r - texture(uCurr, b - vec2(0.0, uTexel.y)).r)
    );
    float res = abs(texture(uPrev, a).r - texture(uCurr, b).r);
    float overlay = 0.0;
    for (int y = -1; y <= 1; y += 2) {
        for (int x = -1; x <= 1; x += 2) {
            overlay = max(overlay, 1.0 - texture(uMask, vUv + vec2(float(x), float(y)) / 256.0).a);
        }
    }
    fragColor = vec4(step(0.07 + 0.25 * act, res), overlay, 0.0, 1.0);
}
"""

    /**
     * Ara ana yansıtma (her çıkış karesi için, küçük çözünürlükte).
     * Her nokta için aday vektörler denenir: aday, her iki karede o karenin KENDİ alanıyla
     * doğrulanıyor mu? Doğrulayan karelerden örnek alınır:
     *   iki kare de doğruluyor -> görünür nesne; yalnız biri -> açılan/kapanan alan (tek kare).
     * Halenin asıl çözümü budur: kapalı taraftan hiç örnek alınmaz.
     * Çıkış 0: vektör. Çıkış 1: R sonraki karenin ağırlığı, G güven.
     */
    const val PROJECT = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 outMv;
layout(location = 1) out vec4 outWeight;
uniform sampler2D uPrev;      // analiz görüntüsü (A = 0: sabit yazı)
uniform sampler2D uCurr;
uniform sampler2D uFc;
uniform sampler2D uFp;
uniform sampler2D uGlobal;
uniform sampler2D uStat;
uniform vec2 uTexel;
uniform float uT;
""" + MV_CODEC + """
vec2 g;
vec2 seen[4];
int nSeen;
vec2 bestV;
float bestS;
float bestP;
float bestC;
float bestText;   // seçilen aday sabit yazıya değiyor mu

bool inside(vec2 p) {
    return p.x >= 0.0 && p.y >= 0.0 && p.x <= 1.0 && p.y <= 1.0;
}

// Alan texel merkezinden okunur: iki hareketin ortalaması olan sahte "ara vektör" oluşmaz
vec2 field(sampler2D s, vec2 p) {
    vec2 n = vec2(textureSize(s, 0));
    return mvDecode(texture(s, (floor(p * n) + 0.5) / n));
}

void consider(vec2 v) {
    for (int i = 0; i < 4; i++) {
        if (i < nSeen && length((v - seen[i]) / uTexel) < 0.6) return;
    }
    if (nSeen < 4) seen[nSeen++] = v;
    vec2 a = vUv + v * uT;
    vec2 b = vUv - v * (1.0 - uT);
    float len = length(v / uTexel);
    float lim = 1.0 + 0.08 * min(len, 20.0);
    float visP = 0.0, visC = 0.0;
    vec4 sp = texture(uPrev, a), sc = texture(uCurr, b);
    if (inside(a)) visP = (1.0 - smoothstep(lim, lim + 2.0, length((field(uFp, a) + v) / uTexel))) * sp.a;
    if (inside(b)) visC = (1.0 - smoothstep(lim, lim + 2.0, length((field(uFc, b) - v) / uTexel))) * sc.a;
    float photo = abs(sp.r - sc.r) + abs(sp.g - sc.g) + abs(sp.b - sc.b);
    float both = min(visP, visC);
    if (both > 0.3 && photo > 0.1) {
        float nearP = 0.0, nearC = 0.0;
        for (int i = 0; i < 4; i++) {
            vec2 o = vec2(float((i & 1) * 2 - 1), float((i >> 1) * 2 - 1)) * uTexel * 3.0;
            nearP = max(nearP, length((field(uFp, a + o) + v) / uTexel));
            nearC = max(nearC, length((field(uFc, b + o) - v) / uTexel));
        }
        if (nearP > nearC + 2.0) visP *= 0.1;
        else if (nearC > nearP + 2.0) visC *= 0.1;
    }
    float score = visP + visC + 0.3 * both - 3.0 * min(photo, 0.3) * max(both, 0.15)
        + 0.06 * min(length((v - g) / uTexel), 4.0) / 4.0;
    if (score > bestS) {
        bestS = score;
        bestV = v;
        bestP = visP;
        bestC = visC;
        bestText = step(min(sp.a, sc.a), 0.6);
    }
}

void main() {
    g = mvDecode(texture(uGlobal, vec2(0.5)));
    nSeen = 0;
    bestS = -1e9;
    bestV = g;
    bestP = 0.0;
    bestC = 0.0;
    bestText = 0.0;
    if (textureLod(uStat, vec2(0.5), 6.0).r > 0.3) {
        // Sahne kesmesi / izlenemeyen hareket: dokunulmamış, zamana en yakın gerçek kare
        outMv = mvEncode(vec2(0.0));
        outWeight = vec4(uT <= 0.52 ? 0.0 : 1.0, 0.0, 0.0, 1.0);
        return;
    }
    vec2 c0 = field(uFc, vUv);
    vec2 p0 = -field(uFp, vUv);
    consider(field(uFc, vUv - c0 * (1.0 - uT)));
    consider(-field(uFp, vUv + p0 * uT));
    consider(c0);
    consider(p0);
    // Kendi boyundan hızlı hareket eden nesne (el, kol): vektörü yakın çevrede ara
    vec2 r = uTexel * 9.0;
    consider(field(uFc, vUv + vec2(r.x, r.y)));
    consider(-field(uFp, vUv + vec2(-r.x, -r.y)));
    consider(field(uFc, vUv + vec2(-r.x, r.y)));
    consider(-field(uFp, vUv + vec2(r.x, -r.y)));
    consider(g);

    float wp = bestP * (1.0 - uT), wc = bestC * uT;
    float w = (wp + wc) > 0.02 ? wc / (wp + wc) : step(0.5, uT);
    float conf = max(bestP, bestC);
    outMv = mvEncode(bestV);
    // Yazı yakını: seçilen örnekler ya da çevredeki ~60 piksel (istatistik dokusunun 1. mip'i)
    float text = max(bestText, step(0.001, textureLod(uStat, vUv, 1.0).g));
    outWeight = vec4(w, text, conf, 1.0);
}
"""

    /**
     * Yansıtılan alanın temizliği: tek tek sapan texel'ler (ekranda keskin kenarlı küçük
     * bloklar olarak görünür) 5 noktalı (artı biçiminde) vektör medyanıyla giderilir.
     * Vektör ve ağırlığı birlikte taşınır. Ağırlığın B kanalı: hareket sınırı bayrağı.
     */
    const val SMOOTH = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 outMv;
layout(location = 1) out vec4 outWeight;
uniform sampler2D uMv;
uniform sampler2D uWeight;
uniform vec2 uTexel;
""" + MV_CODEC + """
void main() {
    vec2 v[5];
    vec2 lo = vec2(1e9), hi = vec2(-1e9);
    for (int k = 0; k < 5; k++) {
        vec2 o = k == 0 ? vec2(0.0, -1.0) : (k == 1 ? vec2(-1.0, 0.0) : (k == 2 ? vec2(0.0) : (k == 3 ? vec2(1.0, 0.0) : vec2(0.0, 1.0))));
        v[k] = mvDecode(texture(uMv, vUv + o * uTexel));
        lo = min(lo, v[k]);
        hi = max(hi, v[k]);
    }
    int pick = 2;
    if (length((hi - lo) / uTexel) > 0.6) {
        float best = 1e9;
        for (int i = 0; i < 5; i++) {
            float s = i == 2 ? -0.8 : 0.0;    // merkez hafif öncelikli (ince yapılar silinmesin)
            for (int j = 0; j < 5; j++) s += min(length((v[i] - v[j]) / uTexel), 3.0);
            if (s < best) {
                best = s;
                pick = i;
            }
        }
    }
    vec2 q = vUv + (pick == 0 ? vec2(0.0, -1.0) : (pick == 1 ? vec2(-1.0, 0.0) : (pick == 2 ? vec2(0.0) : (pick == 3 ? vec2(1.0, 0.0) : vec2(0.0, 1.0))))) * uTexel;
    outMv = mvEncode(v[pick]);
    // B: bu texel bir hareket sınırında mı (çıkış geçişi buna göre vektör okur)
    vec4 wq = texture(uWeight, q);
    outWeight = vec4(wq.r, wq.g, length((hi - lo) / uTexel) > 1.5 ? 1.0 : 0.0, wq.a);
}
"""

    /**
     * Ara kare (tam çözünürlük). Vektör ve görünürlük PROJECT geçişinden gelir;
     * burada yalnızca net örnekleme ve sabit yazı koruması yapılır.
     */
    const val INTERPOLATE = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uPrevFull;
uniform sampler2D uCurrFull;
uniform sampler2D uMv;        // yansıtılmış vektör
uniform sampler2D uWeight;
uniform sampler2D uOverlay;   // analiz görüntüsü: A = 0 sabit yazı
uniform float uT;
uniform vec2 uFullSize;
uniform int uSharp;
""" + MV_CODEC + COLOR_FILTERS + """
// 5 örnekli Catmull-Rom: kesirli kaydırmada bilineer yumuşamayı önler
vec3 sharpSample(sampler2D tex, vec2 uv) {
    vec2 p = uv * uFullSize;
    vec2 c = floor(p - 0.5) + 0.5;
    vec2 f = p - c;
    vec2 w0 = f * (-0.5 + f * (1.0 - 0.5 * f));
    vec2 w1 = 1.0 + f * f * (-2.5 + 1.5 * f);
    vec2 w2 = f * (0.5 + f * (2.0 - 1.5 * f));
    vec2 w3 = f * f * (-0.5 + 0.5 * f);
    vec2 w12 = w1 + w2;
    vec2 t0 = (c - 1.0) / uFullSize;
    vec2 t12 = (c + w2 / w12) / uFullSize;
    vec2 t3 = (c + 2.0) / uFullSize;
    float a = w12.x * w0.y, b = w0.x * w12.y, m = w12.x * w12.y, d = w3.x * w12.y, e = w12.x * w3.y;
    vec3 s = textureLod(tex, vec2(t12.x, t0.y), 0.0).rgb * a
           + textureLod(tex, vec2(t0.x, t12.y), 0.0).rgb * b
           + textureLod(tex, vec2(t12.x, t12.y), 0.0).rgb * m
           + textureLod(tex, vec2(t3.x, t12.y), 0.0).rgb * d
           + textureLod(tex, vec2(t12.x, t3.y), 0.0).rgb * e;
    return clamp(s / (a + b + m + d + e), 0.0, 1.0);
}

float maxDiff(vec3 a, vec3 b) {
    vec3 d = abs(a - b);
    return max(d.r, max(d.g, d.b));
}

bool inside(vec2 p) {
    return p.x >= 0.0 && p.y >= 0.0 && p.x <= 1.0 && p.y <= 1.0;
}

// Tek örnekli netleştirilmiş çift doğrusal: koordinat texel merkezine doğru bükülür
vec3 quickSample(sampler2D s, vec2 uv) {
    vec2 q = uv * uFullSize - 0.5;
    vec2 f = fract(q);
    f = mix(f, f * f * (3.0 - 2.0 * f), 0.6);
    return textureLod(s, (floor(q) + 0.5 + f) / uFullSize, 0.0).rgb;
}

void main() {
    // t = 0.5'te küçük zamanlama oynamaları kare seçimini değiştirmesin
    bool usePrev = uT <= 0.52;
    // Hareket sınırında vektör ve ağırlık AYNI texel'den okunur (iki hareket/iki taraf karışmaz)
    vec2 size = vec2(textureSize(uMv, 0));
    vec2 at = (floor(vUv * size) + 0.5) / size;
    vec3 wt = texture(uWeight, at).rgb;   // r: sonraki karenin ağırlığı, g: yakında sabit yazı, b: sınır
    // Sınır dışında vektör çift doğrusal okunur (döndürme/yakınlaşmada basamak oluşmaz), sınırda en yakın
    vec2 v = mvDecode(texture(uMv, wt.b > 0.5 ? at : vUv));
    float w = wt.x;

    vec2 a = vUv + v * uT;
    vec2 b = vUv - v * (1.0 - uT);
    bool textA = false, textB = false;
    if (wt.y > 0.5) {
        // Yalnızca sabit yazı/logo çevresinde (başka yerde bu okumalar hiç yapılmaz)
        if (texture(uOverlay, vUv).a < 0.7) {
            vec3 p0 = textureLod(uPrevFull, vUv, 0.0).rgb;
            vec3 c0 = textureLod(uCurrFull, vUv, 0.0).rgb;
            if (maxDiff(p0, c0) < 0.09) {
                // Sabit yazı/logo: kaydırılmaz
                fragColor = vec4(applyColorFilters(usePrev ? p0 : c0), 1.0);
                return;
            }
        }
        // Örnek sabit yazının üstüne düşüyorsa o taraf kullanılmaz (arka plana yazı sürüklenmez)
        textA = texture(uOverlay, a).a < 0.75 && maxDiff(textureLod(uPrevFull, a, 0.0).rgb, textureLod(uCurrFull, a, 0.0).rgb) < 0.09;
        textB = texture(uOverlay, b).a < 0.75 && maxDiff(textureLod(uPrevFull, b, 0.0).rgb, textureLod(uCurrFull, b, 0.0).rgb) < 0.09;
        if (textA && !textB) w = 1.0;
        if (textB && !textA) w = 0.0;
    }
    if (!inside(a) && inside(b)) w = 1.0;
    if (!inside(b) && inside(a)) w = 0.0;

    if (length(v * uFullSize) < 0.35 && !textA && !textB) {
        vec3 p0 = textureLod(uPrevFull, vUv, 0.0).rgb;
        vec3 c0 = textureLod(uCurrFull, vUv, 0.0).rgb;
        // Gerçekten durağansa (iki kare aynı) zamana yakın kare; değilse görünür taraf
        vec3 still = maxDiff(p0, c0) < 0.06 ? (usePrev ? p0 : c0) : mix(p0, c0, smoothstep(0.3, 0.7, w));
        fragColor = vec4(applyColorFilters(still), 1.0);
        return;
    }
    // Ağır basan kare tam net (5 örnek), diğeri tek örnekle (yarı yarıya karışımda ikisi de
    // tam net); payı sıfır olan hiç okunmaz
    bool currMain = w > 0.5 || (w == 0.5 && !usePrev);
    // Yavaş harekette göz ayrıntıyı seçer: iki kare de tam net. Hızlı harekette tek örnek yeter.
    bool both = uSharp == 1 && abs(w - 0.5) < 0.06 && dot(v * uFullSize, v * uFullSize) < 64.0;
    vec3 p, c;
    if (currMain) {
        c = (uSharp == 1) ? sharpSample(uCurrFull, b) : textureLod(uCurrFull, b, 0.0).rgb;
        p = both ? sharpSample(uPrevFull, a)
            : (w < 0.99 ? quickSample(uPrevFull, a) : c);
    } else {
        p = (uSharp == 1) ? sharpSample(uPrevFull, a) : textureLod(uPrevFull, a, 0.0).rgb;
        c = both ? sharpSample(uCurrFull, b)
            : (w > 0.01 ? quickSample(uCurrFull, b) : p);
    }
    // İki örnek uyuşmuyorsa (vektör tam değil) yarı yarıya karıştırma: çift kenar yerine
    // zamana yakın karenin net görüntüsü ağır basar
    float disagree = smoothstep(0.05, 0.25, maxDiff(p, c));
    w = mix(w, smoothstep(0.3, 0.7, w), disagree);
    vec3 moved = mix(p, c, w);
    if (textA && textB) moved = usePrev ? texture(uPrevFull, vUv).rgb : texture(uCurrFull, vUv).rgb;
    fragColor = vec4(applyColorFilters(moved), 1.0);
}
"""
}
