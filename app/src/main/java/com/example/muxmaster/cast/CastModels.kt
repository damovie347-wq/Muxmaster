package com.example.muxmaster.cast

import android.net.Uri

enum class CastProtocol {
    GOOGLE_CAST,
    DLNA,
    AIRPLAY
}

enum class CastConnectionState {
    IDLE,
    DISCOVERING,
    CONNECTING,
    CONNECTED,
    ERROR
}

/**
 * Uzak oynatıcıdaki ses veya altyazı izi bilgisi.
 */
data class CastTrackInfo(
    val id: Long,
    val name: String,
    val language: String?,
    val isSelected: Boolean
)

data class CastDevice(
    val id: String,
    val name: String,
    val protocol: CastProtocol,
    val address: String,
    val port: Int = 0,
    val modelName: String? = null,
    val manufacturer: String? = null,
    val controlUrl: String? = null,
    val renderingControlUrl: String? = null,
    val locationUrl: String? = null,
    val castRouteId: String? = null
)

/**
 * Yayın başlatma isteği.
 *
 * @property routeThroughPhone `true` ise uzak HTTP/HTTPS bağlantıları bile telefon üzerinden
 *   vekalet (proxy) edilerek sunulur; `false` ve özel header yoksa doğrudan URL TV'ye iletilir.
 * @property audioUrl Video-only (ör. YouTube DASH) akışlarda ayrı ses akışının URL'si.
 *   Dolu olduğunda yerel sunucu üzerinden sıfır-transcode canlı remux başlatılır.
 * @property fallbackMuxedUrl Ayrık DASH remux başarısız olursa veya zaman aşımına uğrarsa
 *   otomatik olarak kullanılacak ses+görüntü birleşik (muxed MP4) yedek akış URL'si.
 * @property alternateStreams YouTube için, [mediaUri]/[audioUrl] çiftinin yedekleri `(videoUrl, audioUrl?)`
 *   (`audioUrl == null` -> muxed). Cast başlamadan önce [YouTubeCastProbe] ile doğrulanır; ilk çalışan
 *   çift kullanılır. Boşsa hiçbir ön doğrulama yapılmaz (eski davranış).
 * @property refreshStreams YouTube için: hiçbir aday doğrulanamazsa (ör. çözülen URL setinin ses akışı
 *   403 veriyorsa) YouTube bağlantısını yeniden çözüp taze bir [CastMediaRequest] üretir; `null` dönerse
 *   yenileme başarısızdır. Ağ I/O yapar, yalnızca arka plan iş parçacığında çağrılır. Bkz. [YouTubeCastProbe].
 */
data class CastMediaRequest(
    val mediaUri: Uri,
    val title: String = "MuxMaster Cast",
    val mimeType: String? = null,
    val subtitleUri: Uri? = null,
    val subtitleLanguage: String = "tr",
    val subtitleLabel: String = "Altyazı",
    val startPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val headers: Map<String, String> = emptyMap(),
    val routeThroughPhone: Boolean = false,
    val audioUrl: String? = null,
    val fallbackMuxedUrl: String? = null,
    val initialAudioTracks: List<CastTrackInfo> = emptyList(),
    val initialSubtitleTracks: List<CastTrackInfo> = emptyList(),
    val alternateStreams: List<Pair<String, String?>> = emptyList(),
    val refreshStreams: (() -> CastMediaRequest?)? = null
)

/**
 * Aktif Cast oturumunun anlık durumu ve kontrol metrikleri.
 */
data class CastPlaybackState(
    val connectionState: CastConnectionState = CastConnectionState.IDLE,
    val activeDevice: CastDevice? = null,
    val mediaTitle: String = "",
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float = 1f,
    val isMuted: Boolean = false,
    val streamUrl: String? = null,
    val subtitleUrl: String? = null,
    val errorMessage: String? = null,
    val isDirectUrl: Boolean = false,
    val transferRateBytesPerSec: Long = 0L,
    val playbackRate: Float = 1f,
    val isLooping: Boolean = false,
    val hasSubtitle: Boolean = false,
    val subtitleLabel: String? = null,
    val audioTracks: List<CastTrackInfo> = emptyList(),
    val activeAudioTrackId: Long? = null,
    val subtitleTracks: List<CastTrackInfo> = emptyList(),
    val activeSubtitleTrackId: Long? = null,
    val playAudioOnPhone: Boolean = false,
    val phoneAudioDelayMs: Long = 0L
)
