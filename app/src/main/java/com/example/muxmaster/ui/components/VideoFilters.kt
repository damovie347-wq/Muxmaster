package com.example.muxmaster.ui.components

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Gerçek zamanlı video görüntü filtreleri (-100 .. +100, varsayılan 0).
 * Tüm değerler 0 iken [isDefault] true olur ve oynatıcı sıfır GPU kopyalamalı
 * `SurfaceView` yolunu kullanmaya devam eder.
 */
@Immutable
data class VideoFilters(
    val brightness: Int = 0,
    val saturation: Int = 0,
    val contrast: Int = 0,
    val gamma: Int = 0,
    val hue: Int = 0
) {
    val isDefault: Boolean
        get() = brightness == 0 && saturation == 0 && contrast == 0 && gamma == 0 && hue == 0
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
        float3 rgb = clamp(float3(c.rgb), 0.0, 1.0);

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

        return half4(half3(clamp(rgb, 0.0, 1.0)), c.a);
    }
"""

internal fun applyVideoFiltersToTextureView(tv: TextureView, filters: VideoFilters) {
    if (filters.isDefault) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { tv.setRenderEffect(null) }
        }
        runCatching { tv.setLayerPaint(null) }
        return
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val appliedShader = runCatching {
            val shader = RuntimeShader(AGSL_FILTER_SHADER)
            val brightness = (filters.brightness / 100f) * 0.45f
            val contrast = (1f + filters.contrast / 100f * 0.8f).coerceIn(0.2f, 1.8f)
            val saturation = (1f + filters.saturation / 100f).coerceIn(0f, 2f)
            val gammaInv = 2.0.pow(-filters.gamma / 100.0).toFloat().coerceIn(0.35f, 2.8f)
            val hueRad = Math.toRadians(filters.hue * 1.8).toFloat()

            shader.setFloatUniform("uBrightness", brightness)
            shader.setFloatUniform("uContrast", contrast)
            shader.setFloatUniform("uSaturation", saturation)
            shader.setFloatUniform("uGammaInv", gammaInv)
            shader.setFloatUniform("uHueRad", hueRad)

            tv.setLayerPaint(null)
            tv.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "contents"))
            true
        }.getOrDefault(false)
        if (appliedShader) return
    }

    // API 26–32 (veya RuntimeShader yedek yolu): tek geçişli donanım ColorMatrixColorFilter
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        runCatching { tv.setRenderEffect(null) }
    }
    val cm = buildFallbackColorMatrix(filters)
    val paint = Paint().apply {
        colorFilter = ColorMatrixColorFilter(cm)
    }
    runCatching { tv.setLayerPaint(paint) }
}

private fun buildFallbackColorMatrix(filters: VideoFilters): ColorMatrix {
    val result = ColorMatrix()

    // Doygunluk
    if (filters.saturation != 0) {
        val sat = ColorMatrix()
        sat.setSaturation((1f + filters.saturation / 100f).coerceIn(0f, 2f))
        result.postConcat(sat)
    }

    // Renk Tonu (Hue)
    if (filters.hue != 0) {
        val angle = Math.toRadians(filters.hue * 1.8).toFloat()
        val cosVal = cos(angle.toDouble()).toFloat()
        val sinVal = sin(angle.toDouble()).toFloat()
        val lumR = 0.213f
        val lumG = 0.715f
        val lumB = 0.072f
        val hueMat = ColorMatrix(
            floatArrayOf(
                lumR + cosVal * (1 - lumR) + sinVal * (-lumR), lumG + cosVal * (-lumG) + sinVal * (-lumG), lumB + cosVal * (-lumB) + sinVal * (1 - lumB), 0f, 0f,
                lumR + cosVal * (-lumR) + sinVal * 0.143f, lumG + cosVal * (1 - lumG) + sinVal * 0.140f, lumB + cosVal * (-lumB) + sinVal * (-0.283f), 0f, 0f,
                lumR + cosVal * (-lumR) + sinVal * (-(1 - lumR)), lumG + cosVal * (-lumG) + sinVal * lumG, lumB + cosVal * (1 - lumB) + sinVal * lumB, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
        )
        result.postConcat(hueMat)
    }

    // Kontrast + Parlaklık + Gama yaklaşımı
    val contrast = (1f + filters.contrast / 100f * 0.8f).coerceIn(0.2f, 1.8f)
    val gammaLift = (filters.gamma / 100f) * 36f
    val brightOffset = (filters.brightness / 100f) * 115f + gammaLift
    val translate = (1f - contrast) * 127.5f + brightOffset
    val bcMat = ColorMatrix(
        floatArrayOf(
            contrast, 0f, 0f, 0f, translate,
            0f, contrast, 0f, 0f, translate,
            0f, 0f, contrast, 0f, translate,
            0f, 0f, 0f, 1f, 0f
        )
    )
    result.postConcat(bcMat)
    return result
}

@Composable
internal fun VideoFiltersPanel(
    filters: VideoFilters,
    onChange: (VideoFilters) -> Unit,
    onReset: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = Color(0xFF4ECDC4)
    Column(
        modifier = modifier
            .widthIn(min = 260.dp, max = 330.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xD914161D))
            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Filtreler",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onReset,
                enabled = !filters.isDefault
            ) {
                Text(
                    text = "Sıfırla",
                    color = if (filters.isDefault) Color(0x66FFFFFF) else accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "Kapat",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Spacer(Modifier.height(4.dp))

        FilterSliderRow(
            label = "Parlaklık",
            value = filters.brightness,
            accent = accent,
            onValueChange = { onChange(filters.copy(brightness = it)) }
        )
        FilterSliderRow(
            label = "Doygunluk",
            value = filters.saturation,
            accent = accent,
            onValueChange = { onChange(filters.copy(saturation = it)) }
        )
        FilterSliderRow(
            label = "Kontrast",
            value = filters.contrast,
            accent = accent,
            onValueChange = { onChange(filters.copy(contrast = it)) }
        )
        FilterSliderRow(
            label = "Gama",
            value = filters.gamma,
            accent = accent,
            onValueChange = { onChange(filters.copy(gamma = it)) }
        )
        FilterSliderRow(
            label = "Renk Tonu",
            value = filters.hue,
            accent = accent,
            onValueChange = { onChange(filters.copy(hue = it)) }
        )
    }
}

@Composable
private fun FilterSliderRow(
    label: String,
    value: Int,
    accent: Color,
    onValueChange: (Int) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
    ) {
        Column(modifier = Modifier.width(74.dp)) {
            Text(
                text = label,
                color = Color(0xFFE5E7EB),
                fontSize = 12.sp,
                maxLines = 1
            )
            Text(
                text = value.toString(),
                color = if (value == 0) Color(0x99FFFFFF) else accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onValueChange(it.roundToInt().coerceIn(-100, 100)) },
            valueRange = -100f..100f,
            colors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent,
                inactiveTrackColor = Color(0x44FFFFFF)
            ),
            modifier = Modifier
                .weight(1f)
                .height(34.dp)
        )
    }
}
