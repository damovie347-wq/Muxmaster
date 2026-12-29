package com.example.muxmaster.data

import android.content.Context
import android.content.pm.ActivityInfo
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.view.Display
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import java.util.Locale

/**
 * Ekranın ve donanım dekoderlerinin gerçek HDR yeteneklerini algılayan ve
 * pencere/dekoder renk yönetimini sıfır ek yükle koordine eden yardımcı sınıf.
 */
object HdrDisplayHelper {

    data class DisplayHdrCaps(
        val supportsHdr10: Boolean,
        val supportsHdr10Plus: Boolean,
        val supportsHlg: Boolean,
        val supportsDolbyVision: Boolean
    ) {
        val supportsAnyHdr: Boolean
            get() = supportsHdr10 || supportsHdr10Plus || supportsHlg || supportsDolbyVision
    }

    @Volatile
    private var cachedHwDolbyVisionDecoder: Boolean? = null

    /**
     * Aktif ekranın gerçek donanımsal HDR desteğini sorgular.
     * API 34+ üzerinde deprecated `hdrCapabilities` yerine `display.mode.supportedHdrTypes` tercih edilir.
     */
    @Suppress("DEPRECATION")
    fun queryDisplayHdrCaps(context: Context): DisplayHdrCaps {
        val types: IntArray = runCatching {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            val display: Display? = if (Build.VERSION.SDK_INT >= 30) {
                runCatching { context.display }.getOrNull() ?: dm?.getDisplay(Display.DEFAULT_DISPLAY)
            } else {
                dm?.getDisplay(Display.DEFAULT_DISPLAY)
            }
            if (display == null) {
                intArrayOf()
            } else if (Build.VERSION.SDK_INT >= 34) {
                display.mode?.supportedHdrTypes?.takeIf { it.isNotEmpty() }
                    ?: display.hdrCapabilities?.supportedHdrTypes
                    ?: intArrayOf()
            } else {
                display.hdrCapabilities?.supportedHdrTypes ?: intArrayOf()
            }
        }.getOrDefault(intArrayOf())

        var hdr10 = false
        var hdr10Plus = false
        var hlg = false
        var dv = false
        for (t in types) {
            when (t) {
                Display.HdrCapabilities.HDR_TYPE_HDR10 -> hdr10 = true
                Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> hdr10Plus = true
                Display.HdrCapabilities.HDR_TYPE_HLG -> hlg = true
                Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> dv = true
            }
        }
        return DisplayHdrCaps(
            supportsHdr10 = hdr10,
            supportsHdr10Plus = hdr10Plus,
            supportsHlg = hlg,
            supportsDolbyVision = dv
        )
    }

    /**
     * Cihazda gerçekten donanımsal Dolby Vision dekoderi olup olmadığını tek seferlik kontrol eder.
     * Samsung Galaxy S10+ / Galaxy Tab S9 gibi cihazlarda false döner.
     */
    fun hasHardwareDolbyVisionDecoder(): Boolean {
        cachedHwDolbyVisionDecoder?.let { return it }
        val result = runCatching {
            val infos = MediaCodecUtil.getDecoderInfos(MimeTypes.VIDEO_DOLBY_VISION, false, false)
            infos.any { info ->
                val name = info.name.lowercase(Locale.US)
                val soft = info.softwareOnly || PlayerPerf.isSoftwareDecoderName(name)
                info.hardwareAccelerated && !soft
            }
        }.getOrDefault(false)
        cachedHwDolbyVisionDecoder = result
        return result
    }

    /**
     * Cihazın hem ekran hem donanım dekoderi düzeyinde gerçek Dolby Vision desteği var mı?
     */
    fun deviceSupportsDolbyVision(context: Context): Boolean {
        val caps = queryDisplayHdrCaps(context)
        return caps.supportsDolbyVision && hasHardwareDolbyVisionDecoder()
    }

    /**
     * Bir Media3 [Format]'ın HDR (HDR10, HDR10+, HLG veya Dolby Vision) olup olmadığını belirler.
     * Yalnızca `ColorInfo.isTransferHdr()` değil; eksik container etiketlerini yakalamak için
     * `hdrStaticInfo`, MIME tipi ve Dolby Vision codec profillerini de kontrol eder.
     */
    fun isFormatHdr(format: Format?): Boolean {
        if (format == null) return false
        val ci = format.colorInfo
        if (ci != null) {
            if (ColorInfo.isTransferHdr(ci)) return true
            if (ci.colorTransfer == C.COLOR_TRANSFER_ST2084 || ci.colorTransfer == C.COLOR_TRANSFER_HLG) {
                return true
            }
            val staticInfo = ci.hdrStaticInfo
            if (staticInfo != null && staticInfo.isNotEmpty()) {
                return true
            }
        }
        return isDolbyVisionFormat(format)
    }

    fun isDolbyVisionFormat(format: Format?): Boolean {
        if (format == null) return false
        if (format.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION) return true
        val codecs = format.codecs?.lowercase(Locale.US) ?: return false
        return codecs.contains("dvhe.") ||
            codecs.contains("dvh1.") ||
            codecs.contains("dvav.") ||
            codecs.contains("dav1.") ||
            codecs.startsWith("dovi")
    }

    /**
     * Dolby Vision Profile 7 (UHD Blu-ray) ve Profile 8.x (HDR10/HLG uyumlu) akışlar
     * geriye uyumlu bir HEVC Main10 temel katmanı (base layer) taşır.
     * Dolby Vision desteklemeyen cihazlarda bu akışlar doğrudan donanımsal HEVC Main10
     * HDR10 dekoderiyle kayıpsız ve sıfır CPU yüküyle oynatılabilir.
     */
    fun isBackwardCompatibleDolbyVisionHevc(format: Format?): Boolean {
        if (format == null) return false
        val codecs = format.codecs?.lowercase(Locale.US).orEmpty()
        if (codecs.isEmpty()) return format.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION
        // Profile 5 (dvhe.05 / dvh1.05) IPTPQc2 olduğu için HEVC base layer olarak doğrudan SDR/HDR10 değildir.
        if (codecs.contains("dvhe.05") || codecs.contains("dvh1.05")) return false
        // Profile 10 (AV1 tabanlı) HEVC değildir.
        if (codecs.contains("dav1.")) return false
        return codecs.contains("dvhe.07") ||
            codecs.contains("dvh1.07") ||
            codecs.contains("dvhe.08") ||
            codecs.contains("dvh1.08") ||
            codecs.contains("dvhe.04") ||
            codecs.contains("dvh1.04") ||
            codecs.contains("dvhe.09") ||
            codecs.contains("dvh1.09")
    }

    /**
     * Dolby Vision Profile 5 (IPTPQc2, geriye uyumlu olmayan) kontrolü.
     */
    fun isDolbyVisionProfile5(format: Format?): Boolean {
        val codecs = format?.codecs?.lowercase(Locale.US) ?: return false
        return codecs.contains("dvhe.05") || codecs.contains("dvh1.05")
    }

    /**
     * EGL / MediaCodec için etkili HDR transfer fonksiyonunu döndürür:
     * - [C.COLOR_TRANSFER_ST2084] (HDR10, HDR10+, DV P7/P8/P4/P9)
     * - [C.COLOR_TRANSFER_HLG] (HLG)
     * - 0 (SDR veya geriye uyumlu olmayan DV P5)
     */
    fun resolveHdrTransfer(format: Format?): Int {
        if (format == null) return 0
        val ci = format.colorInfo
        if (ci != null) {
            if (ci.colorTransfer == C.COLOR_TRANSFER_ST2084) return C.COLOR_TRANSFER_ST2084
            if (ci.colorTransfer == C.COLOR_TRANSFER_HLG) return C.COLOR_TRANSFER_HLG
            val staticInfo = ci.hdrStaticInfo
            if (staticInfo != null && staticInfo.isNotEmpty()) return C.COLOR_TRANSFER_ST2084
        }
        if (isBackwardCompatibleDolbyVisionHevc(format)) return C.COLOR_TRANSFER_ST2084
        return 0
    }

    /**
     * Verilen video içeriği ve cihaz ekran yeteneklerine göre en doğru pencere renk modunu döner.
     * - HDR video + HDR destekli ekran -> ActivityInfo.COLOR_MODE_HDR
     * - SDR video veya SDR ekran -> ActivityInfo.COLOR_MODE_DEFAULT
     */
    fun resolveWindowColorMode(context: Context, isHdrContent: Boolean): Int {
        if (Build.VERSION.SDK_INT < 26) return ActivityInfo.COLOR_MODE_DEFAULT
        if (!isHdrContent) return ActivityInfo.COLOR_MODE_DEFAULT
        val caps = queryDisplayHdrCaps(context)
        return if (caps.supportsAnyHdr) {
            ActivityInfo.COLOR_MODE_HDR
        } else {
            ActivityInfo.COLOR_MODE_DEFAULT
        }
    }

    /**
     * MediaFormat üzerinde HDR renk transfer bilgisi var mı kontrol eder (eksik ExoPlayer
     * Format.colorInfo durumlarını yakalamak için).
     */
    fun isMediaFormatHdr(mediaFormat: MediaFormat): Boolean {
        val transfer = runCatching {
            if (mediaFormat.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) {
                mediaFormat.getInteger(MediaFormat.KEY_COLOR_TRANSFER)
            } else -1
        }.getOrDefault(-1)
        if (transfer == MediaFormat.COLOR_TRANSFER_ST2084 || transfer == MediaFormat.COLOR_TRANSFER_HLG) {
            return true
        }
        val hasStaticInfo = runCatching {
            mediaFormat.containsKey(MediaFormat.KEY_HDR_STATIC_INFO) &&
                (mediaFormat.getByteBuffer(MediaFormat.KEY_HDR_STATIC_INFO)?.remaining() ?: 0) > 0
        }.getOrDefault(false)
        if (hasStaticInfo) return true
        return false
    }

    /**
     * İstatistikler ve debug logları için okunabilir HDR türü etiketi.
     */
    fun describeFormatHdr(format: Format?): String {
        if (format == null) return "SDR"
        val codecs = format.codecs?.lowercase(Locale.US).orEmpty()
        if (isDolbyVisionFormat(format)) {
            return when {
                codecs.contains("dvhe.05") || codecs.contains("dvh1.05") -> "Dolby Vision P5"
                codecs.contains("dvhe.07") || codecs.contains("dvh1.07") -> "Dolby Vision P7 (HDR10 uyumlu)"
                codecs.contains("dvhe.08") || codecs.contains("dvh1.08") -> "Dolby Vision P8 (HDR10 uyumlu)"
                else -> "Dolby Vision"
            }
        }
        val ci = format.colorInfo ?: return "SDR"
        return when (ci.colorTransfer) {
            C.COLOR_TRANSFER_ST2084 -> if (ci.hdrStaticInfo != null) "HDR10 / PQ" else "PQ (HDR)"
            C.COLOR_TRANSFER_HLG -> "HLG (HDR)"
            else -> if (ci.hdrStaticInfo != null) "HDR" else "SDR"
        }
    }

    /**
     * Verilen `MediaCodecInfo`'nun donanımsal HDR10 / HLG profilini destekleyip desteklemediğini kontrol eder.
     */
    fun supportsHevcMain10(mimeType: String, info: MediaCodecInfo): Boolean {
        return runCatching {
            val caps = info.getCapabilitiesForType(mimeType)
            caps.profileLevels.any { pl ->
                pl.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 ||
                    pl.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 ||
                    (Build.VERSION.SDK_INT >= 29 && pl.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus)
            }
        }.getOrDefault(false)
    }
}
