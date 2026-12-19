package com.example.muxmaster.cast

import android.net.Uri
import com.example.muxmaster.data.YouTubeQuality
import com.example.muxmaster.data.YouTubeResolver

/**
 * YouTube Cast için "taze URL seti" üretici ([CastMediaRequest.refreshStreams] kancasının gövdesi).
 *
 * Neden gerekli: çözülen googlevideo URL setinin sağlığı çözümleme anına bağlıdır. Bazı çözümlemelerde
 * ses akışı (itag 140) derin ofsette 403 verir; aynı URL'ler tekrar denendikçe hep bozuk kalır, birkaç
 * saniye sonraki yeni çözümleme ise sorunsuz çalışabilir. [YouTubeCastProbe] hiçbir aday doğrulayamazsa
 * bu sınıf ile video yeniden çözülür ve aynı kalite/ses izi için yeni (video, ses) çifti üretilir.
 *
 * Ağ I/O yapar (bloklayıcı); yalnızca arka plan iş parçacığında çağrılmalıdır.
 */
internal object YouTubeCastRefresh {
    private const val LOG_TAG = "PROBE"

    /**
     * @param template Özgün istek; sürelik/altyazı/başlık gibi alanlar buradan kopyalanır.
     * @param qualityLabel/qualityHeight/qualityCodec Telefonda seçili (ve Cast'e gönderilen) kalite.
     * @param audioTrackId Seçili YouTube ses izinin kimliği (yoksa `null`).
     * @return Yeni istek (alternateStreams dolu, refreshStreams `null`) ya da çözümleme başarısızsa `null`.
     */
    fun buildFreshRequest(
        watchUrl: String,
        template: CastMediaRequest,
        qualityLabel: String,
        qualityHeight: Int,
        qualityCodec: String,
        audioTrackId: String?
    ): CastMediaRequest? {
        val resolved = YouTubeResolver.resolve(watchUrl, forceRefreshVisitor = true)
        val qualities = resolved.qualities
        if (qualities.isEmpty()) return null

        val q: YouTubeQuality = qualities.firstOrNull { it.label == qualityLabel && !it.isHls }
            ?: qualities.firstOrNull { it.height == qualityHeight && it.codec == qualityCodec && !it.isHls }
            ?: qualities.firstOrNull { it.height == qualityHeight && !it.isHls }
            ?: YouTubeResolver.pickDefaultQuality(qualities)
        if (q.isHls) return null

        val track = resolved.audioTracks.firstOrNull { it.id == audioTrackId }
            ?: resolved.audioTracks.firstOrNull { it.isOriginal }
            ?: resolved.audioTracks.firstOrNull()

        val pair = q.resolveCastStream(selectedTrack = track)
        val videoUrl = pair.first
        val audioUrl = pair.second
        if (videoUrl.isBlank()) return null
        if (!q.isMuxed && audioUrl == null) return null

        val muxedForAlternates = qualities
            .filter { it.isMuxed && !it.isHls && it.videoUrl.isNotBlank() }
            .sortedWith(
                compareByDescending<YouTubeQuality> { it.codec == "H.264" }
                    .thenByDescending { it.height }
            )
            .map { it.videoUrl }
        val alternates = q.castAlternateStreams(
            primaryVideoUrl = videoUrl,
            primaryAudioUrl = audioUrl,
            muxedUrls = muxedForAlternates
        )

        val bestMuxedUrl = qualities
            .filter { it.isMuxed && it.videoUrl.isNotBlank() }
            .sortedWith(
                compareByDescending<YouTubeQuality> { it.codec == "H.264" }
                    .thenByDescending { it.height }
                    .thenByDescending { it.bitrateBps }
            )
            .firstOrNull()?.videoUrl
            ?: q.fallbackMuxedUrl
        val hlsUrl = q.hlsManifestUrl ?: qualities.firstNotNullOfOrNull { it.hlsManifestUrl }
        val fallbackMuxed = bestMuxedUrl ?: hlsUrl

        val headers = mapOf(
            "User-Agent" to YouTubeResolver.userAgentForStreamUrl(videoUrl),
            "Referer" to "https://www.youtube.com/",
            "Origin" to "https://www.youtube.com"
        )

        CastDiagLogger.log(
            LOG_TAG,
            "Taze çözüm: ${qualities.size} kalite, seçilen=${q.shortLabel} muxed=${q.isMuxed} yedek=${alternates.size}"
        )
        return template.copy(
            mediaUri = Uri.parse(videoUrl),
            audioUrl = audioUrl,
            headers = headers,
            fallbackMuxedUrl = fallbackMuxed,
            alternateStreams = alternates,
            refreshStreams = null
        )
    }
}
