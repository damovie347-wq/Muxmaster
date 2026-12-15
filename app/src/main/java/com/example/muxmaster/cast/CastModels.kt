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

data class CastMediaRequest(
    val mediaUri: Uri,
    val title: String = "MuxMaster Cast",
    val mimeType: String? = null,
    val subtitleUri: Uri? = null,
    val subtitleLanguage: String = "tr",
    val subtitleLabel: String = "Altyazı",
    val startPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val headers: Map<String, String> = emptyMap()
)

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
    val errorMessage: String? = null
)
