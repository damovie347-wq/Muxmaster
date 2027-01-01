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
uniform highp int uHalfFloat;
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

    /** Genel hareket, 2. adım: en düşük hatalı aday + parabol ile alt-piksel (1x1 çıktı). */
    const val GLOBAL_PICK = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uCost;
uniform vec2 uTexel;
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
     * Sabit katmanı analiz görüntülerinden çıkarır (A = 0): hareket araması yazıyı görmez,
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

    /** Anchor görüntüsünün gradyanı (yarım merkezi fark, 0.5 kaydırmalı). Ters bileşimli arama için. */
    const val GRADIENT = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uTex;
uniform vec2 uTexel;
void main() {
    float l = texture(uTex, vUv - vec2(uTexel.x, 0.0)).r, r = texture(uTex, vUv + vec2(uTexel.x, 0.0)).r;
    float d = texture(uTex, vUv - vec2(0.0, uTexel.y)).r, u = texture(uTex, vUv + vec2(0.0, uTexel.y)).r;
    fragColor = vec4(0.5 * (r - l) + 0.5, 0.5 * (u - d) + 0.5, 0.0, 1.0);
}
"""

    /**
     * Yama araması (yoğun ters arama ilkesi). Her çıkış texel'i 8x8 piksellik bir yamadır.
     * 1) Aday vektörler denenir (ortalaması çıkarılmış fark: karanlık/soluk bölgede de çalışır),
     * 2) en iyisi gradyan inişiyle alt-piksel hassasiyetine indirilir.
     * uStage: 0 = geniş kaba arama, 1 = kaba kademeden başlatma, 2 = komşu yayılımı.
     * Sonuç: A(x) ~= R(x + v)
     */
    const val SEARCH = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uA;         // hedef (R luma, A geçerlilik)
uniform sampler2D uGrad;      // hedefin gradyanı
uniform sampler2D uR;         // aranan kare
uniform sampler2D uInit;      // kademe 1: kaba yoğun alan, kademe 2: aynı kademenin yama alanı
uniform sampler2D uTemporal;  // önceki kare çiftinin aynı yönlü alanı
uniform sampler2D uGlobal;
uniform vec2 uTexel;          // bu kademenin texel boyu
uniform vec2 uPatchTexel;     // yama ızgarasının texel boyu
uniform float uGlobalSign;
uniform int uStage;
uniform int uRescue;          // 1: başarısız yamada geniş arama (orta kademe)
uniform int uHasTemporal;
uniform int uIters;
""" + MV_CODEC + """
float T[16];
vec2 g[16];
float W[16];
float R[16];
float mT;
float wSum;
vec2 pos[16];
vec2 predV;
vec2 globalV;
vec2 bestV;
float bestC;

float cost(vec2 v) {
    float mR = 0.0;
    for (int i = 0; i < 16; i++) {
        R[i] = textureLod(uR, pos[i] + v, 0.0).r;
        mR += W[i] * R[i];
    }
    mR /= wSum;
    float s = 0.0;
    for (int i = 0; i < 16; i++) s += W[i] * min(abs((R[i] - mR) - (T[i] - mT)), 0.25);
    // Parlaklık farkı küçük bir cezayla sayılır: düz bölgede farklı tonlar eşleşmesin
    return s / wSum + 0.35 * min(abs(mR - mT), 0.2);
}

float farW;      // yalnız kör (kaba) aramada: uzak vektöre hafif ceza

float penalty(vec2 v) {
    float far = length((v - globalV) / uTexel);
    return 0.0022 * min(length((v - predV) / uTexel), 4.0) + 0.0009 * min(far, 6.0) + farW * min(far, 12.0);
}

void consider(vec2 v) {
    if (length((v - bestV) / uTexel) < 0.3) return;
    float c = cost(v) + penalty(v);
    if (c < bestC) {
        bestC = c;
        bestV = v;
    }
}

vec2 vecAt(sampler2D s, vec2 p) {
    return mvDecode(textureLod(s, p, 0.0));
}

// Ters bileşimli Gauss-Newton, ortalaması çıkarılmış. m = H^-1. Dönen: xy vektör, z hata.
vec3 refine(vec2 v0, vec3 m) {
    vec2 v = v0;
    float start = cost(v);
    for (int it = 0; it < uIters; it++) {
        float mR = 0.0;
        for (int i = 0; i < 16; i++) {
            R[i] = textureLod(uR, pos[i] + v, 0.0).r;
            mR += W[i] * R[i];
        }
        mR /= wSum;
        vec2 b = vec2(0.0);
        for (int i = 0; i < 16; i++) b += W[i] * g[i] * clamp((R[i] - mR) - (T[i] - mT), -0.25, 0.25);
        vec2 step_ = vec2(m.z * b.x - m.y * b.y, m.x * b.y - m.y * b.x);   // texel biriminde
        float len = length(step_);
        if (len > 1.0) step_ /= len;
        v -= step_ * uTexel;
        if (len < 0.03) break;
    }
    float end = cost(v);
    if (end > start || length((v - v0) / uTexel) > 3.0) return vec3(v0, start);
    return vec3(v, end);
}

void main() {
    wSum = 0.0;
    mT = 0.0;
    for (int i = 0; i < 16; i++) {
        pos[i] = vUv + (vec2(float(i & 3), float(i >> 2)) * 2.0 - 3.0) * uTexel;
        vec4 a = textureLod(uA, pos[i], 0.0);
        T[i] = a.r;
        W[i] = a.a;
        wSum += a.a;
        mT += a.a * a.r;
    }
    globalV = uGlobalSign * mvDecode(texture(uGlobal, vec2(0.5)));
    if (wSum < 2.5) {
        // Yama tümüyle sabit yazının altında: arkadaki görüntü kamerayla hareket eder
        fragColor = mvEncode(globalV);
        return;
    }
    mT /= wSum;
    farW = uStage == 0 ? 0.0009 : 0.0;
    float tLo = 1.0, tHi = 0.0;
    for (int i = 0; i < 16; i++) {
        tLo = min(tLo, T[i]);
        tHi = max(tHi, T[i]);
    }

    if (uStage == 0) {
        predV = uHasTemporal == 1 ? vecAt(uTemporal, vUv) : globalV;
        bestV = predV;
        bestC = cost(bestV) + penalty(bestV);
        consider(vec2(0.0));
        consider(globalV);
        // +-8 texel, iki adımla; sonra en iyinin çevresi tek adımla.
        // Dokusuz yamada (düz alan, kaba seviyede eriyen ince desen) geniş arama anlamsızdır.
        if (tHi - tLo > 0.045) {
            for (int y = -4; y <= 4; y++) {
                for (int x = -4; x <= 4; x++) consider(vec2(float(x), float(y)) * 2.0 * uTexel);
            }
        }
        vec2 c0 = bestV;
        for (int y = -1; y <= 1; y++) {
            for (int x = -1; x <= 1; x++) consider(c0 + vec2(float(x), float(y)) * uTexel);
        }
    } else if (uStage == 1) {
        predV = vecAt(uInit, vUv);
        bestV = predV;
        bestC = cost(bestV) + penalty(bestV);
        vec2 r = uPatchTexel * 1.5;
        consider(vecAt(uInit, vUv + vec2(r.x, 0.0)));
        consider(vecAt(uInit, vUv - vec2(r.x, 0.0)));
        consider(vecAt(uInit, vUv + vec2(0.0, r.y)));
        consider(vecAt(uInit, vUv - vec2(0.0, r.y)));
        if (uHasTemporal == 1) consider(vecAt(uTemporal, vUv));
        consider(globalV);
        consider(vec2(0.0));
        // Kurtarma araması: hiçbir aday tutmuyorsa (kaba seviyede kaybolan küçük, hızlı nesne)
        // bu seviyede geniş ve seyrek aranır. Yalnız başarısız yamalarda çalışır.
        if (uRescue == 1 && bestC > 0.07 && tHi - tLo > 0.15) {
            vec2 keepV = bestV;
            float keepC = bestC;
            for (int y = -3; y <= 3; y++) {
                for (int x = -3; x <= 3; x++) consider(globalV + vec2(float(x), float(y)) * 4.0 * uTexel);
            }
            vec2 c1 = bestV;
            for (int y = -1; y <= 1; y++) {
                for (int x = -1; x <= 1; x++) consider(c1 + vec2(float(x), float(y)) * 1.5 * uTexel);
            }
            // Ancak belirgin biçimde daha iyiyse kabul edilir (rastlantısal uzak eşleşme alınmaz)
            if (bestC > 0.6 * keepC) {
                bestV = keepV;
                bestC = keepC;
            }
        }
    } else {
        vec2 p = uPatchTexel;
        vec2 self = vecAt(uInit, vUv);
        vec2 l = vecAt(uInit, vUv - vec2(p.x, 0.0)), r = vecAt(uInit, vUv + vec2(p.x, 0.0));
        vec2 d = vecAt(uInit, vUv - vec2(0.0, p.y)), u = vecAt(uInit, vUv + vec2(0.0, p.y));
        // Komşuların bileşen medyanı: tek başına sapan yama cezalanır
        predV = max(min(l, r), min(max(l, r), self));
        predV = max(min(predV, d), min(max(predV, d), u));
        bestV = self;
        bestC = cost(bestV) + penalty(bestV);
        consider(l);
        consider(r);
        consider(d);
        consider(u);
        consider(predV);
        consider(vecAt(uInit, vUv + p * vec2(3.0, 1.0)));
        consider(vecAt(uInit, vUv - p * vec2(3.0, 1.0)));
        consider(vecAt(uInit, vUv + p * vec2(-1.0, 3.0)));
        consider(vecAt(uInit, vUv - p * vec2(-1.0, 3.0)));
    }

    // Gradyan inişi (ters bileşimli Gauss-Newton, ortalaması çıkarılmış)
    vec2 gm = vec2(0.0);
    for (int i = 0; i < 16; i++) {
        g[i] = textureLod(uGrad, pos[i], 0.0).rg - 0.5;
        gm += W[i] * g[i];
    }
    gm /= wSum;
    float hxx = 0.0, hxy = 0.0, hyy = 0.0;
    for (int i = 0; i < 16; i++) {
        g[i] -= gm;
        hxx += W[i] * g[i].x * g[i].x;
        hxy += W[i] * g[i].x * g[i].y;
        hyy += W[i] * g[i].y * g[i].y;
    }
    // Küçük düzenleyici: tek yönlü kenarda (açıklık sorunu) kenar boyunca kaymasın
    float reg = 0.00004 * wSum + 0.02 * (hxx + hyy);
    hxx += reg;
    hyy += reg;
    float det = hxx * hyy - hxy * hxy;
    vec3 m = vec3(hxx, hxy, hyy) / det;
    // Tekrarlı desen (şerit, kafes): birkaç periyot ötedeki vektör de tam oturur. Kamera
    // vektöründen başlayan iniş bir çözüm buluyorsa ve yama ikisinin farkı kadar kaydırılmış
    // kendisiyle neredeyse aynıysa ayırt edilemezler -> küçük hareket seçilir.
    // Yalnız güçlü kontrastta: koyu/soluk bölgede "kendine benzerlik" anlamsızdır.
    if (uStage != 0 && tHi - tLo > 0.28 && length((bestV - globalV) / uTexel) > 2.5) {
        vec3 c = refine(globalV, m);
        if (c.z < 0.2) {
            float self = 0.0;
            vec2 shift = bestV - c.xy;
            for (int i = 0; i < 16; i++) self += abs(T[i] - textureLod(uA, pos[i] + shift, 0.0).r);
            if (self / 16.0 < 0.13 * (tHi - tLo)) bestV = c.xy;
        }
    }
    vec3 v = refine(bestV, m);
    fragColor = mvEncode(v.xy);
}
"""

    /**
     * Yama vektörlerinden yoğun alan: her piksel, onu örten yamaların vektörlerini kendi
     * fotometrik hatasına göre ağırlıklandırır. Nesne sınırı görüntüdeki kenara oturur,
     * geçişler blok yerine yumuşaktır.
     */
    const val DENSIFY = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uPatch;
uniform sampler2D uA;
uniform sampler2D uR;
uniform vec2 uTexel;
""" + MV_CODEC + """
void main() {
    ivec2 n = textureSize(uPatch, 0);
    vec2 p = vUv * vec2(n) - 0.5;
    ivec2 base = ivec2(floor(p));
    vec2 f = p - vec2(base);
    vec3 a = textureLod(uA, vUv, 0.0).rgb;
    vec2 sum = vec2(0.0);
    float total = 0.0;
    for (int j = 0; j < 2; j++) {
        for (int i = 0; i < 2; i++) {
            ivec2 q = clamp(base + ivec2(i, j), ivec2(0), n - 1);
            vec2 v = mvDecode(texelFetch(uPatch, q, 0));
            vec3 d = abs(textureLod(uR, vUv + v, 0.0).rgb - a);
            float err = d.x + 0.5 * (d.y + d.z) + 0.012;
            float bw = (i == 0 ? 1.0 - f.x : f.x) * (j == 0 ? 1.0 - f.y : f.y) + 0.06;
            float w = bw / (err * err);
            sum += w * v;
            total += w;
        }
    }
    fragColor = mvEncode(sum / total);
}
"""

    /**
     * Yoğun alanın temizliği: aynı renkteki komşuların ağırlıklı vektör medyanı.
     * Az dokulu bölgedeki sapmaları giderir; renk sınırını (nesne kenarını) aşmaz.
     */
    const val REGULARIZE = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uMv;
uniform sampler2D uGuide;
uniform vec2 uTexel;
uniform float uStep;
""" + MV_CODEC + """
void main() {
    vec4 g = textureLod(uGuide, vUv, 0.0);
    vec2 v[9];
    float w[9];
    vec2 lo = vec2(1e9), hi = vec2(-1e9);
    int k = 0;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            v[k] = mvDecode(textureLod(uMv, vUv + vec2(float(x), float(y)) * uTexel * uStep, 0.0));
            lo = min(lo, v[k]);
            hi = max(hi, v[k]);
            k++;
        }
    }
    if (length((hi - lo) / uTexel) < 0.5) {
        fragColor = mvEncode(v[4]);
        return;
    }
    k = 0;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            vec3 d = textureLod(uGuide, vUv + vec2(float(x), float(y)) * uTexel * uStep, 0.0).rgb - g.rgb;
            w[k] = 0.02 + exp(-(abs(d.x) + 1.5 * (abs(d.y) + abs(d.z))) * 14.0);
            k++;
        }
    }
    vec2 pick = v[4];
    float pickD = 1e9;
    for (int i = 0; i < 9; i++) {
        float s = 0.0;
        for (int j = 0; j < 9; j++) s += w[j] * min(length((v[i] - v[j]) / uTexel), 6.0);
        if (s < pickD) {
            pickD = s;
            pick = v[i];
        }
    }
    // Medyana yakın komşuların ortalaması: basamaksız, alt-piksel düzgün alan
    vec2 sum = vec2(0.0);
    float total = 0.0;
    for (int j = 0; j < 9; j++) {
        float near = w[j] * max(0.0, 1.0 - length((v[j] - pick) / uTexel) / 1.5);
        sum += near * v[j];
        total += near;
    }
    fragColor = mvEncode(total > 0.0 ? sum / total : pick);
}
"""

    /**
     * İleri-geri tutarlılık. Bir noktadan gidip geri dönünce başa gelmiyorsa o nokta karşı
     * karede kapalıdır (occlusion) ya da eşleşme yanlıştır.
     * R/G: Fc / Fp güveni.  B/A: Fc / Fp fotometrik hatası (sıçratmada öncelik için).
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
vec2 one(sampler2D a, sampler2D b, vec2 v, sampler2D other) {
    vec2 back = mvDecode(texture(other, vUv + v));
    float err = length((v + back) / uTexel);
    vec4 me = texture(a, vUv);
    vec3 d = abs(me.rgb - texture(b, vUv + v).rgb);
    float res = d.x + 0.5 * (d.y + d.z);
    // Komşuluk farkı: ince kenarda yarım piksellik hata büyük fark gibi görünmesin
    float act = abs(texture(a, vUv + vec2(uTexel.x, 0.0)).r - texture(a, vUv - vec2(uTexel.x, 0.0)).r)
        + abs(texture(a, vUv + vec2(0.0, uTexel.y)).r - texture(a, vUv - vec2(0.0, uTexel.y)).r);
    res = max(res - 0.35 * act, 0.0);
    float r = (1.0 - smoothstep(0.7 + 0.04 * length(v / uTexel), 2.0 + 0.08 * length(v / uTexel), err))
        * (1.0 - smoothstep(0.04, 0.14, res));
    vec2 p = vUv + v;
    if (p.x < 0.0 || p.y < 0.0 || p.x > 1.0 || p.y > 1.0) r *= 0.3;
    return vec2(r * me.a, clamp(res * 3.0, 0.0, 1.0));
}
void main() {
    vec2 c = one(uCurr, uPrev, mvDecode(texture(uFc, vUv)), uFp);
    vec2 p = one(uPrev, uCurr, mvDecode(texture(uFp, vUv)), uFc);
    fragColor = vec4(c.x, p.x, c.y, p.y);
}
"""

    /**
     * Güvenilmez (kapanan/açılan) vektörleri doldur: yalnızca AYNI RENKTEKİ güvenilir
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
uniform float uStep;
uniform vec4 uChannel;
uniform sampler2D uGlobal;
uniform float uGlobalSign;
""" + MV_CODEC + """
void main() {
    float mine = dot(texture(uRel, vUv), uChannel);
    vec4 center = texture(uMv, vUv);
    if (mine > 0.6) {
        outMv = center;
        outRel = vec4(mine * uChannel.rgb, 1.0);
        return;
    }
    vec3 g = texture(uGuide, vUv).rgb;
    vec2 own = mvDecode(center);
    vec2 gm = uGlobalSign * mvDecode(texture(uGlobal, vec2(0.5)));
    float best = 0.0;
    vec2 v[8];
    float w[8];
    for (int k = 0; k < 8; k++) {
        vec2 dir = vec2(float((k < 4 ? k : k + 1) % 3 - 1), float((k < 4 ? k : k + 1) / 3 - 1));
        vec2 q = vUv + dir * uTexel * uStep;
        v[k] = mvDecode(texture(uMv, q));
        vec4 s = texture(uGuide, q);
        vec3 d = s.rgb - g;
        float r = dot(texture(uRel, q), uChannel);
        w[k] = r * r * exp(-(abs(d.x) + 1.5 * (abs(d.y) + abs(d.z))) * 14.0) * s.a;
        // Kapanan alan arka plana aittir; arka plan çoğunlukla kamerayla hareket eder
        w[k] /= 1.0 + 0.12 * min(length((v[k] - gm) / uTexel), 12.0);
        best = max(best, w[k]);
    }
    if (best < 0.004) {
        outMv = center;
        outRel = vec4(mine * uChannel.rgb, 1.0);
        return;
    }
    // Ağırlıklı vektör medyanı: iki farklı hareket ortalanmaz
    vec2 pick = own;
    float pickD = 1e9;
    for (int i = 0; i < 8; i++) {
        if (w[i] < best * 0.25) continue;
        float s = 0.0;
        for (int j = 0; j < 8; j++) s += w[j] * min(length((v[i] - v[j]) / uTexel), 8.0);
        if (s < pickD) {
            pickD = s;
            pick = v[i];
        }
    }
    outMv = mvEncode(pick);
    outRel = vec4(max(mine, min(sqrt(best), 0.62)) * uChannel.rgb, 1.0);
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
     * Ara ana sıçratma: analiz ızgarasının yarı sıklığında bir ağ çizilir, her köşe kendi vektörüyle
     * t anındaki yerine taşınır. Derinlik = güvenilmezlik; çakışmada iki karede de tutarlı olan
     * (öndeki) yüzey kalır. Ağ delik bırakmaz; geçişler blok değil, süreklidir.
     */
    const val SPLAT_VERTEX = HEADER + """
uniform sampler2D uFlow;
uniform sampler2D uRel;
uniform vec4 uChannel;        // güven kanalı
uniform vec4 uErrChannel;     // fotometrik hata kanalı
uniform ivec2 uGrid;
uniform float uScale;         // vektörün t anına kadar uygulanan payı
uniform float uSign;          // çıkış vektörü Fc yönünde
out vec2 vMv;
out float vQuality;
out vec2 vSrc;
""" + MV_CODEC + """
void main() {
    ivec2 g = ivec2(gl_VertexID >> 1, gl_InstanceID + (gl_VertexID & 1));
    ivec2 last = uGrid - 1;
    // Ağ, analiz ızgarasının yarı sıklığındadır; her köşe alanın bir texel'ini olduğu gibi okur
    ivec2 size = textureSize(uFlow, 0);
    ivec2 px = (g * (size - 1) + last / 2) / last;
    vec2 flow = mvDecode(texelFetch(uFlow, px, 0));
    vec4 rel = texelFetch(uRel, px, 0);
    float quality = dot(rel, uChannel);
    float err = dot(rel, uErrChannel);
    vec2 uv = vec2(g) / vec2(last);
    vec2 p = uv + flow * uScale;
    // Kenar köşeleri ekran kenarında kalır: ağ her zaman bütün alanı örter
    if (g.x == 0) p.x = min(p.x, 0.0);
    if (g.x == last.x) p.x = max(p.x, 1.0);
    if (g.y == 0) p.y = min(p.y, 0.0);
    if (g.y == last.y) p.y = max(p.y, 1.0);
    float z = 0.24 * (1.0 - quality) + 0.2 * err;
    vSrc = uv * vec2(size - 1);
    vMv = flow * uSign;
    vQuality = quality;
    gl_Position = vec4(p * 2.0 - 1.0, z * 2.0 - 1.0, 1.0);
}
"""

    const val SPLAT = HEADER + """
in vec2 vMv;
in float vQuality;
in vec2 vSrc;
layout(location = 0) out vec4 outMv;
layout(location = 1) out vec4 outQuality;
""" + MV_CODEC + """
void main() {
    // Gerilmiş üçgen (kaynakta küçük, ekranda büyük = açılan alan) her gerçek yüzeye yenilir
    vec2 dx = dFdx(vSrc), dy = dFdy(vSrc);
    float area = abs(dx.x * dy.y - dx.y * dy.x);
    float stretched = 1.0 - smoothstep(0.35, 0.75, area);
    gl_FragDepth = clamp(gl_FragCoord.z + 0.5 * stretched, 0.0, 1.0);
    outMv = mvEncode(vMv);
    outQuality = vec4(vQuality * (1.0 - stretched), 0.0, 0.0, 1.0);
}
"""

    /**
     * Ara karenin vektörü ve iki karenin payı (küçük çözünürlük, her çıkış karesi).
     * İki sıçratma adayı (sonraki ve önceki kareden) her iki karede doğrulanır:
     * iki kare de doğruluyor -> görünür nesne; yalnız biri -> açılan/kapanan alan (tek kare).
     * Çıkış 0: vektör. Çıkış 1: R sonraki karenin payı, G yazı yakını, B güven.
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
uniform sampler2D uSplatC;
uniform sampler2D uSplatCq;
uniform sampler2D uSplatP;
uniform sampler2D uSplatPq;
uniform vec2 uTexel;
uniform float uT;
""" + MV_CODEC + """
struct Cand { vec2 v; float p; float c; float score; float text; };
vec2 camV;

bool inside(vec2 p) {
    return p.x >= 0.0 && p.y >= 0.0 && p.x <= 1.0 && p.y <= 1.0;
}

Cand test(vec2 v, float quality) {
    vec2 a = vUv + v * uT;
    vec2 b = vUv - v * (1.0 - uT);
    float len = length(v / uTexel);
    float lim = 0.8 + 0.06 * min(len, 30.0);
    vec4 sp = textureLod(uPrev, a, 0.0), sc = textureLod(uCurr, b, 0.0);
    float visP = 0.0, visC = 0.0;
    if (inside(a)) visP = (1.0 - smoothstep(lim, lim + 2.0, length((mvDecode(texture(uFp, a)) + v) / uTexel))) * sp.a;
    if (inside(b)) visC = (1.0 - smoothstep(lim, lim + 2.0, length((mvDecode(texture(uFc, b)) - v) / uTexel))) * sc.a;
    // Fotometrik uyum: 5 noktalı küçük pencere (tek piksel rastlantıyla tutabilir)
    vec3 d = abs(sp.rgb - sc.rgb);
    float photo = d.x + 0.5 * (d.y + d.z);
    for (int i = 0; i < 2; i++) {
        vec2 o = vec2(float(i * 2 - 1)) * uTexel * 1.5;
        photo += abs(textureLod(uPrev, a + o, 0.0).r - textureLod(uCurr, b + o, 0.0).r);
    }
    photo /= 3.0;
    // Fotometrik fark yalnız İKİ kare de "görüyorum" diyorsa ağır sayılır: açılan arka plan
    // tek karede görünür, diğerinde orada nesne vardır (fark doğal olarak büyüktür)
    float both = min(visP, visC);
    float score = max(visP, visC) + 0.5 * both + 0.35 * quality - min(photo, 0.25) * (1.2 + 5.0 * both);
    // Tek taraflı görünürlükte (açılan/kapanan şerit) arka plana (kamera hareketine) yakın vektör
    score += 0.25 * (1.0 - both) / (1.0 + 0.3 * length((v - camV) / uTexel));
    return Cand(v, visP, visC, score, step(min(sp.a, sc.a), 0.6));
}

void main() {
    if (textureLod(uStat, vec2(0.5), 6.0).r > 0.3) {
        // Sahne kesmesi / izlenemeyen hareket: dokunulmamış, zamana en yakın gerçek kare
        outMv = mvEncode(vec2(0.0));
        outWeight = vec4(uT <= 0.52 ? 0.0 : 1.0, 0.0, 0.0, 1.0);
        return;
    }
    camV = mvDecode(texture(uGlobal, vec2(0.5)));
    vec2 vc = mvDecode(texture(uSplatC, vUv));
    vec2 vp = mvDecode(texture(uSplatP, vUv));
    float qc = texture(uSplatCq, vUv).r;
    float qp = texture(uSplatPq, vUv).r;
    Cand best = test(vc, qc);
    if (length((vp - vc) / uTexel) > 0.6) {
        Cand o = test(vp, qp);
        if (o.score > best.score) best = o;
    }
    // İkisi de zayıfsa (kapanma bandı): biraz uzaktaki vektörler, kamera hareketi, durağanlık
    if (best.score < 0.8) {
        for (int i = 0; i < 4; i++) {
            vec2 o = vec2(float((i & 1) * 2 - 1), float((i >> 1) * 2 - 1)) * uTexel * 7.0;
            vec4 raw = (i == 0 || i == 3) ? texture(uSplatC, vUv + o) : texture(uSplatP, vUv + o);
            Cand n = test(mvDecode(raw), 0.0);
            if (n.score > best.score + 0.08) best = n;
        }
        Cand g = test(mvDecode(texture(uGlobal, vec2(0.5))), 0.0);
        if (g.score > best.score + 0.08) best = g;
        Cand z = test(vec2(0.0), 0.0);
        if (z.score > best.score + 0.12) best = z;
    }
    float wp = (best.p + 0.015) * (1.0 - uT), wc = (best.c + 0.015) * uT;
    float w = wc / (wp + wc);
    outMv = mvEncode(best.v);
    // Yazı yakını: seçilen örnekler ya da çevredeki ~60 piksel (istatistik dokusunun 1. mip'i)
    float text = max(best.text, step(0.001, textureLod(uStat, vUv, 1.0).g));
    outWeight = vec4(w, text, max(best.p, best.c), 1.0);
}
"""

    /**
     * Yansıtılan alanın temizliği: sapan texel'ler 3x3 vektör medyanıyla giderilir,
     * kare payı benzer hareketli komşular arasında yumuşatılır (keskin kenarlı yama oluşmaz).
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
    // Merkez + 4 çapraz komşu: 3x3 ile aynı ayak izi, yarı okuma
    vec2 v[5];
    float a[5];
    vec4 wt = texture(uWeight, vUv);
    v[0] = mvDecode(texture(uMv, vUv));
    a[0] = wt.r;
    vec2 lo = v[0], hi = v[0];
    for (int i = 1; i < 5; i++) {
        vec2 q = vUv + vec2(float(((i - 1) & 1) * 2 - 1), float(((i - 1) >> 1) * 2 - 1)) * uTexel;
        v[i] = mvDecode(texture(uMv, q));
        a[i] = texture(uWeight, q).r;
        lo = min(lo, v[i]);
        hi = max(hi, v[i]);
    }
    int pick = 0;
    if (length((hi - lo) / uTexel) > 0.6) {
        float best = 1e9;
        for (int i = 0; i < 5; i++) {
            float s = i == 0 ? -1.0 : 0.0;    // merkez hafif öncelikli (ince yapılar silinmesin)
            for (int j = 0; j < 5; j++) s += min(length((v[i] - v[j]) / uTexel), 3.0);
            if (s < best) {
                best = s;
                pick = i;
            }
        }
    }
    float sum = 0.0, total = 0.0, edge = 0.0;
    for (int j = 0; j < 5; j++) {
        float d = length((v[j] - v[pick]) / uTexel);
        float w = (j == 0 ? 2.0 : 1.0) * max(0.0, 1.0 - 0.5 * d);
        sum += w * a[j];
        total += w;
        edge = max(edge, d);
    }
    outMv = mvEncode(v[pick]);
    // A: hareket sınırı bayrağı (yalnız bu piksellerde tam çözünürlükte çoklu aday denenir)
    outWeight = vec4(total > 0.0 ? sum / total : wt.r, wt.g, wt.b, smoothstep(0.7, 1.5, edge));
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

// Hareket sınırı: vektörleri karıştırmak ikisinin arasında bir yerden örnek alır (ince kontur
// halesi). Bunun yerine çevredeki 4 vektörün TAHMİNLERİ karıştırılır; iki karede uyuşan aday
// ağır basar, böylece sınır tam çözünürlükteki nesne kenarına oturur.
vec3 boundary() {
    ivec2 n = textureSize(uMv, 0);
    vec2 p = vUv * vec2(n) - 0.5;
    ivec2 base = ivec2(floor(p));
    vec2 f = p - vec2(base);
    vec3 sum = vec3(0.0);
    float total = 0.0;
    vec2 lastV = vec2(9.0);
    vec3 lastColor = vec3(0.0);
    float lastK = 0.0;
    for (int j = 0; j < 2; j++) {
        for (int i = 0; i < 2; i++) {
            ivec2 q = clamp(base + ivec2(i, j), ivec2(0), n - 1);
            vec2 v = mvDecode(texelFetch(uMv, q, 0));
            float bw = (i == 0 ? 1.0 - f.x : f.x) * (j == 0 ? 1.0 - f.y : f.y) + 0.02;
            if (length((v - lastV) * vec2(n)) < 0.35) {     // aynı hareket: örnek yeniden kullanılır
                sum += lastK * bw * lastColor;
                total += lastK * bw;
                continue;
            }
            float w = texelFetch(uWeight, q, 0).r;
            vec2 a = vUv + v * uT;
            vec2 b = vUv - v * (1.0 - uT);
            if (!inside(a) && inside(b)) w = 1.0;
            if (!inside(b) && inside(a)) w = 0.0;
            vec3 pc = quickSample(uPrevFull, a);
            vec3 cc = quickSample(uCurrFull, b);
            // Tek karede görünen (kapanma) adayda fark beklenir; cezalandırılmaz
            float err = maxDiff(pc, cc) * max(0.0, 1.0 - abs(2.0 * w - 1.0));
            float e = err + 0.04;
            lastV = v;
            lastK = 1.0 / (e * e);
            lastColor = mix(pc, cc, w);
            sum += lastK * bw * lastColor;
            total += lastK * bw;
        }
    }
    return sum / total;
}

void main() {
    // t = 0.5'te küçük zamanlama oynamaları kare seçimini değiştirmesin
    bool usePrev = uT <= 0.52;
    // Vektör ve pay doğrusal okunur: sınırda geçiş süreklidir, analiz ızgarasının blokları görünmez
    vec2 v = mvDecode(texture(uMv, vUv));
    vec4 wt4 = texture(uWeight, vUv);     // r: sonraki karenin ağırlığı, g: yakında sabit yazı, a: sınır
    vec2 wt = wt4.rg;
    float w = wt.x;
    if (wt4.a > 0.02 && wt.y <= 0.5) {
        fragColor = vec4(applyColorFilters(boundary()), 1.0);
        return;
    }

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
        textA = texture(uOverlay, a).a < 0.92 && maxDiff(textureLod(uPrevFull, a, 0.0).rgb, textureLod(uCurrFull, a, 0.0).rgb) < 0.09;
        textB = texture(uOverlay, b).a < 0.92 && maxDiff(textureLod(uPrevFull, b, 0.0).rgb, textureLod(uCurrFull, b, 0.0).rgb) < 0.09;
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
    // Ağır basan kare tam net (5 örnek), diğeri gerekmedikçe keskinleştirilmiş tek örnekle; payı
    // sıfır olan hiç okunmaz
    bool currMain = w > 0.5 || (w == 0.5 && !usePrev);
    // Yavaş harekette göz ayrıntıyı seçer: yarı yarıya karışımda iki kare de tam net okunur.
    // Hızlı harekette ikinci kare tek örnek yeter (bant genişliği kazancı).
    bool both = uSharp == 1 && abs(w - 0.5) < 0.06 && dot(v * uFullSize, v * uFullSize) < 64.0;
    vec3 p, c;
    if (currMain) {
        c = (uSharp == 1) ? sharpSample(uCurrFull, b) : textureLod(uCurrFull, b, 0.0).rgb;
        p = both ? sharpSample(uPrevFull, a) : (w < 0.99 ? quickSample(uPrevFull, a) : c);
    } else {
        p = (uSharp == 1) ? sharpSample(uPrevFull, a) : textureLod(uPrevFull, a, 0.0).rgb;
        c = both ? sharpSample(uCurrFull, b) : (w > 0.01 ? quickSample(uCurrFull, b) : p);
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
