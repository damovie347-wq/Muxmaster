package com.example.muxmaster.memc

/**
 * MEMC GLSL ES 3.0 shader'ları. Tüm hesap GPU'da yapılır; CPU'ya piksel okunmaz.
 *
 * Hareket vektörü (MV) birimi: UV (kare genişliği/yüksekliği oranı), tam kare aralığı için.
 * Çıkış pikseli x, t anında: önceki kare x + v*t, sonraki kare x - v*(1-t) noktasından gelir.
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

    /** Alan ortalamalı luma küçültme (tek örnekli küçültme gürültü/moiré üretip MV'yi bozar). */
    const val LUMA_DOWN = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uTex;
uniform vec2 uDstTexel;
uniform int uTaps;
void main() {
    float sum = 0.0;
    float n = float(uTaps);
    for (int j = 0; j < uTaps; j++) {
        for (int i = 0; i < uTaps; i++) {
            vec2 o = (vec2(float(i), float(j)) + 0.5) / n - 0.5;
            sum += dot(texture(uTex, vUv + o * uDstTexel).rgb, vec3(0.2126, 0.7152, 0.0722));
        }
    }
    fragColor = vec4(vec3(sum / (n * n)), 1.0);
}
"""

    /** Blok eşleştirme ortak girişleri. Fark kırpılır: kapanan alanlar pencereyi yanıltmasın. */
    private const val MATCH_INPUTS = """
uniform sampler2D uPrev;
uniform sampler2D uCurr;
uniform vec2 uTexel;          // bu kademedeki luma texel boyu
float diffAt(vec2 v, vec2 o) {
    return min(abs(texture(uPrev, vUv + v * 0.5 + o).r - texture(uCurr, vUv - v * 0.5 + o).r), 0.25);
}
float sad3(vec2 v) {
    float s = 0.0;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) s += diffAt(v, vec2(float(x), float(y)) * uTexel);
    }
    return s / 9.0;
}
"""

    /**
     * Genel (kamera) hareketi, 1. adım: her çıktı pikseli tek bir kaydırma adayının
     * tüm karedeki hatasını ölçer (33x33 aday, yarım texel adım).
     * Tekrarlı desenlerde blokların yanlış periyoda kilitlenmesini önleyen ortak referanstır.
     */
    const val GLOBAL_COST = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uPrev;
uniform sampler2D uCurr;
uniform vec2 uTexel;
void main() {
    vec2 d = vec2(ivec2(gl_FragCoord.xy) - 16);
    vec2 v = d * 0.5 * uTexel;
    float s = 0.0;
    for (int y = 0; y < 18; y++) {
        for (int x = 0; x < 32; x++) {
            vec2 q = (vec2(float(x), float(y)) + 0.5) / vec2(32.0, 18.0);
            s += min(abs(texture(uPrev, q + v * 0.5).r - texture(uCurr, q - v * 0.5).r), 0.2);
        }
    }
    s = s / 576.0 + 0.0004 * length(d);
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
""" + MV_CODEC + """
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
    float l = cost(bc - ivec2(1, 0)), r = cost(bc + ivec2(1, 0));
    float d = cost(bc - ivec2(0, 1)), u = cost(bc + ivec2(0, 1));
    vec2 v = vec2(bc - 16);
    float dx = l + r - 2.0 * best, dy = d + u - 2.0 * best;
    if (dx > 0.0001) v.x += clamp(0.5 * (l - r) / dx, -0.5, 0.5);
    if (dy > 0.0001) v.y += clamp(0.5 * (d - u) / dy, -0.5, 0.5);
    fragColor = mvEncode(v * 0.5 * uTexel);
}
"""

    /**
     * Kademeli (kaba -> ince) çift yönlü blok eşleştirme.
     * uStage: 0 = kaba tam arama, 1 = orta düzeltme, 2 = ince + alt-piksel.
     * Her aday, görüntü hatasının yanında komşu tahmini ve genel hareketle tutarlılığına
     * göre de puanlanır; böylece düz/tekrarlı yüzeylerde vektörler rastgele sıçramaz.
     */
    const val MOTION = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uPred;      // bir kaba kademenin MV'si
uniform sampler2D uTemporal;  // bir önceki kare çiftinin MV'si
uniform sampler2D uGlobal;    // genel hareket (1x1)
uniform vec2 uPredTexel;
uniform int uStage;
uniform int uRadius;
uniform int uHasTemporal;
""" + MV_CODEC + MATCH_INPUTS + """
float sad(vec2 v) {
    if (uStage != 1) return sad3(v);
    float s = 0.0;
    for (int y = 0; y < 4; y++) {
        for (int x = 0; x < 4; x++) s += diffAt(v, (vec2(float(x), float(y)) - 1.5) * uTexel);
    }
    return s / 16.0;
}

vec2 bestV;
float bestC;
vec2 predV;
vec2 globalV;

float penalty(vec2 v) {
    float smoothW = uStage == 0 ? 0.012 : 0.03;
    return smoothW * min(length((v - predV) / uTexel), 4.0) / 4.0
        + 0.02 * min(length((v - globalV) / uTexel), 2.0) / 2.0
        + 0.0001 * min(length(v / uTexel), 8.0);
}

void consider(vec2 v) {
    if (length((v - bestV) / uTexel) < 0.2) return; // aynı aday iki kez ölçülmez
    float c = sad(v) + penalty(v);
    if (c < bestC) {
        bestC = c;
        bestV = v;
    }
}

// Uzak aday (çok hızlı hareket): yalnızca belirgin biçimde daha iyiyse kabul edilir
void considerFar(vec2 v) {
    float c = sad(v) + penalty(v) + 0.035;
    if (c < bestC) {
        bestC = c;
        bestV = v;
    }
}

vec2 med3(vec2 a, vec2 b, vec2 c) {
    return max(min(a, b), min(max(a, b), c));
}

void main() {
    float zero = sad(vec2(0.0));

    // Durağan bölge: arama yapma (GPU tasarrufu + titreşim yok)
    if (zero < 0.004) {
        fragColor = mvEncode(vec2(0.0));
        return;
    }

    globalV = mvDecode(texture(uGlobal, vec2(0.5)));
    vec2 temporal = uHasTemporal == 1 ? mvDecode(texture(uTemporal, vUv)) : globalV;
    vec2 p0 = vec2(0.0), pl = vec2(0.0), pr = vec2(0.0), pd = vec2(0.0), pu = vec2(0.0);
    if (uStage == 0) {
        predV = temporal;
    } else {
        p0 = mvDecode(texture(uPred, vUv));
        pl = mvDecode(texture(uPred, vUv - vec2(uPredTexel.x, 0.0)));
        pr = mvDecode(texture(uPred, vUv + vec2(uPredTexel.x, 0.0)));
        pd = mvDecode(texture(uPred, vUv - vec2(0.0, uPredTexel.y)));
        pu = mvDecode(texture(uPred, vUv + vec2(0.0, uPredTexel.y)));
        predV = med3(p0, med3(pl, pr, pu), pd);
    }

    bestV = vec2(0.0);
    bestC = zero + penalty(vec2(0.0));
    consider(temporal);
    consider(globalV);

    if (uStage == 0) {
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dy == 0) continue;
                considerFar(vec2(float(dx), float(dy)) * 5.0 * uTexel);
                considerFar(vec2(float(dx) * 7.0, float(dy) * 6.0) * uTexel);
            }
        }
        for (int dy = -uRadius; dy <= uRadius; dy++) {
            for (int dx = -uRadius; dx <= uRadius; dx++) {
                if (dx == 0 && dy == 0) continue;
                consider(vec2(float(dx), float(dy)) * uTexel);
            }
        }
    } else {
        consider(predV);
        consider(p0);
        consider(pl);
        consider(pr);
        consider(pd);
        consider(pu);
        vec2 center = bestV;
        for (int dy = -uRadius; dy <= uRadius; dy++) {
            for (int dx = -uRadius; dx <= uRadius; dx++) {
                if (dx == 0 && dy == 0) continue;
                consider(center + vec2(float(dx), float(dy)) * uTexel);
            }
        }
    }

    if (uStage == 2) {
        // Alt-piksel hassasiyet (yavaş kaydırmalarda titremeyi önler)
        vec2 base = bestV;
        float c0 = sad(base);
        vec2 ex = vec2(uTexel.x, 0.0);
        vec2 ey = vec2(0.0, uTexel.y);
        float l = sad(base - ex), r = sad(base + ex);
        float d = sad(base - ey), u = sad(base + ey);
        float dx = max(l, r) - c0;
        float dy = max(d, u) - c0;
        if (dx > 0.0001) bestV.x += clamp(0.5 * (l - r) / dx, -0.5, 0.5) * uTexel.x;
        if (dy > 0.0001) bestV.y += clamp(0.5 * (d - u) / dy, -0.5, 0.5) * uTexel.y;
    }

    fragColor = mvEncode(bestV);
}
"""

    /**
     * Vektör alanı düzenlileştirme (8-4-2-1 adımlı yayılım): her blok, komşularının
     * vektörlerini de dener; görüntüye uyan VE çevresiyle tutarlı olanı seçer.
     * Kenarlardaki dalgalanma / jöle etkisinin ana çözümüdür.
     */
    const val REGULARIZE = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uMv;
uniform vec2 uMvTexel;
uniform float uStep;
""" + MV_CODEC + MATCH_INPUTS + """
void main() {
    vec2 n[9];
    int k = 0;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            n[k++] = mvDecode(texture(uMv, vUv + vec2(float(x), float(y)) * uMvTexel * uStep));
        }
    }
    float spread = 0.0;
    for (int i = 0; i < 9; i++) spread = max(spread, length((n[i] - n[4]) / uTexel));
    if (spread < 0.3) { // komşuluk zaten tutarlı: ölçüm yapma
        fragColor = mvEncode(n[4]);
        return;
    }
    vec2 best = n[4];
    float bestC = 1e9;
    for (int i = 0; i < 9; i++) {
        float s = 0.0;
        for (int j = 0; j < 9; j++) {
            if (j != i) s += min(length((n[i] - n[j]) / uTexel), 4.0);
        }
        float c = sad3(n[i]) + 0.06 * s / 32.0;
        if (c < bestC) {
            bestC = c;
            best = n[i];
        }
    }
    fragColor = mvEncode(best);
}
"""

    /**
     * Nesne sınırı keskinleştirme (2x yoğun vektör alanı): komşu blokların vektörleri
     * ayrışıyorsa ara değerle bulandırılmaz, bu piksele en iyi uyan vektör seçilir.
     * "Erime" ve hale oluşumunu önler.
     */
    const val REFINE = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uPrev;
uniform sampler2D uCurr;
uniform sampler2D uMv;
uniform vec2 uTexel;
uniform vec2 uMvSize;
""" + MV_CODEC + """
float cost(vec2 v) {
    vec2 a = vUv + v * 0.5, b = vUv - v * 0.5;
    vec2 x = vec2(uTexel.x, 0.0), y = vec2(0.0, uTexel.y);
    float s = 2.0 * abs(texture(uPrev, a).r - texture(uCurr, b).r);
    s += abs(texture(uPrev, a + x).r - texture(uCurr, b + x).r);
    s += abs(texture(uPrev, a - x).r - texture(uCurr, b - x).r);
    s += abs(texture(uPrev, a + y).r - texture(uCurr, b + y).r);
    s += abs(texture(uPrev, a - y).r - texture(uCurr, b - y).r);
    return s / 6.0;
}
void main() {
    vec2 p = vUv * uMvSize - 0.5;
    vec2 base = (floor(p) + 0.5) / uMvSize;
    vec2 t = 1.0 / uMvSize;
    vec2 n0 = mvDecode(texture(uMv, base));
    vec2 n1 = mvDecode(texture(uMv, base + vec2(t.x, 0.0)));
    vec2 n2 = mvDecode(texture(uMv, base + vec2(0.0, t.y)));
    vec2 n3 = mvDecode(texture(uMv, base + t));
    vec2 smoothV = mvDecode(texture(uMv, vUv));
    vec2 lo = min(min(n0, n1), min(n2, n3));
    vec2 hi = max(max(n0, n1), max(n2, n3));
    if (length((hi - lo) / uTexel) < 1.0) {
        fragColor = mvEncode(smoothV);
        return;
    }
    vec2 cand[5] = vec2[5](n0, n1, n2, n3, vec2(0.0));
    vec2 best = smoothV;
    float bestC = cost(smoothV);
    for (int i = 0; i < 5; i++) {
        float k = cost(cand[i]) + 0.004;
        if (k < bestC) {
            bestC = k;
            best = cand[i];
        }
    }
    fragColor = mvEncode(best);
}
"""

    /** 3x3 vektör medyanı: hatalı tekil vektörleri atar, nesne kenarlarını bulandırmaz. */
    const val MEDIAN = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uMv;
uniform vec2 uTexel;
""" + MV_CODEC + """
void main() {
    vec2 v[9];
    int k = 0;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            v[k++] = mvDecode(texture(uMv, vUv + vec2(float(x), float(y)) * uTexel));
        }
    }
    vec2 best = v[4];
    float bestD = 1e9;
    for (int i = 0; i < 9; i++) {
        float s = 0.0;
        for (int j = 0; j < 9; j++) s += distance(v[i], v[j]);
        if (i == 4) s *= 0.95;
        if (s < bestD) {
            bestD = s;
            best = v[i];
        }
    }
    fragColor = mvEncode(best);
}
"""

    /**
     * Telafi sonrası hâlâ eşleşmeyen alan oranı (mipmap ortalaması = sahne kesmesi ölçüsü).
     * Eşik yerel dokuya göre ölçeklenir: ince detaylı sahneler yanlışlıkla kesme sayılıp
     * enterpolasyon bir açılıp bir kapanmaz (titreme).
     */
    const val STAT = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uPrev;
uniform sampler2D uCurr;
uniform sampler2D uMv;
uniform vec2 uTexel;
""" + MV_CODEC + """
void main() {
    vec2 v = mvDecode(texture(uMv, vUv));
    vec2 a = vUv + v * 0.5, b = vUv - v * 0.5;
    float act = max(
        abs(texture(uCurr, b + vec2(uTexel.x, 0.0)).r - texture(uCurr, b - vec2(uTexel.x, 0.0)).r),
        abs(texture(uCurr, b + vec2(0.0, uTexel.y)).r - texture(uCurr, b - vec2(0.0, uTexel.y)).r)
    );
    float res = abs(texture(uPrev, a).r - texture(uCurr, b).r);
    fragColor = vec4(step(0.07 + 0.25 * act, res), 0.0, 0.0, 1.0);
}
"""

    /**
     * Kapanma (occlusion) haritası.
     * R: görünür taraf (0 = yalnız önceki kare, 1 = yalnız sonraki), G: iki karenin uyuşmazlığı.
     */
    const val MASK = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uPrev;
uniform sampler2D uCurr;
uniform sampler2D uMv;
uniform vec2 uTexel;
""" + MV_CODEC + """
bool inside(vec2 p) {
    return p.x >= 0.0 && p.y >= 0.0 && p.x <= 1.0 && p.y <= 1.0;
}
void main() {
    vec2 v = mvDecode(texture(uMv, vUv));
    vec2 a = vUv + v * 0.5, b = vUv - v * 0.5;
    float res = 0.0, lo = 1.0, hi = 0.0;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            vec2 o = vec2(float(x), float(y)) * uTexel;
            float p = texture(uPrev, a + o).r, c = texture(uCurr, b + o).r;
            res += abs(p - c);
            lo = min(lo, c);
            hi = max(hi, c);
        }
    }
    res = max(res / 9.0 - 0.0625 * (hi - lo), 0.0);
    float bad = smoothstep(0.04, 0.16, res);
    // Hangi karede bu nokta aynı hareketi taşıyorsa orada görünürdür
    float da = length((mvDecode(texture(uMv, a)) - v) / uTexel);
    float db = length((mvDecode(texture(uMv, b)) - v) / uTexel);
    float side = clamp(0.5 + 0.5 * (da - db), 0.0, 1.0);
    bool ia = inside(a), ib = inside(b);
    if (ia != ib) {
        side = ib ? 1.0 : 0.0;
        bad = 1.0;
    }
    fragColor = vec4(side, bad, 0.0, 1.0);
}
"""

    /**
     * Ara kare üretimi. Temel kural: iki kare birbirini doğrulamıyorsa ASLA karıştırma;
     * görünür olan TEK karenin hareket telafili net pikselini göster (çift kenar / hayalet yok).
     * Geniş bir bölge tümden eşleşmiyorsa en yakın gerçek kareye dönülür.
     */
    const val INTERPOLATE = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uPrevFull;
uniform sampler2D uCurrFull;
uniform sampler2D uMv;
uniform sampler2D uStat;
uniform sampler2D uMask;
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

void main() {
    vec3 p0 = texture(uPrevFull, vUv).rgb;
    vec3 c0 = texture(uCurrFull, vUv).rgb;
    // t = 0.5'te küçük zamanlama oynamaları kare seçimini değiştirmesin
    vec3 nearest = (uT <= 0.52) ? p0 : c0;

    // Vektör texel merkezinden okunur: nesne sınırında iki farklı hareketin ortalaması
    // (kenarda erime/bükülme) oluşmaz.
    vec2 mvSize = vec2(textureSize(uMv, 0));
    vec2 v = mvDecode(texture(uMv, (floor(vUv * mvSize) + 0.5) / mvSize));
    bool cut = textureLod(uStat, vec2(0.5), 6.0).r > 0.13;
    if (cut || length(v * uFullSize) < 0.35) {
        // Sahne kesmesi veya durağan bölge: dokunulmamış net piksel
        fragColor = vec4(applyColorFilters(nearest), 1.0);
        return;
    }

    vec2 a = vUv + v * uT;
    vec2 b = vUv - v * (1.0 - uT);
    vec3 p = (uSharp == 1) ? sharpSample(uPrevFull, a) : textureLod(uPrevFull, a, 0.0).rgb;
    vec3 c = (uSharp == 1) ? sharpSample(uCurrFull, b) : textureLod(uCurrFull, b, 0.0).rgb;

    // Uyuşan alanda zamana göre harman; uyuşmayan alanda yalnızca görünür taraf
    vec2 mask = texture(uMask, vUv).rg;
    float bad = max(mask.g, smoothstep(0.10, 0.30, maxDiff(p, c)));
    float sure = abs(mask.r - 0.5) * 2.0;
    float single = mix(smoothstep(0.35, 0.65, uT), mask.r, sure);
    float w = mix(uT, single, bad);
    if (!inside(a)) w = 1.0;
    if (!inside(b)) w = 0.0;
    vec3 moved = mix(p, c, w);

    float trust = (inside(a) || inside(b)) ? 1.0 : 0.0;
    trust *= 1.0 - smoothstep(0.35, 0.65, textureLod(uStat, vUv, 2.0).r);

    // Sabit logo / gömülü altyazı: yerinde duran keskin kenarlar kaydırılmaz.
    // Tek pikselin tesadüfen aynı kalması yetmez (tekrarlı desenler); komşular da sabit olmalı.
    if (maxDiff(p0, c0) < 0.04) {
        vec2 px = 3.0 / uFullSize;
        vec2 dx = vec2(px.x, 0.0), dy = vec2(0.0, px.y);
        vec3 r = textureLod(uPrevFull, vUv + dx, 0.0).rgb;
        vec3 l = textureLod(uPrevFull, vUv - dx, 0.0).rgb;
        vec3 u = textureLod(uPrevFull, vUv + dy, 0.0).rgb;
        vec3 d = textureLod(uPrevFull, vUv - dy, 0.0).rgb;
        float edge = max(max(maxDiff(p0, r), maxDiff(p0, l)), max(maxDiff(p0, u), maxDiff(p0, d)));
        if (edge > 0.10) { // düz yüzeyde ek okuma yapılmaz (GPU tasarrufu)
            float same = step(maxDiff(r, textureLod(uCurrFull, vUv + dx, 0.0).rgb), 0.05)
                + step(maxDiff(l, textureLod(uCurrFull, vUv - dx, 0.0).rgb), 0.05)
                + step(maxDiff(u, textureLod(uCurrFull, vUv + dy, 0.0).rgb), 0.05)
                + step(maxDiff(d, textureLod(uCurrFull, vUv - dy, 0.0).rgb), 0.05);
            float fixedPix = max(step(3.5, same), step(1.5, same) * smoothstep(0.12, 0.30, maxDiff(p, c)));
            trust *= 1.0 - fixedPix * smoothstep(0.10, 0.22, edge);
        }
    }

    fragColor = vec4(applyColorFilters(mix(nearest, moved, trust)), 1.0);
}
"""
}
