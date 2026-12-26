package com.example.muxmaster.ui.components

import android.content.Context
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.FlowRow
import com.example.muxmaster.memc.MemcQuality
import com.example.muxmaster.memc.MemcSettings
import com.example.muxmaster.memc.MemcStatus
import com.example.muxmaster.memc.availableMemcModes
import java.util.Locale
import java.util.WeakHashMap
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Gerçek zamanlı video görüntü filtreleri (-100 .. +100, varsayılan 0).
 */
@Immutable
data class VideoFilters(
    val brightness: Int = 0,
    val saturation: Int = 0,
    val contrast: Int = 0,
    val gamma: Int = 0,
    val hue: Int = 0,
    val sharpness: Int = 0
) {
    val isDefault: Boolean
        get() = brightness == 0 && saturation == 0 && contrast == 0 && gamma == 0 && hue == 0 && sharpness == 0
}

private const val FILTER_PREFS = "muxmaster_prefs"
private const val KEY_VIDEO_FILTERS = "video_filters"

internal fun loadSavedVideoFilters(context: Context): VideoFilters {
    val raw = context.applicationContext
        .getSharedPreferences(FILTER_PREFS, Context.MODE_PRIVATE)
        .getString(KEY_VIDEO_FILTERS, null) ?: return VideoFilters()
    val parts = raw.split(',')
    if (parts.size != 5 && parts.size != 6) return VideoFilters()
    return VideoFilters(
        brightness = (parts[0].toIntOrNull() ?: 0).coerceIn(-100, 100),
        saturation = (parts[1].toIntOrNull() ?: 0).coerceIn(-100, 100),
        contrast = (parts[2].toIntOrNull() ?: 0).coerceIn(-100, 100),
        gamma = (parts[3].toIntOrNull() ?: 0).coerceIn(-100, 100),
        hue = (parts[4].toIntOrNull() ?: 0).coerceIn(-100, 100),
        sharpness = (parts.getOrNull(5)?.toIntOrNull() ?: 0).coerceIn(0, 100)
    )
}

internal fun saveVideoFilters(context: Context, filters: VideoFilters) {
    val prefs = context.applicationContext.getSharedPreferences(FILTER_PREFS, Context.MODE_PRIVATE)
    if (filters.isDefault) {
        prefs.edit().remove(KEY_VIDEO_FILTERS).apply()
    } else {
        val serialized = "${filters.brightness},${filters.saturation},${filters.contrast},${filters.gamma},${filters.hue},${filters.sharpness}"
        prefs.edit().putString(KEY_VIDEO_FILTERS, serialized).apply()
    }
}

private const val AGSL_FILTER_SHADER = """
    uniform shader contents;
    uniform float uBrightness;
    uniform float uContrast;
    uniform float uSaturation;
    uniform float uGammaInv;
    uniform float uHueRad;

    half4 main(float2 coord) {
        half4 c = contents.eval(coord);
        // HDR dinamik aralığı (>1.0 scRGB/extended-sRGB tepe parlaklıkları) kesilmez;
        // yalnızca negatif değerler sıfırlanır.
        float3 rgb = max(float3(c.rgb), float3(0.0));

        // 1) Gama (orta ton eğrisi)
        if (abs(uGammaInv - 1.0) > 0.001) {
            rgb = pow(max(rgb, float3(0.0001)), float3(uGammaInv));
        }

        // 2) Kontrast & Parlaklık
        rgb = (rgb - 0.5) * uContrast + 0.5 + uBrightness;

        // 3) Doygunluk
        float luma = dot(rgb, float3(0.2126, 0.7152, 0.0722));
        rgb = mix(float3(luma), rgb, uSaturation);

        // 4) Renk Tonu (Hue - Rodrigues rotasyonu, luma ekseni etrafında)
        if (abs(uHueRad) > 0.001) {
            float cosA = cos(uHueRad);
            float sinA = sin(uHueRad);
            float3 k = float3(0.577350269);
            rgb = rgb * cosA + cross(k, rgb) * sinA + k * dot(k, rgb) * (1.0 - cosA);
        }

        return half4(half3(max(rgb, float3(0.0))), c.a);
    }
"""

// Ana iş parçacığında yeniden kullanılabilir matris tamponları:
// AGSL RuntimeShader / RenderEffect bazı cihazlarda (özellikle Android 13+) TextureView
// sürüklemesi sırasında dekoderi dondurduğu için tek geçişli donanım ColorMatrixColorFilter
// kullanılır; ayrıca View.setLayerPaint() referans kontrolünü aşmak için iki Paint dönüşümlü
// kullanılır ve her güncellemede anlık, donmasız, siyah ekransız çizim sağlanır.
private val lastAppliedFilters = WeakHashMap<TextureView, VideoFilters>()
private val fallbackResultMatrix = ColorMatrix()
private val fallbackSatMatrix = ColorMatrix()
private val fallbackHueMatrix = ColorMatrix()
private val fallbackBcMatrix = ColorMatrix()
private val fallbackHueArray = FloatArray(20)
private val fallbackBcArray = FloatArray(20)
private const val AGSL_SHARPEN_SHADER = """
    uniform shader content;
    uniform float uStrength; // sliderValue / 100.0 (0.0 .. 1.0)
    uniform float uStep;     // clamp(viewWidth / videoWidth, 1.0, 2.5)

    const float3 LUMA_W = float3(0.2126, 0.7152, 0.0722);
    const float RCAS_LIMIT = 0.1875;

    half4 main(float2 coord) {
        half4 eColor = content.eval(coord);
        if (uStrength <= 0.001) {
            return eColor;
        }

        float s1 = max(uStep, 1.0);
        float s2 = s1 * 1.414; // çapraz mikro-kontrast yarıçapı

        // Artı (+) komşular: gerçek video piksel adımı
        float3 b = float3(content.eval(coord + float2( 0.0, -s1)).rgb);
        float3 d = float3(content.eval(coord + float2(-s1,  0.0)).rgb);
        float3 e = float3(eColor.rgb);
        float3 f = float3(content.eval(coord + float2( s1,  0.0)).rgb);
        float3 h = float3(content.eval(coord + float2( 0.0,  s1)).rgb);

        // Çapraz komşular: yerel min/max kilidi ve yumuşak clarity için
        float3 a = float3(content.eval(coord + float2(-s2, -s2)).rgb);
        float3 c = float3(content.eval(coord + float2( s2, -s2)).rgb);
        float3 g = float3(content.eval(coord + float2(-s2,  s2)).rgb);
        float3 i = float3(content.eval(coord + float2( s2,  s2)).rgb);

        float bL = dot(b, LUMA_W);
        float dL = dot(d, LUMA_W);
        float eL = dot(e, LUMA_W);
        float fL = dot(f, LUMA_W);
        float hL = dot(h, LUMA_W);

        float aL = dot(a, LUMA_W);
        float cL = dot(c, LUMA_W);
        float gL = dot(g, LUMA_W);
        float iL = dot(i, LUMA_W);

        // Gerçek 4-komşu ve 9-piksel min/max sınırları
        float mn4 = min(min(bL, dL), min(fL, hL));
        float mx4 = max(max(bL, dL), max(fL, hL));
        float mn5 = min(mn4, eL);
        float mx5 = max(mx4, eL);
        float mn9 = min(mn5, min(min(aL, cL), min(gL, iL)));
        float mx9 = max(mx5, max(max(aL, cL), max(gL, iL)));

        float range = mx5 - mn5;
        if (range < 0.012) {
            return eColor;
        }

        // Yumuşak kullanıcı eğrisi (10/100 doğal, 100/100 güçlü)
        float strength = pow(clamp(uStrength, 0.0, 1.0), 1.15);

        // Kumlanma ve düşük kontrast blok koruması
        float coring = smoothstep(0.012, 0.055, range);
        float avg4 = 0.25 * (bL + dL + fL + hL);
        float nz = avg4 - eL;
        float noiseWeight = 1.0 - 0.5 * clamp(abs(nz) / max(range, 1e-4), 0.0, 1.0);

        // 1) Gerçek AMD FSR 1.0 RCAS mikro-detay
        float hitMin = mn5 / max(4.0 * mx4, 1e-5);
        float hitMax = (1.0 - mx5) / min(4.0 * mn4 - 4.0, -1e-5);
        float lobe = max(-hitMin, hitMax);
        lobe = max(-RCAS_LIMIT, min(lobe, 0.0)) * strength * noiseWeight * coring;

        float rcpL = 1.0 / (4.0 * lobe + 1.0);
        float rcasL = (lobe * (bL + dL + fL + hL) + eL) * rcpL;

        // 2) Tablet/yüksek DPI için yumuşak yerel kontrast (clarity) desteği
        float avgDiag = 0.25 * (aL + cL + gL + iL);
        float clarityDelta = (eL - avgDiag) * (strength * 0.55 * coring * noiseWeight);

        // 3) KESİN HALENİN ÖNLENMESİ (Hard Anti-Ringing Clamp)
        // Çıktı parlaklığı komşu piksellerin gerçek min/max aralığını ASLA aşamaz
        float targetL = clamp(rcasL + clarityDelta, mn9, mx9);
        float delta = targetL - eL;

        float alpha = float(eColor.a);
        float3 result = clamp(e + float3(delta), 0.0, alpha);
        return half4(half3(result), eColor.a);
    }
"""

private val fallbackPaintA = Paint()
private val fallbackPaintB = Paint()
private var usePaintA = true
private var cachedSharpenLevel: Int = -1
private var cachedSharpenStepBucket: Int = -1
private var cachedSharpenEffect: androidx.compose.ui.graphics.RenderEffect? = null

/**
 * Keskinlik (0..100) değerine ve gerçek video/görünüm piksel oranına göre
 * AMD FSR 1.0 RCAS + 9-komşu sert anti-ringing clamp GPU RenderEffect üretir.
 * Not: TextureView üzerine doğrudan setRenderEffect() bazı Samsung/Adreno sürücülerinde
 * atlandığı için bu efekt Compose graphicsLayer { renderEffect = ... } katmanına uygulanır.
 */
internal fun buildSharpenRenderEffect(
    sharpness: Int,
    viewWidth: Float = 0f,
    videoWidth: Float = 0f,
    density: Float = 1f
): androidx.compose.ui.graphics.RenderEffect? {
    val level = sharpness.coerceIn(0, 100)
    if (level <= 0 || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    val step = if (videoWidth > 1f && viewWidth > 1f) {
        (viewWidth / videoWidth.coerceAtLeast(1f)).coerceIn(1.0f, 2.5f)
    } else {
        (density * 0.65f).coerceIn(1.0f, 2.0f)
    }
    val stepBucket = (step * 100f).roundToInt()
    if (level == cachedSharpenLevel && stepBucket == cachedSharpenStepBucket) return cachedSharpenEffect
    val effect = runCatching {
        val shader = RuntimeShader(AGSL_SHARPEN_SHADER)
        shader.setFloatUniform("uStrength", level / 100f)
        shader.setFloatUniform("uStep", step)
        RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
    }.getOrNull()
    cachedSharpenLevel = level
    cachedSharpenStepBucket = stepBucket
    cachedSharpenEffect = effect
    return effect
}

internal fun applyVideoFiltersToTextureView(tv: TextureView, filters: VideoFilters) {
    val previous = lastAppliedFilters[tv]
    if (previous == filters) return
    if (previous == null && filters.isDefault) {
        lastAppliedFilters[tv] = filters
        return
    }
    lastAppliedFilters[tv] = filters
    // Renk matrisi (parlaklık/kontrast/doygunluk/gama/ton) donanım LayerPaint ile uygulanır;
    // keskinlik ise Compose graphicsLayer RenderEffect üzerinden uygulanır.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        runCatching { tv.setRenderEffect(null) }
    }

    val colorDefault = filters.brightness == 0 && filters.saturation == 0 &&
        filters.contrast == 0 && filters.gamma == 0 && filters.hue == 0
    if (colorDefault) {
        runCatching { tv.setLayerPaint(null) }
        tv.invalidate()
        return
    }

    val cm = buildFallbackColorMatrix(filters)
    val paint = if (usePaintA) fallbackPaintA else fallbackPaintB
    usePaintA = !usePaintA
    paint.colorFilter = ColorMatrixColorFilter(cm)
    runCatching { tv.setLayerPaint(paint) }
    tv.invalidate()
}

private fun buildFallbackColorMatrix(filters: VideoFilters): ColorMatrix {
    val result = fallbackResultMatrix
    result.reset()

    if (filters.saturation != 0) {
        val sat = if (filters.saturation >= 0) {
            (1f + (filters.saturation / 100f) * 1.25f).coerceIn(1f, 2.25f)
        } else {
            (1f + filters.saturation / 100f).coerceIn(0f, 1f)
        }
        fallbackSatMatrix.setSaturation(sat)
        result.postConcat(fallbackSatMatrix)
    }

    if (filters.hue != 0) {
        val angle = Math.toRadians(filters.hue * 1.8)
        val cosVal = cos(angle).toFloat()
        val sinVal = sin(angle).toFloat()
        val lumR = 0.213f
        val lumG = 0.715f
        val lumB = 0.072f
        val a = fallbackHueArray
        a[0] = lumR + cosVal * (1f - lumR) + sinVal * (-lumR)
        a[1] = lumG + cosVal * (-lumG) + sinVal * (-lumG)
        a[2] = lumB + cosVal * (-lumB) + sinVal * (1f - lumB)
        a[3] = 0f; a[4] = 0f
        a[5] = lumR + cosVal * (-lumR) + sinVal * 0.143f
        a[6] = lumG + cosVal * (1f - lumG) + sinVal * 0.140f
        a[7] = lumB + cosVal * (-lumB) + sinVal * (-0.283f)
        a[8] = 0f; a[9] = 0f
        a[10] = lumR + cosVal * (-lumR) + sinVal * (-(1f - lumR))
        a[11] = lumG + cosVal * (-lumG) + sinVal * lumG
        a[12] = lumB + cosVal * (1f - lumB) + sinVal * lumB
        a[13] = 0f; a[14] = 0f
        a[15] = 0f; a[16] = 0f; a[17] = 0f; a[18] = 1f; a[19] = 0f
        fallbackHueMatrix.set(a)
        result.postConcat(fallbackHueMatrix)
    }

    val contrast = (1f + filters.contrast / 100f * 0.8f).coerceIn(0.2f, 1.8f)
    val gammaLift = (filters.gamma / 100f) * 36f
    val brightOffset = (filters.brightness / 100f) * 115f + gammaLift
    val translate = (1f - contrast) * 127.5f + brightOffset
    val b = fallbackBcArray
    b[0] = contrast; b[1] = 0f; b[2] = 0f; b[3] = 0f; b[4] = translate
    b[5] = 0f; b[6] = contrast; b[7] = 0f; b[8] = 0f; b[9] = translate
    b[10] = 0f; b[11] = 0f; b[12] = contrast; b[13] = 0f; b[14] = translate
    b[15] = 0f; b[16] = 0f; b[17] = 0f; b[18] = 1f; b[19] = 0f
    fallbackBcMatrix.set(b)
    result.postConcat(fallbackBcMatrix)
    return result
}

@Composable
internal fun VideoFiltersPanel(
    filters: VideoFilters,
    onChange: (VideoFilters) -> Unit,
    onChangeFinished: () -> Unit,
    onReset: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    memcSettings: MemcSettings = MemcSettings(),
    memcStatus: MemcStatus = MemcStatus(),
    maxDisplayHz: Float = 60f,
    onMemcChange: ((MemcSettings) -> Unit)? = null
) {
    val accent = Color(0xFFA8C7FA)
    val trackInactive = Color(0x4D9AA5B4)
    val latestFilters = rememberUpdatedState(filters)
    val latestOnChange = rememberUpdatedState(onChange)
    val latestOnFinished = rememberUpdatedState(onChangeFinished)

    Column(
        modifier = modifier
            .widthIn(min = 340.dp, max = 460.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xD91A1C22))
            .border(1.dp, Color(0x2BFFFFFF), RoundedCornerShape(18.dp))
            .padding(horizontal = 18.dp, vertical = 14.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Filtreler",
                color = Color.White,
                fontSize = 21.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onReset,
                enabled = !filters.isDefault || memcSettings.isEnabled
            ) {
                Text(
                    text = "Sıfırla",
                    color = if (filters.isDefault && !memcSettings.isEnabled) Color(0x66FFFFFF) else accent,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "Kapat",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        FilterSliderRow(
            label = "Parlaklık",
            value = filters.brightness,
            accent = accent,
            inactive = trackInactive,
            onValueChange = { latestOnChange.value(latestFilters.value.copy(brightness = it)) },
            onValueChangeFinished = { latestOnFinished.value() }
        )
        FilterSliderRow(
            label = "Doygunluk",
            value = filters.saturation,
            accent = accent,
            inactive = trackInactive,
            onValueChange = { latestOnChange.value(latestFilters.value.copy(saturation = it)) },
            onValueChangeFinished = { latestOnFinished.value() }
        )
        FilterSliderRow(
            label = "Kontrast",
            value = filters.contrast,
            accent = accent,
            inactive = trackInactive,
            onValueChange = { latestOnChange.value(latestFilters.value.copy(contrast = it)) },
            onValueChangeFinished = { latestOnFinished.value() }
        )
        FilterSliderRow(
            label = "Gama",
            value = filters.gamma,
            accent = accent,
            inactive = trackInactive,
            onValueChange = { latestOnChange.value(latestFilters.value.copy(gamma = it)) },
            onValueChangeFinished = { latestOnFinished.value() }
        )
        FilterSliderRow(
            label = "Renk Tonu",
            value = filters.hue,
            accent = accent,
            inactive = trackInactive,
            onValueChange = { latestOnChange.value(latestFilters.value.copy(hue = it)) },
            onValueChangeFinished = { latestOnFinished.value() }
        )
        FilterSliderRow(
            label = "Keskinlik",
            value = filters.sharpness,
            minValue = 0,
            maxValue = 100,
            accent = accent,
            inactive = trackInactive,
            onValueChange = { latestOnChange.value(latestFilters.value.copy(sharpness = it)) },
            onValueChangeFinished = { latestOnFinished.value() }
        )
        Text(
            text = "Uyarı: Keskinlik ekran kartını (GPU) kullanır; yüksek değerler ekstra güç ve cihaz kaynağı tüketebilir.",
            color = Color(0x99FFD580),
            fontSize = 11.sp,
            lineHeight = 14.sp,
            modifier = Modifier.padding(top = 2.dp, bottom = 4.dp)
        )

        if (onMemcChange != null) {
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Color(0x26FFFFFF))
            )
            Spacer(Modifier.height(10.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Akıcı Oynatma (MEMC)",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                val badge = if (memcSettings.isEnabled) {
                    if (memcStatus.active && memcStatus.targetFps > 0) "Aktif · ${memcStatus.targetFps} FPS" else "Açık"
                } else {
                    "Kapalı"
                }
                Text(
                    text = badge,
                    color = if (memcSettings.isEnabled) accent else Color(0x99FFFFFF),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Spacer(Modifier.height(8.dp))
            Text(
                text = "Hedef FPS",
                color = Color(0xCCFFFFFF),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(6.dp))

            val modes = remember(maxDisplayHz) { availableMemcModes(maxDisplayHz) }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                modes.forEach { mode ->
                    val selected = memcSettings.mode == mode
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (selected) accent else Color(0x2EFFFFFF))
                            .clickable { onMemcChange(memcSettings.copy(mode = mode)) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = mode.label,
                            color = if (selected) Color(0xFF0B1220) else Color.White,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
            }

            if (memcSettings.isEnabled) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Isı / Kalite Profili",
                    color = Color(0xCCFFFFFF),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    MemcQuality.values().forEach { q ->
                        val selected = memcSettings.quality == q
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (selected) accent else Color(0x2EFFFFFF))
                                .clickable { onMemcChange(memcSettings.copy(quality = q)) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = q.label,
                                color = if (selected) Color(0xFF0B1220) else Color.White,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                val resTxt = if (memcStatus.videoWidth > 0 && memcStatus.videoHeight > 0) {
                    "${memcStatus.videoWidth}x${memcStatus.videoHeight}"
                } else "-"
                val fpsTxt = if (memcStatus.sourceFps > 0f && memcStatus.targetFps > 0) {
                    "${memcStatus.sourceFps.roundToInt()} → ${memcStatus.targetFps} FPS"
                } else "-"
                val gpuMsTxt = if (memcStatus.avgGpuMs > 0f) {
                    String.format(Locale.US, "%.1f ms", memcStatus.avgGpuMs)
                } else "-"
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0x1FFFFFFF))
                        .padding(horizontal = 10.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = memcStatus.fallbackReason ?: "$resTxt · $fpsTxt · MV 1/${memcStatus.mvDivisor}",
                        color = if (memcStatus.fallbackReason != null) Color(0xFFFFD166) else accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = buildString {
                            if (memcStatus.gpuName.isNotBlank()) append(memcStatus.gpuName).append(" · ")
                            append("GPU ").append(gpuMsTxt).append(" · Isı: ").append(memcStatus.thermalLabel)
                        },
                        color = Color(0xB3FFFFFF),
                        fontSize = 10.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun FilterStepButton(
    isIncrement: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(Color(0xFF2B313D))
            .border(1.dp, Color(0x26FFFFFF), CircleShape)
            .alpha(if (enabled) 1f else 0.38f)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (isIncrement) Icons.Filled.Add else Icons.Filled.Remove,
            contentDescription = if (isIncrement) "Artır" else "Azalt",
            tint = Color.White,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun FilterSliderRow(
    label: String,
    value: Int,
    accent: Color,
    inactive: Color,
    onValueChange: (Int) -> Unit,
    onValueChangeFinished: () -> Unit,
    minValue: Int = -100,
    maxValue: Int = 100
) {
    val onChangeState = rememberUpdatedState(onValueChange)
    val onFinishedState = rememberUpdatedState(onValueChangeFinished)
    var activeDragFrac by remember { mutableStateOf<Float?>(null) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Column(modifier = Modifier.width(74.dp)) {
            Text(
                text = label,
                color = Color(0xFFE5E7EB),
                fontSize = 13.sp,
                maxLines = 1
            )
            Text(
                text = value.toString(),
                color = if (value == 0) Color(0xB3FFFFFF) else accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
        }
        FilterStepButton(
            isIncrement = false,
            enabled = value > minValue,
            onClick = {
                val next = (value - 1).coerceIn(minValue, maxValue)
                if (next != value) {
                    onChangeState.value(next)
                    onFinishedState.value()
                }
            }
        )
        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(42.dp)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        down.consume()
                        var lastSent = Int.MIN_VALUE

                        fun updateFromX(x: Float) {
                            val pad = 8.dp.toPx()
                            val usable = (size.width - pad * 2f).coerceAtLeast(1f)
                            val frac = ((x - pad) / usable).coerceIn(0f, 1f)
                            activeDragFrac = frac
                            val span = (maxValue - minValue).coerceAtLeast(1).toFloat()
                            val newVal = ((frac * span) + minValue).roundToInt().coerceIn(minValue, maxValue)
                            if (newVal != lastSent) {
                                lastSent = newVal
                                onChangeState.value(newVal)
                            }
                        }

                        try {
                            updateFromX(down.position.x)
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                change.consume()
                                if (!change.pressed) break
                                updateFromX(change.position.x)
                            }
                        } finally {
                            activeDragFrac = null
                            onFinishedState.value()
                        }
                    }
                }
        ) {
            val pad = 8.dp.toPx()
            val trackH = 12.dp.toPx()
            val thumbW = 4.5.dp.toPx()
            val thumbH = 30.dp.toPx()
            val gap = 4.dp.toPx()
            val usable = (size.width - pad * 2f).coerceAtLeast(1f)
            val cy = size.height / 2f
            val span = (maxValue - minValue).coerceAtLeast(1).toFloat()
            val frac = activeDragFrac ?: ((value - minValue) / span).coerceIn(0f, 1f)
            val thumbX = pad + usable * frac

            // Sol taraf (aktif dolgu)
            val leftEnd = (thumbX - thumbW / 2f - gap).coerceAtLeast(pad)
            if (leftEnd > pad) {
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(pad, cy - trackH / 2f),
                    size = Size(leftEnd - pad, trackH),
                    cornerRadius = CornerRadius(trackH / 2f, trackH / 2f)
                )
            }

            // Sağ taraf (pasif yol)
            val rightStart = (thumbX + thumbW / 2f + gap).coerceAtMost(size.width - pad)
            if (size.width - pad > rightStart) {
                drawRoundRect(
                    color = inactive,
                    topLeft = Offset(rightStart, cy - trackH / 2f),
                    size = Size((size.width - pad) - rightStart, trackH),
                    cornerRadius = CornerRadius(trackH / 2f, trackH / 2f)
                )
            }

            // Dikey hap tutamaç
            drawRoundRect(
                color = accent,
                topLeft = Offset(thumbX - thumbW / 2f, cy - thumbH / 2f),
                size = Size(thumbW, thumbH),
                cornerRadius = CornerRadius(thumbW / 2f, thumbW / 2f)
            )
        }
        FilterStepButton(
            isIncrement = true,
            enabled = value < maxValue,
            onClick = {
                val next = (value + 1).coerceIn(minValue, maxValue)
                if (next != value) {
                    onChangeState.value(next)
                    onFinishedState.value()
                }
            }
        )
    }
}
