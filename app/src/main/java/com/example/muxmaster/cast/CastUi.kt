package com.example.muxmaster.cast

import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.RotateLeft
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.SubtitlesOff
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VolumeMute
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import java.util.Locale

private val CastPanelBg = Color(0xFF141821)
private val CastCardBg = Color(0xFF1C222E)
private val CastAccent = Color(0xFF66C2B4)
private val CastDirectGreen = Color(0xFF34D399)
private val CastProxyAmber = Color(0xFFFBBF24)
private val CastBorder = Color(0xFF2B3344)
private val CastMutedText = Color(0xFF9AA4B8)

@Composable
private fun NonDimmingCastDialog(
    onDismissRequest: () -> Unit,
    content: @Composable () -> Unit
) {
    Dialog(onDismissRequest = onDismissRequest) {
        val dlgView = LocalView.current
        SideEffect {
            (dlgView.parent as? DialogWindowProvider)?.window?.let { w ->
                w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                w.setWindowAnimations(0)
            }
        }
        content()
    }
}

/**
 * Ağdaki Chromecast, DLNA ve AirPlay cihazlarını listeleyen Compose seçici penceresi.
 */
@Composable
fun CastDevicePickerDialog(
    visible: Boolean,
    devices: List<CastDevice>,
    isDiscovering: Boolean,
    activeDevice: CastDevice?,
    routeThroughPhone: Boolean,
    onRouteThroughPhoneChange: (Boolean) -> Unit,
    isLocalOrDriveMedia: Boolean = false,
    errorMessage: String? = null,
    onRefresh: () -> Unit,
    onDeviceSelected: (CastDevice) -> Unit,
    onDisconnect: () -> Unit = {},
    onDismiss: () -> Unit
) {
    if (!visible) return

    NonDimmingCastDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            tonalElevation = 8.dp,
            shadowElevation = 12.dp,
            color = CastPanelBg,
            contentColor = Color.White,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, CastBorder, RoundedCornerShape(20.dp))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .padding(18.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Cast,
                        contentDescription = null,
                        tint = CastAccent
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "TV / Cihaz Seç",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onRefresh, enabled = !isDiscovering) {
                        if (isDiscovering) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = CastAccent
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Yenile",
                                tint = Color.White
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Kapat",
                            tint = CastMutedText
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Telefon üzerinden Proxy yönlendirme seçeneği
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(CastCardBg)
                        .border(1.dp, CastBorder, RoundedCornerShape(12.dp))
                        .clickable { onRouteThroughPhoneChange(!routeThroughPhone) }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PhoneAndroid,
                            contentDescription = null,
                            tint = if (routeThroughPhone) CastAccent else CastMutedText,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Videoyu telefon aracılığıyla yönlendir (Proxy)",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = routeThroughPhone,
                            onCheckedChange = onRouteThroughPhoneChange,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = CastPanelBg,
                                checkedTrackColor = CastAccent,
                                uncheckedThumbColor = CastMutedText,
                                uncheckedTrackColor = CastBorder
                            )
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Kapalıyken internet linkleri doğrudan TV'ye gönderilir (en hızlı, sıfır pil/veri); açıldığında veya yerel videolarda telefon üzerinden sıfır-transcode aktarılır.",
                        style = MaterialTheme.typography.labelSmall,
                        color = CastMutedText,
                        lineHeight = 15.sp
                    )
                    if (isLocalOrDriveMedia) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(CastAccent.copy(alpha = 0.14f))
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Info,
                                contentDescription = null,
                                tint = CastAccent,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Yerel / Drive dosyaları otomatik telefon üzerinden sıfır-transcode aktarılır",
                                style = MaterialTheme.typography.labelSmall,
                                color = CastAccent
                            )
                        }
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = errorMessage,
                        color = Color(0xFFFF6B6B),
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = CastBorder)
                Spacer(modifier = Modifier.height(10.dp))

                if (devices.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            if (isDiscovering) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(28.dp),
                                    color = CastAccent
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = "Ağdaki Chromecast, DLNA ve AirPlay cihazları aranıyor...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = CastMutedText,
                                    textAlign = TextAlign.Center
                                )
                            } else {
                                Text(
                                    text = "Uyumlu cihaz bulunamadı. TV ve telefonun aynı Wi-Fi ağında olduğundan emin olun.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = CastMutedText,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(min = 64.dp, max = 260.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(devices, key = { it.id }) { device ->
                            val isSelected = activeDevice?.id == device.id
                            CastDeviceRow(
                                device = device,
                                isSelected = isSelected,
                                onClick = { onDeviceSelected(device) }
                            )
                        }
                    }
                }

                if (activeDevice != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = onDisconnect) {
                            Text(
                                text = "Bağlantıyı Kes",
                                color = Color(0xFFFF6B6B)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CastDeviceRow(
    device: CastDevice,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val containerColor = if (isSelected) {
        CastAccent.copy(alpha = 0.18f)
    } else {
        CastCardBg
    }
    val borderColor = if (isSelected) CastAccent else CastBorder

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(containerColor)
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(CastAccent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isSelected) Icons.Rounded.CastConnected else Icons.Rounded.Tv,
                contentDescription = null,
                tint = CastAccent,
                modifier = Modifier.size(20.dp)
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = device.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val subtitle = device.modelName?.takeIf { it.isNotBlank() } ?: device.address
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = CastMutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        ProtocolBadge(protocol = device.protocol)
    }
}

@Composable
private fun ProtocolBadge(protocol: CastProtocol) {
    val (label, badgeColor) = when (protocol) {
        CastProtocol.GOOGLE_CAST -> "Chromecast" to Color(0xFF3B82F6)
        CastProtocol.DLNA -> "DLNA / TV" to CastAccent
        CastProtocol.AIRPLAY -> "AirPlay" to Color(0xFFA855F7)
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = badgeColor.copy(alpha = 0.20f)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = badgeColor,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

private enum class CastControlPopup {
    NONE,
    SUBTITLES,
    AUDIO_TRACKS,
    PHONE_AUDIO,
    VOLUME,
    SPEED,
    SEEK_POSITION,
    TRANSFORM
}

/**
 * Web Video Caster kalitesinde tam donanımlı Cast kontrol paneli.
 */
@Composable
fun ActiveCastControlBar(
    playbackState: CastPlaybackState,
    onPlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onStop: () -> Unit,
    onPickSubtitle: () -> Unit = {},
    onRemoveSubtitle: () -> Unit = {},
    onSelectAudioTrack: (Long) -> Unit = {},
    onSelectSubtitleTrack: (Long?) -> Unit = {},
    onTogglePlayAudioOnPhone: (Boolean) -> Unit = {},
    onPhoneAudioDelayChange: (Long) -> Unit = {},
    onSyncPhoneAudio: () -> Unit = {},
    onPlaybackRateChange: (Float) -> Unit = {},
    onToggleLoop: () -> Unit = {},
    onZoomIn: (() -> Unit)? = null,
    onZoomOut: (() -> Unit)? = null,
    onRotateLeft: (() -> Unit)? = null,
    onRotateRight: (() -> Unit)? = null,
    onResetTransform: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val showBar = playbackState.connectionState == CastConnectionState.CONNECTED ||
        playbackState.connectionState == CastConnectionState.CONNECTING

    AnimatedVisibility(visible = showBar, modifier = modifier) {
        var activePopup by remember { mutableStateOf(CastControlPopup.NONE) }
        var draggingSeek by remember { mutableStateOf(false) }
        var dragFraction by remember { mutableFloatStateOf(0f) }
        var lastNonZeroVolume by remember { mutableFloatStateOf(1f) }

        if (playbackState.volume > 0.02f) {
            lastNonZeroVolume = playbackState.volume
        }

        val durationMs = playbackState.durationMs.coerceAtLeast(0L)
        val currentMs = playbackState.positionMs.coerceIn(0L, durationMs.coerceAtLeast(1L))
        val sliderValue = if (draggingSeek) {
            dragFraction
        } else if (durationMs > 0L) {
            (currentMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

        val devName = playbackState.activeDevice?.name ?: "TV Cihazı"
        val isConnecting = playbackState.connectionState == CastConnectionState.CONNECTING

        Surface(
            shape = RoundedCornerShape(20.dp),
            tonalElevation = 4.dp,
            shadowElevation = 8.dp,
            color = Color(0xFF161A22),
            contentColor = Color.White,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(20.dp))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                // 1. Başlık + Bağlı TV adı
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CastConnected,
                        contentDescription = null,
                        tint = CastAccent,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = playbackState.mediaTitle.ifBlank { devName },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (isConnecting) "$devName · Bağlanılıyor..." else devName,
                            style = MaterialTheme.typography.labelSmall,
                            color = CastMutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (isConnecting || playbackState.isBuffering) {
                    LinearProgressIndicator(
                        color = CastAccent,
                        trackColor = Color.White.copy(alpha = 0.08f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .height(2.dp)
                    )
                }

                // 2. Seek slider + zamanlar
                Spacer(modifier = Modifier.height(6.dp))
                Slider(
                    value = sliderValue,
                    enabled = durationMs > 0L,
                    onValueChange = { frac ->
                        draggingSeek = true
                        dragFraction = frac
                    },
                    onValueChangeFinished = {
                        draggingSeek = false
                        if (durationMs > 0L) {
                            onSeekTo((dragFraction * durationMs).toLong())
                        }
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = CastAccent,
                        inactiveTrackColor = Color.White.copy(alpha = 0.14f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val shownPos = if (draggingSeek && durationMs > 0L) {
                        (dragFraction * durationMs).toLong()
                    } else {
                        currentMs
                    }
                    Text(
                        text = formatCastTime(shownPos),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (durationMs > 0L) CastAccent else CastMutedText,
                        fontWeight = if (durationMs > 0L) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = if (durationMs > 0L) {
                            Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { activePopup = CastControlPopup.SEEK_POSITION }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        } else Modifier
                    )
                    Text(
                        text = if (durationMs > 0L) formatCastTime(durationMs) else "--:--",
                        style = MaterialTheme.typography.labelSmall,
                        color = CastMutedText,
                        modifier = if (durationMs > 0L) {
                            Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { activePopup = CastControlPopup.SEEK_POSITION }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        } else Modifier
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                // 3. Ortalanmış -10s / Oynat-Duraklat / +10s
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { onSeekTo((currentMs - 10_000L).coerceAtLeast(0L)) },
                        modifier = Modifier.size(44.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Replay10,
                            contentDescription = "10 saniye geri",
                            tint = Color.White.copy(alpha = 0.88f),
                            modifier = Modifier.size(26.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(20.dp))

                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(CastAccent)
                            .clickable(onClick = onPlayPause),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (playbackState.isPlaying) "Duraklat" else "Oynat",
                            tint = Color(0xFF10141C),
                            modifier = Modifier.size(28.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(20.dp))

                    IconButton(
                        onClick = {
                            val maxPos = if (durationMs > 0L) durationMs else Long.MAX_VALUE
                            onSeekTo((currentMs + 10_000L).coerceAtMost(maxPos))
                        },
                        modifier = Modifier.size(44.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Forward10,
                            contentDescription = "10 saniye ileri",
                            tint = Color.White.copy(alpha = 0.88f),
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = Color.White.copy(alpha = 0.07f))
                Spacer(modifier = Modifier.height(8.dp))

                // 4. Kompakt alt araç satırı: Ses | Altyazı | Hız | Tekrar | Döndür | Ses Seviyesi | Durdur
                val hasTransform = onZoomIn != null || onZoomOut != null || onRotateLeft != null || onRotateRight != null
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CastCompactAction(
                        icon = Icons.Rounded.GraphicEq,
                        label = "Ses",
                        tint = if (playbackState.audioTracks.size > 1) CastAccent else CastMutedText,
                        onClick = { activePopup = CastControlPopup.AUDIO_TRACKS },
                        modifier = Modifier.weight(1f)
                    )
                    CastCompactAction(
                        icon = Icons.Rounded.Subtitles,
                        label = "Altyazı",
                        tint = if (playbackState.hasSubtitle) CastAccent else CastMutedText,
                        onClick = { activePopup = CastControlPopup.SUBTITLES },
                        modifier = Modifier.weight(1f)
                    )
                    CastCompactAction(
                        icon = Icons.Rounded.Speed,
                        label = formatRateLabel(playbackState.playbackRate),
                        tint = if (kotlin.math.abs(playbackState.playbackRate - 1f) > 0.02f) CastAccent else CastMutedText,
                        onClick = { activePopup = CastControlPopup.SPEED },
                        modifier = Modifier.weight(1f)
                    )
                    CastCompactAction(
                        icon = if (playbackState.isLooping) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        label = "Tekrar",
                        tint = if (playbackState.isLooping) CastAccent else CastMutedText,
                        onClick = onToggleLoop,
                        modifier = Modifier.weight(1f)
                    )
                    if (hasTransform) {
                        CastCompactAction(
                            icon = Icons.Rounded.RotateRight,
                            label = "Döndür",
                            tint = CastMutedText,
                            onClick = { activePopup = CastControlPopup.TRANSFORM },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    CastCompactAction(
                        icon = if (playbackState.isMuted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                        label = if (playbackState.isMuted) "Sessiz" else "%${(playbackState.volume * 100).toInt()}",
                        tint = if (playbackState.isMuted) Color(0xFFE57373) else CastMutedText,
                        onClick = { activePopup = CastControlPopup.VOLUME },
                        modifier = Modifier.weight(1f)
                    )
                    CastCompactAction(
                        icon = Icons.Rounded.Stop,
                        label = "Durdur",
                        tint = Color(0xFFE57373),
                        onClick = onStop,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        when (activePopup) {
            CastControlPopup.SUBTITLES -> {
                SubtitleCastDialog(
                    hasSubtitle = playbackState.hasSubtitle,
                    subtitleLabel = playbackState.subtitleLabel,
                    tracks = playbackState.subtitleTracks,
                    activeTrackId = playbackState.activeSubtitleTrackId,
                    onSelectTrack = { id ->
                        activePopup = CastControlPopup.NONE
                        onSelectSubtitleTrack(id)
                    },
                    onPickSubtitle = {
                        activePopup = CastControlPopup.NONE
                        onPickSubtitle()
                    },
                    onRemoveSubtitle = {
                        activePopup = CastControlPopup.NONE
                        onRemoveSubtitle()
                    },
                    onDismiss = { activePopup = CastControlPopup.NONE }
                )
            }

            CastControlPopup.AUDIO_TRACKS -> {
                AudioTracksCastDialog(
                    tracks = playbackState.audioTracks,
                    activeTrackId = playbackState.activeAudioTrackId,
                    onSelectTrack = { id ->
                        activePopup = CastControlPopup.NONE
                        onSelectAudioTrack(id)
                    },
                    onDismiss = { activePopup = CastControlPopup.NONE }
                )
            }

            CastControlPopup.VOLUME -> {
                TvVolumeCastDialog(
                    volume = playbackState.volume,
                    isMuted = playbackState.isMuted,
                    onVolumeChange = onVolumeChange,
                    onToggleMute = {
                        if (playbackState.isMuted) {
                            onVolumeChange(lastNonZeroVolume.coerceIn(0.1f, 1f))
                        } else {
                            onVolumeChange(0f)
                        }
                    },
                    onDismiss = { activePopup = CastControlPopup.NONE }
                )
            }

            CastControlPopup.PHONE_AUDIO -> {
                PhoneAudioSyncDialog(
                    enabled = playbackState.playAudioOnPhone,
                    delayMs = playbackState.phoneAudioDelayMs,
                    onToggle = onTogglePlayAudioOnPhone,
                    onDelayChange = onPhoneAudioDelayChange,
                    onSync = onSyncPhoneAudio,
                    onDismiss = { activePopup = CastControlPopup.NONE }
                )
            }

            CastControlPopup.SPEED -> {
                PlaybackSpeedCastDialog(
                    currentRate = playbackState.playbackRate,
                    onSelectRate = { rate ->
                        activePopup = CastControlPopup.NONE
                        onPlaybackRateChange(rate)
                    },
                    onDismiss = { activePopup = CastControlPopup.NONE }
                )
            }

            CastControlPopup.SEEK_POSITION -> {
                SeekToPositionCastDialog(
                    currentMs = currentMs,
                    durationMs = durationMs,
                    onSeekTo = { targetMs ->
                        activePopup = CastControlPopup.NONE
                        onSeekTo(targetMs)
                    },
                    onDismiss = { activePopup = CastControlPopup.NONE }
                )
            }

            CastControlPopup.TRANSFORM -> {
                TransformCastDialog(
                    onZoomIn = { onZoomIn?.invoke() },
                    onZoomOut = { onZoomOut?.invoke() },
                    onRotateLeft = { onRotateLeft?.invoke() },
                    onRotateRight = { onRotateRight?.invoke() },
                    onReset = { onResetTransform?.invoke() },
                    onDismiss = { activePopup = CastControlPopup.NONE }
                )
            }

            CastControlPopup.NONE -> Unit
        }
    }
}

@Composable
private fun CastCompactAction(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 1.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SubtitleCastDialog(
    hasSubtitle: Boolean,
    subtitleLabel: String?,
    tracks: List<CastTrackInfo>,
    activeTrackId: Long?,
    onSelectTrack: (Long?) -> Unit,
    onPickSubtitle: () -> Unit,
    onRemoveSubtitle: () -> Unit,
    onDismiss: () -> Unit
) {
    NonDimmingCastDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = CastPanelBg,
            contentColor = Color.White,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, CastBorder, RoundedCornerShape(18.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Subtitles, contentDescription = null, tint = CastAccent)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Altyazılar",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Kapat", tint = CastMutedText)
                    }
                }
                if (hasSubtitle && !subtitleLabel.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Aktif: $subtitleLabel",
                        style = MaterialTheme.typography.labelSmall,
                        color = CastAccent
                    )
                }
                if (tracks.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 200.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        item(key = -1L) {
                            val offSelected = !hasSubtitle && activeTrackId == null
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (offSelected) CastAccent.copy(alpha = 0.14f) else CastCardBg)
                                    .clickable { onSelectTrack(null) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                RadioButton(selected = offSelected, onClick = { onSelectTrack(null) })
                                Spacer(Modifier.width(6.dp))
                                Text("Kapalı", style = MaterialTheme.typography.bodySmall, color = Color.White)
                            }
                        }
                        items(tracks, key = { it.id }) { track ->
                            val selected = track.isSelected || (activeTrackId != null && activeTrackId == track.id)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) CastAccent.copy(alpha = 0.14f) else CastCardBg)
                                    .clickable { onSelectTrack(track.id) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                RadioButton(selected = selected, onClick = { onSelectTrack(track.id) })
                                Spacer(Modifier.width(6.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = track.name.ifBlank { "Altyazı #${track.id}" },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White
                                    )
                                    if (!track.language.isNullOrBlank()) {
                                        Text(
                                            text = track.language.uppercase(Locale.US),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = CastMutedText
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onPickSubtitle,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CastAccent,
                        contentColor = CastPanelBg
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Subtitles, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Dosyadan Seç (.srt/.vtt/.ass)", fontWeight = FontWeight.SemiBold)
                }
                if (hasSubtitle) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onRemoveSubtitle,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFE57373)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.SubtitlesOff, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Altyazıyı Kaldır")
                    }
                }
            }
        }
    }
}

@Composable
private fun AudioTracksCastDialog(
    tracks: List<CastTrackInfo>,
    activeTrackId: Long?,
    onSelectTrack: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    NonDimmingCastDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = CastPanelBg,
            contentColor = Color.White,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, CastBorder, RoundedCornerShape(18.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.AudioFile, contentDescription = null, tint = CastAccent)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Ses Parçaları",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Kapat", tint = CastMutedText)
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (tracks.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(CastCardBg)
                            .padding(12.dp)
                    ) {
                        Text(
                            text = "Seçilebilir ses kanalı bulunamadı.",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = Color.White
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Yayınlanan medya tek ses parçasına sahip veya bağlı TV/cihaz ses parçası listesini dışa aktarmıyor. TV destekliyorsa çoklu ses parçaları burada görünür.",
                            style = MaterialTheme.typography.labelSmall,
                            color = CastMutedText
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(tracks, key = { it.id }) { track ->
                            val selected = track.isSelected || (activeTrackId != null && activeTrackId == track.id)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) CastAccent.copy(alpha = 0.16f) else CastCardBg)
                                    .border(1.dp, if (selected) CastAccent else CastBorder, RoundedCornerShape(10.dp))
                                    .clickable { onSelectTrack(track.id) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                RadioButton(selected = selected, onClick = { onSelectTrack(track.id) })
                                Spacer(Modifier.width(6.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = track.name.ifBlank { "Ses Parçası #${track.id}" },
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        color = Color.White
                                    )
                                    if (!track.language.isNullOrBlank()) {
                                        Text(
                                            text = track.language.uppercase(Locale.US),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = CastMutedText
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneAudioSyncDialog(
    enabled: Boolean,
    delayMs: Long,
    onToggle: (Boolean) -> Unit,
    onDelayChange: (Long) -> Unit,
    onSync: () -> Unit,
    onDismiss: () -> Unit
) {
    val steps = listOf(100L to "0.1s", 500L to "0.5s", 1000L to "1.0s", 5000L to "5.0s")
    var selectedStepMs by remember { mutableStateOf(500L) }

    NonDimmingCastDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = CastPanelBg,
            contentColor = Color.White,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, CastBorder, RoundedCornerShape(18.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Headphones, contentDescription = null, tint = CastAccent)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Telefonda Ses Çal",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = enabled,
                        onCheckedChange = onToggle,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = CastPanelBg,
                            checkedTrackColor = CastAccent
                        )
                    )
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Görüntü TV'de oynarken sesi kulaklık veya telefon hoparlöründen dinleyin.",
                    style = MaterialTheme.typography.labelSmall,
                    color = CastMutedText
                )

                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Adım Boyutu",
                    style = MaterialTheme.typography.labelSmall,
                    color = CastMutedText
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    steps.forEach { (ms, label) ->
                        val isSel = selectedStepMs == ms
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSel) CastAccent.copy(alpha = 0.20f) else CastCardBg)
                                .border(1.dp, if (isSel) CastAccent else CastBorder, RoundedCornerShape(8.dp))
                                .clickable { selectedStepMs = ms }
                                .padding(vertical = 6.dp)
                        ) {
                            Text(
                                text = label,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isSel) CastAccent else Color.White
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(CastCardBg)
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    IconButton(onClick = { onDelayChange(delayMs - selectedStepMs) }) {
                        Icon(Icons.Rounded.Remove, contentDescription = "Gecikmeyi Azalt", tint = Color.White)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "Ses Gecikmesi",
                            style = MaterialTheme.typography.labelSmall,
                            color = CastMutedText
                        )
                        val sign = if (delayMs > 0L) "+" else ""
                        Text(
                            text = String.format(Locale.US, "%s%.2fs (%d ms)", sign, delayMs / 1000f, delayMs),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = CastAccent
                        )
                    }
                    IconButton(onClick = { onDelayChange(delayMs + selectedStepMs) }) {
                        Icon(Icons.Rounded.Add, contentDescription = "Gecikmeyi Artır", tint = Color.White)
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onDelayChange(0L) },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 8.dp)
                    ) {
                        Text("Sıfırla", color = CastMutedText)
                    }
                    Button(
                        onClick = onSync,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CastAccent,
                            contentColor = CastPanelBg
                        ),
                        modifier = Modifier.weight(1.4f),
                        contentPadding = PaddingValues(vertical = 8.dp)
                    ) {
                        Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Senkronize Et", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun TvVolumeCastDialog(
    volume: Float,
    isMuted: Boolean,
    onVolumeChange: (Float) -> Unit,
    onToggleMute: () -> Unit,
    onDismiss: () -> Unit
) {
    NonDimmingCastDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = CastPanelBg,
            contentColor = Color.White,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, CastBorder, RoundedCornerShape(18.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (isMuted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                        contentDescription = null,
                        tint = CastAccent
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "TV Ses Seviyesi (%${(volume * 100).toInt()})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Kapat", tint = CastMutedText)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    IconButton(onClick = { onVolumeChange((volume - 0.05f).coerceIn(0f, 1f)) }) {
                        Icon(Icons.Rounded.Remove, contentDescription = "Sesi Azalt", tint = Color.White)
                    }
                    Slider(
                        value = volume,
                        onValueChange = onVolumeChange,
                        colors = SliderDefaults.colors(
                            thumbColor = CastAccent,
                            activeTrackColor = CastAccent,
                            inactiveTrackColor = CastBorder
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { onVolumeChange((volume + 0.05f).coerceIn(0f, 1f)) }) {
                        Icon(Icons.Rounded.Add, contentDescription = "Sesi Artır", tint = Color.White)
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = onToggleMute,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = if (isMuted) Icons.Rounded.VolumeUp else Icons.Rounded.VolumeMute,
                        contentDescription = null,
                        tint = if (isMuted) CastAccent else Color(0xFFFF6B6B),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (isMuted) "Sesi Aç" else "Sessize Al",
                        color = if (isMuted) CastAccent else Color(0xFFFF6B6B)
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaybackSpeedCastDialog(
    currentRate: Float,
    onSelectRate: (Float) -> Unit,
    onDismiss: () -> Unit
) {
    val rates = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
    NonDimmingCastDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = CastPanelBg,
            contentColor = Color.White,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, CastBorder, RoundedCornerShape(18.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Speed, contentDescription = null, tint = CastAccent)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Oynatma Hızı",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Kapat", tint = CastMutedText)
                    }
                }
                Spacer(Modifier.height(10.dp))
                rates.forEach { rate ->
                    val selected = kotlin.math.abs(currentRate - rate) < 0.02f
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) CastAccent.copy(alpha = 0.16f) else CastCardBg)
                            .border(1.dp, if (selected) CastAccent else CastBorder, RoundedCornerShape(10.dp))
                            .clickable { onSelectRate(rate) }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = formatRateLabel(rate),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) CastAccent else Color.White,
                            modifier = Modifier.weight(1f)
                        )
                        if (selected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = CastAccent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SeekToPositionCastDialog(
    currentMs: Long,
    durationMs: Long,
    onSeekTo: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val maxSec = (durationMs / 1000L).coerceAtLeast(0L)
    val initSec = (currentMs / 1000L).coerceIn(0L, maxSec.coerceAtLeast(0L))
    var hours by remember { mutableIntStateOf((initSec / 3600L).toInt()) }
    var minutes by remember { mutableIntStateOf(((initSec % 3600L) / 60L).toInt()) }
    var seconds by remember { mutableIntStateOf((initSec % 60L).toInt()) }
    val maxHours = (maxSec / 3600L).toInt().coerceAtLeast(0)

    fun applyTotalSec(sec: Long) {
        val clamped = if (maxSec > 0L) sec.coerceIn(0L, maxSec) else sec.coerceAtLeast(0L)
        hours = (clamped / 3600L).toInt()
        minutes = ((clamped % 3600L) / 60L).toInt()
        seconds = (clamped % 60L).toInt()
    }

    val totalMs = ((hours * 3600L) + (minutes * 60L) + seconds) * 1000L

    NonDimmingCastDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = CastPanelBg,
            contentColor = Color.White,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, CastBorder, RoundedCornerShape(18.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Video konumu",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (durationMs > 0L) "/ ${formatCastTime(durationMs)}" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = CastMutedText
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TimeUnitStepper(
                        label = "Saat",
                        value = hours,
                        onDecrement = { hours = (hours - 1).coerceAtLeast(0) },
                        onIncrement = {
                            val cap = if (durationMs > 0L) maxHours else 23
                            hours = (hours + 1).coerceAtMost(cap)
                        }
                    )
                    Text(":", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = CastMutedText)
                    TimeUnitStepper(
                        label = "Dakika",
                        value = minutes,
                        onDecrement = { minutes = if (minutes <= 0) 59 else minutes - 1 },
                        onIncrement = { minutes = if (minutes >= 59) 0 else minutes + 1 }
                    )
                    Text(":", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = CastMutedText)
                    TimeUnitStepper(
                        label = "Saniye",
                        value = seconds,
                        onDecrement = { seconds = if (seconds <= 0) 59 else seconds - 1 },
                        onIncrement = { seconds = if (seconds >= 59) 0 else seconds + 1 }
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(-60L to "-1 dk", 60L to "+1 dk", 300L to "+5 dk").forEach { (delta, label) ->
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(CastCardBg)
                                .border(1.dp, CastBorder, RoundedCornerShape(8.dp))
                                .clickable { applyTotalSec((totalMs / 1000L) + delta) }
                                .padding(vertical = 7.dp)
                        ) {
                            Text(label, fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.Medium)
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("İptal", color = CastMutedText)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val target = if (durationMs > 0L) totalMs.coerceIn(0L, durationMs) else totalMs
                            onSeekTo(target)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CastAccent,
                            contentColor = CastPanelBg
                        )
                    ) {
                        Text("Konuma git", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun TimeUnitStepper(
    label: String,
    value: Int,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = CastMutedText)
        Spacer(Modifier.height(4.dp))
        IconButton(onClick = onIncrement, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Rounded.Add, contentDescription = "$label artır", tint = Color.White, modifier = Modifier.size(18.dp))
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .width(58.dp)
                .height(44.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(CastCardBg)
                .border(1.dp, CastBorder, RoundedCornerShape(10.dp))
        ) {
            Text(
                text = String.format(Locale.US, "%02d", value),
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
        }
        IconButton(onClick = onDecrement, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Rounded.Remove, contentDescription = "$label azalt", tint = Color.White, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun TransformCastDialog(
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onRotateLeft: () -> Unit,
    onRotateRight: () -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    NonDimmingCastDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = CastPanelBg,
            contentColor = Color.White,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, CastBorder, RoundedCornerShape(18.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.RotateRight, contentDescription = null, tint = CastAccent)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Döndür ve yakınlaştır",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Kapat", tint = CastMutedText)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    CastCompactAction(
                        icon = Icons.Rounded.ZoomIn,
                        label = "Yakınlaştır",
                        tint = Color.White,
                        onClick = onZoomIn,
                        modifier = Modifier.weight(1f)
                    )
                    CastCompactAction(
                        icon = Icons.Rounded.ZoomOut,
                        label = "Uzaklaştır",
                        tint = Color.White,
                        onClick = onZoomOut,
                        modifier = Modifier.weight(1f)
                    )
                    CastCompactAction(
                        icon = Icons.Rounded.RotateLeft,
                        label = "Sola dön",
                        tint = Color.White,
                        onClick = onRotateLeft,
                        modifier = Modifier.weight(1f)
                    )
                    CastCompactAction(
                        icon = Icons.Rounded.RotateRight,
                        label = "Sağa dön",
                        tint = Color.White,
                        onClick = onRotateRight,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Yerel oynatıcı görüntüsüne uygulanır; standart DLNA/Chromecast alıcıları uzak ekran döndürmeyi desteklemez.",
                    style = MaterialTheme.typography.labelSmall,
                    color = CastMutedText
                )
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onReset) { Text("Sıfırla", color = CastAccent) }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = onDismiss) { Text("Kapat", color = CastMutedText) }
                }
            }
        }
    }
}

private fun formatRateLabel(rate: Float): String {
    return if (rate == 1.0f) "1x" else "${rate.toString().trimEnd('0').trimEnd('.')}x"
}

private fun formatTransferRate(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "0.0 MB/sn"
    val mbPerSec = bytesPerSec / (1024.0 * 1024.0)
    return if (mbPerSec >= 1.0) {
        String.format(Locale.US, "%.1f MB/sn", mbPerSec)
    } else {
        val kbPerSec = bytesPerSec / 1024.0
        String.format(Locale.US, "%.0f KB/sn", kbPerSec.coerceAtLeast(1.0))
    }
}

private fun formatCastTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}

/**
 * Uygulama içindeki diğer ekranlarda (Ana Ekran, Oynatıcı seçici vb.) aktif bir Cast oturumu
 * sürerken altta gösterilen kompakt kontrol çubuğu. Tıklandığında tam Cast kontrol ekranını açar.
 */
@Composable
fun MiniCastControlBar(
    playbackState: CastPlaybackState,
    onOpenControls: () -> Unit,
    onPlayPause: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val devName = playbackState.activeDevice?.name ?: "TV Cihazı"
    val isConnecting = playbackState.connectionState == CastConnectionState.CONNECTING
    Surface(
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        color = CastPanelBg,
        contentColor = Color.White,
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, CastAccent.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .clickable(onClick = onOpenControls)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(CastAccent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.CastConnected,
                    contentDescription = null,
                    tint = CastAccent,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = playbackState.mediaTitle.ifBlank { devName },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (isConnecting) "$devName · Bağlanılıyor..." else "$devName · Kontroller için dokun",
                    style = MaterialTheme.typography.labelSmall,
                    color = CastAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = onPlayPause,
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (playbackState.isPlaying) "Duraklat" else "Oynat",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
            IconButton(
                onClick = onStop,
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Stop,
                    contentDescription = "Yayını Durdur",
                    tint = Color(0xFFF87171),
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}
