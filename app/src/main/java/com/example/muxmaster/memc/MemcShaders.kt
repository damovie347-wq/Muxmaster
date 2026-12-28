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

    /**
     * Kademeli (kaba -> ince) çift yönlü blok eşleştirme.
     * uStage: 0 = kaba tam arama, 1 = orta düzeltme, 2 = ince + alt-piksel.
     */
    const val MOTION = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uPrev;
uniform sampler2D uCurr;
uniform sampler2D uPred;      // bir kaba kademenin MV'si
uniform sampler2D uTemporal;  // bir önceki kare çiftinin MV'si
uniform vec2 uTexel;          // bu kademedeki luma texel boyu
uniform vec2 uPredTexel;
uniform int uStage;
uniform int uRadius;
uniform int uHasTemporal;
""" + MV_CODEC + """
float sad(vec2 v) {
    vec2 a = vUv + v * 0.5;
    vec2 b = vUv - v * 0.5;
    float s = 0.0;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            vec2 o = vec2(float(x), float(y)) * uTexel * (uStage == 2 ? 1.5 : 1.0);
            s += abs(texture(uPrev, a + o).r - texture(uCurr, b + o).r);
        }
    }
    return s / 9.0;
}

vec2 bestV;
float bestC;

void consider(vec2 v, float extra) {
    float c = sad(v) + 0.0006 * min(length(v / uTexel), 8.0) + extra;
    if (c < bestC) {
        bestC = c;
        bestV = v;
    }
}

void main() {
    bestV = vec2(0.0);
    float zero = sad(vec2(0.0));
    bestC = zero;

    // Durağan bölge: arama yapma (GPU tasarrufu + titreşim yok)
    if (zero < 0.006) {
        fragColor = mvEncode(vec2(0.0));
        return;
    }

    if (uHasTemporal == 1) consider(mvDecode(texture(uTemporal, vUv)), 0.0);

    if (uStage == 0) {
        for (int dy = -uRadius; dy <= uRadius; dy++) {
            for (int dx = -uRadius; dx <= uRadius; dx++) {
                if (dx == 0 && dy == 0) continue;
                vec2 d = vec2(float(dx), float(dy));
                consider(d * uTexel, 0.0012 * length(d));
            }
        }
    } else {
        consider(mvDecode(texture(uPred, vUv)), 0.0);
        consider(mvDecode(texture(uPred, vUv + vec2(uPredTexel.x, 0.0))), 0.001);
        consider(mvDecode(texture(uPred, vUv - vec2(uPredTexel.x, 0.0))), 0.001);
        consider(mvDecode(texture(uPred, vUv + vec2(0.0, uPredTexel.y))), 0.001);
        consider(mvDecode(texture(uPred, vUv - vec2(0.0, uPredTexel.y))), 0.001);

        vec2 center = bestV;
        for (int dy = -uRadius; dy <= uRadius; dy++) {
            for (int dx = -uRadius; dx <= uRadius; dx++) {
                if (dx == 0 && dy == 0) continue;
                vec2 d = vec2(float(dx), float(dy));
                consider(center + d * uTexel, 0.001 * length(d));
            }
        }
    }

    if (uStage == 2) {
        // Parabol uydurma ile alt-piksel hassasiyet (yavaş kaydırmalarda titremeyi önler)
        vec2 base = bestV;
        float c0 = sad(base);
        vec2 ex = vec2(uTexel.x, 0.0);
        vec2 ey = vec2(0.0, uTexel.y);
        float l = sad(base - ex), r = sad(base + ex);
        float d = sad(base - ey), u = sad(base + ey);
        float dx = l + r - 2.0 * c0;
        float dy = d + u - 2.0 * c0;
        if (dx > 0.0001) bestV.x += clamp(0.5 * (l - r) / dx, -0.5, 0.5) * uTexel.x;
        if (dy > 0.0001) bestV.y += clamp(0.5 * (d - u) / dy, -0.5, 0.5) * uTexel.y;
    }

    fragColor = mvEncode(bestV);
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

    /** Telafi sonrası hâlâ eşleşmeyen alan oranı (mipmap ortalaması = sahne kesmesi ölçüsü). */
    const val STAT = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uPrev;
uniform sampler2D uCurr;
uniform sampler2D uMv;
""" + MV_CODEC + """
void main() {
    vec2 v = mvDecode(texture(uMv, vUv));
    float res = abs(texture(uPrev, vUv + v * 0.5).r - texture(uCurr, vUv - v * 0.5).r);
    fragColor = vec4(step(0.035, res), 0.0, 0.0, 1.0);
}
"""

    /**
     * Ara kare üretimi. Temel kural: iki kare birbirini doğrulamıyorsa ASLA karıştırma,
     * en yakın gerçek karenin net pikselini göster.
     */
    const val INTERPOLATE = HEADER + """
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uPrevFull;
uniform sampler2D uCurrFull;
uniform sampler2D uMv;
uniform sampler2D uStat;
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

    vec2 v = mvDecode(texture(uMv, vUv));
    bool cut = textureLod(uStat, vec2(0.5), 6.0).r > 0.12;
    if (cut || length(v * uFullSize) < 0.35) {
        // Sahne kesmesi veya durağan bölge: dokunulmamış net piksel
        fragColor = vec4(applyColorFilters(nearest), 1.0);
        return;
    }

    vec2 a = vUv + v * uT;
    vec2 b = vUv - v * (1.0 - uT);
    vec3 p = (uSharp == 1) ? sharpSample(uPrevFull, a) : texture(uPrevFull, a).rgb;
    vec3 c = (uSharp == 1) ? sharpSample(uCurrFull, b) : texture(uCurrFull, b).rgb;

    vec3 moved;
    float trust;
    if (inside(a) && inside(b)) {
        moved = mix(p, c, uT);
        trust = 1.0 - smoothstep(0.07, 0.18, maxDiff(p, c));
    } else {
        // Kadraj kenarı: yalnızca kare içinde kalan taraftan al
        moved = inside(a) ? p : c;
        trust = (inside(a) || inside(b)) ? 1.0 : 0.0;
    }

    // Sabit logo / gömülü altyazı: yerinde duran keskin kenarlar kaydırılmaz
    if (maxDiff(p0, c0) < 0.04) {
        vec2 px = 2.0 / uFullSize;
        float edge = max(
            maxDiff(p0, texture(uPrevFull, vUv + vec2(px.x, 0.0)).rgb),
            maxDiff(p0, texture(uPrevFull, vUv + vec2(0.0, px.y)).rgb)
        );
        trust *= 1.0 - smoothstep(0.10, 0.22, edge);
    }

    fragColor = vec4(applyColorFilters(mix(nearest, moved, trust)), 1.0);
}
"""
}
