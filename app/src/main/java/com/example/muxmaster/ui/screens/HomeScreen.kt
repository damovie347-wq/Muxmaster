package com.example.muxmaster.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.muxmaster.R
import com.example.muxmaster.data.MediaThumbs
import com.example.muxmaster.data.RecentFiles
import com.example.muxmaster.data.RecentMedia
import com.example.muxmaster.ui.theme.LocalThemeVariant
import com.example.muxmaster.ui.components.TvRemoteButton
import com.example.muxmaster.ui.theme.ThemeVariant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Immutable
private data class HomePalette(
    val bgTop: Color,
    val bgMid: Color,
    val bgMid2: Color,
    val bgBottom: Color,
    val accentText: Color,
    val link: Color,
    val cardBg: Color,
    val cardStroke: Color,
    val title: Color,
    val glow: Color,
    val bandAlpha: Float,
    val thumbBrush: Brush
)

private val LIGHT_PALETTE = HomePalette(
    bgTop = Color(0xFFF7F7FA),
    bgMid = Color(0xFFEFEDFA),
    bgMid2 = Color(0xFFF6F6FA),
    bgBottom = Color(0xFFECECF2),
    accentText = Color(0xFF6B6B78),
    link = Color(0xFF6E56CF),
    cardBg = Color(0xFFFFFFFF),
    cardStroke = Color(0xFFE3E3E8),
    title = Color(0xFF1D1D1F),
    glow = Color(0x269B7BF5),
    bandAlpha = 0.18f,
    thumbBrush = Brush.linearGradient(listOf(Color(0xFFEDEBFB), Color(0xFFDCD6F7)))
)

private val AMOLED_PALETTE = HomePalette(
    bgTop = Color(0xFF000000),
    bgMid = Color(0xFF000000),
    bgMid2 = Color(0xFF000000),
    bgBottom = Color(0xFF000000),
    accentText = Color(0xFF8A8A96),
    link = Color(0xFF9C8CE8),
    cardBg = Color(0xFF050506),
    cardStroke = Color(0xFF1B1B20),
    title = Color(0xFFF0F0F5),
    glow = Color(0x00000000),
    bandAlpha = 0f,
    thumbBrush = Brush.linearGradient(listOf(Color(0xFF141418), Color(0xFF0A0A0C)))
)

private val DARK_PALETTE = HomePalette(
    bgTop = Color(0xFF101014),
    bgMid = Color(0xFF15151C),
    bgMid2 = Color(0xFF0D0D11),
    bgBottom = Color(0xFF08080A),
    accentText = Color(0xFF9C9CAC),
    link = Color(0xFF9C8CE8),
    cardBg = Color(0xFF17171D),
    cardStroke = Color(0xFF26262E),
    title = Color(0xFFF0F0F5),
    glow = Color(0x338B5CF6),
    bandAlpha = 0.30f,
    thumbBrush = Brush.linearGradient(listOf(Color(0xFF23232B), Color(0xFF16161B)))
)

private fun paletteFor(variant: ThemeVariant): HomePalette = when (variant) {
    ThemeVariant.LIGHT -> LIGHT_PALETTE
    ThemeVariant.AMOLED -> AMOLED_PALETTE
    ThemeVariant.DARK -> DARK_PALETTE
}

private val MUX_GRADIENT = Brush.linearGradient(listOf(Color(0xFF8B3DFF), Color(0xFF4C1D95)))
private val MUX_GLOW = Color(0xFFB388FF)
private val TRIM_GRADIENT = Brush.linearGradient(listOf(Color(0xFF0E8A86), Color(0xFF0B3B48)))
private val TRIM_GLOW = Color(0xFF4DE3DC)
private val MERGE_GRADIENT = Brush.linearGradient(listOf(Color(0xFF1F5BE0), Color(0xFF0B2A6B)))
private val MERGE_GLOW = Color(0xFF7FB0FF)
private val PLAYER_GRADIENT = Brush.linearGradient(listOf(Color(0xFFF97316), Color(0xFF7C2D12)))
private val PLAYER_GLOW = Color(0xFFFFC46B)
private val CONVERTER_GRADIENT = Brush.horizontalGradient(listOf(Color(0xFF6D28D9), Color(0xFF9B5CF6)))

private val SHAPE_24 = RoundedCornerShape(24.dp)
private val SHAPE_22 = RoundedCornerShape(22.dp)
private val SHAPE_16 = RoundedCornerShape(16.dp)
private val SHAPE_14 = RoundedCornerShape(14.dp)
private val SHAPE_12 = RoundedCornerShape(12.dp)
private val SHAPE_10 = RoundedCornerShape(10.dp)
private val SHAPE_8 = RoundedCornerShape(8.dp)
private val SHAPE_50 = RoundedCornerShape(50)

private val WHITE_12 = Color.White.copy(alpha = 0.12f)
private val WHITE_14 = Color.White.copy(alpha = 0.14f)
private val WHITE_16 = Color.White.copy(alpha = 0.16f)
private val WHITE_18 = Color.White.copy(alpha = 0.18f)
private val WHITE_85 = Color.White.copy(alpha = 0.85f)
private val WHITE_88 = Color.White.copy(alpha = 0.88f)
private val DANGER_RED = Color(0xFFE24B4A)

/**
 * UYGULAMANIN ANA EKRANI.
 */
@Composable
fun HomeScreen(
    onOpenMux: () -> Unit,
    onOpenTrim: () -> Unit,
    onOpenMerge: () -> Unit,
    onOpenPlayer: () -> Unit,
    onOpenConverter: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenFile: (RecentMedia) -> Unit,
    onShowAllFiles: () -> Unit
) {
    val context = LocalContext.current
    val pal = paletteFor(LocalThemeVariant.current)
    var recents by remember { mutableStateOf<List<RecentMedia>>(emptyList()) }
    var thumbs by remember { mutableStateOf<Map<String, Bitmap>>(emptyMap()) }
    var durations by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var showAllHistory by remember { mutableStateOf(false) }
    var showDownloadsDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        TrackDownloadManager.ensureLoaded(context)
        val loaded = withContext(Dispatchers.IO) { RecentFiles.load(context) }
        recents = loaded
        val topItems = loaded.take(8)
        val cachedThumbs = buildMap {
            topItems.forEach { item ->
                if (!item.isAudio) {
                    MediaThumbs.cachedThumbnail(item.uriString)?.let { put(item.uriString, it) }
                }
            }
        }
        if (cachedThumbs.isNotEmpty()) thumbs = cachedThumbs
        val initialDurations = buildMap {
            topItems.forEach { item ->
                if (item.durationMs > 0L) put(item.uriString, item.durationMs)
            }
        }
        if (initialDurations.isNotEmpty()) durations = initialDurations

        topItems.chunked(4).forEach { batch ->
            val results = coroutineScope {
                batch.map { item ->
                    async(Dispatchers.IO) {
                        val uri = runCatching { Uri.parse(item.uriString) }.getOrNull() ?: return@async null
                        val meta = MediaThumbs.loadMeta(
                            context = context,
                            uri = uri,
                            knownDurationMs = item.durationMs,
                            needThumb = !item.isAudio
                        )
                        if (item.durationMs <= 0L && meta.durationMs > 0L) {
                            RecentFiles.updateDuration(context, item.uriString, meta.durationMs)
                        }
                        Triple(item.uriString, meta.durationMs, meta.thumbnail)
                    }
                }.awaitAll()
            }
            val newDurs = durations.toMutableMap()
            val newThumbs = thumbs.toMutableMap()
            var dChanged = false
            var tChanged = false
            results.forEach { res ->
                if (res != null) {
                    val (key, dur, bmp) = res
                    if (dur > 0L && newDurs[key] != dur) {
                        newDurs[key] = dur
                        dChanged = true
                    }
                    if (bmp != null && newThumbs[key] !== bmp) {
                        newThumbs[key] = bmp
                        tChanged = true
                    }
                }
            }
            if (dChanged) durations = newDurs
            if (tChanged) thumbs = newThumbs
        }
    }

    val onRemoveItem = remember(context) {
        { item: RecentMedia ->
            recents = recents.filter { it.uriString != item.uriString }
            RecentFiles.remove(context, item.uriString)
        }
    }

    val onClearAll = remember(context) {
        {
            recents = emptyList()
            thumbs = emptyMap()
            durations = emptyMap()
            RecentFiles.clear(context)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val wide = maxWidth > maxHeight || maxWidth >= 600.dp
        val contentMaxWidth = if (wide) 780.dp else 640.dp
        val cardHeight = if (wide) 126.dp else 160.dp
        val iconSize = if (wide) 34.dp else 44.dp
        val cardTitleSp = if (wide) 17 else 20
        val cardSubSp = if (wide) 11 else 12
        val converterHeight = if (wide) 74.dp else 90.dp
        val insets = WindowInsets.safeDrawing.asPaddingValues()
        val topPad = insets.calculateTopPadding()
        val bottomPad = insets.calculateBottomPadding()
        val listPadding = remember(topPad, bottomPad) {
            PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 10.dp + topPad,
                bottom = 28.dp + bottomPad
            )
        }

        HomeBackdrop(pal = pal, modifier = Modifier.fillMaxSize())

        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = contentMaxWidth)
                    .fillMaxWidth(),
                contentPadding = listPadding
            ) {
                item(key = "home_header", contentType = "header") {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "MuxMaster",
                                color = pal.title,
                                fontSize = 23.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                stringResource(R.string.home_tagline),
                                color = pal.accentText,
                                fontSize = 12.sp
                            )
                        }
                        val dlActiveCount = TrackDownloadManager.downloads.count { !it.isFinished && !it.isPaused }
                        val dlPausedCount = TrackDownloadManager.downloads.count { !it.isFinished && it.isPaused }
                        Box {
                            IconButton(onClick = { showDownloadsDialog = true }) {
                                Icon(
                                    Icons.Filled.Download,
                                    contentDescription = "İndirmeler",
                                    tint = if (dlActiveCount > 0) Color(0xFF2DD4BF) else pal.accentText
                                )
                            }
                            if (dlActiveCount > 0 || dlPausedCount > 0) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 6.dp, end = 6.dp)
                                        .size(16.dp)
                                        .clip(CircleShape)
                                        .background(if (dlActiveCount > 0) Color(0xFF2DD4BF) else Color(0xFFFACC15))
                                ) {
                                    Text(
                                        text = "${dlActiveCount + dlPausedCount}",
                                        color = Color(0xFF0C0F16),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                        TvRemoteButton(tint = pal.accentText)
                        IconButton(onClick = onOpenSettings) {
                            Icon(
                                Icons.Filled.Settings,
                                stringResource(R.string.home_settings_desc),
                                tint = pal.accentText
                            )
                        }
                    }
                    Spacer(Modifier.height(if (wide) 10.dp else 16.dp))
                }

                item(key = "home_feature_grid", contentType = "feature_grid") {
                    if (wide) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            FeatureCard(
                                title = stringResource(R.string.home_mux_title),
                                subtitle = stringResource(R.string.home_mux_sub),
                                icon = Icons.Filled.Extension,
                                gradient = MUX_GRADIENT,
                                glow = MUX_GLOW,
                                onClick = onOpenMux,
                                iconSize = iconSize,
                                titleSp = cardTitleSp,
                                subtitleSp = cardSubSp,
                                modifier = Modifier.weight(1f).height(cardHeight)
                            )
                            FeatureCard(
                                title = stringResource(R.string.home_trim_title),
                                subtitle = stringResource(R.string.home_trim_sub),
                                icon = Icons.Filled.ContentCut,
                                gradient = TRIM_GRADIENT,
                                glow = TRIM_GLOW,
                                onClick = onOpenTrim,
                                iconSize = iconSize,
                                titleSp = cardTitleSp,
                                subtitleSp = cardSubSp,
                                modifier = Modifier.weight(1f).height(cardHeight)
                            )
                            FeatureCard(
                                title = stringResource(R.string.home_merge_title),
                                subtitle = stringResource(R.string.home_merge_sub),
                                icon = Icons.Filled.Link,
                                gradient = MERGE_GRADIENT,
                                glow = MERGE_GLOW,
                                onClick = onOpenMerge,
                                iconSize = iconSize,
                                titleSp = cardTitleSp,
                                subtitleSp = cardSubSp,
                                modifier = Modifier.weight(1f).height(cardHeight)
                            )
                            FeatureCard(
                                title = stringResource(R.string.home_player_title),
                                subtitle = stringResource(R.string.home_player_sub),
                                icon = Icons.Filled.PlayCircle,
                                gradient = PLAYER_GRADIENT,
                                glow = PLAYER_GLOW,
                                onClick = onOpenPlayer,
                                iconSize = iconSize,
                                titleSp = cardTitleSp,
                                subtitleSp = cardSubSp,
                                modifier = Modifier.weight(1f).height(cardHeight)
                            )
                        }
                    } else {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            FeatureCard(
                                title = stringResource(R.string.home_mux_title),
                                subtitle = stringResource(R.string.home_mux_sub),
                                icon = Icons.Filled.Extension,
                                gradient = MUX_GRADIENT,
                                glow = MUX_GLOW,
                                onClick = onOpenMux,
                                iconSize = iconSize,
                                titleSp = cardTitleSp,
                                subtitleSp = cardSubSp,
                                modifier = Modifier.weight(1f).height(cardHeight)
                            )
                            FeatureCard(
                                title = stringResource(R.string.home_trim_title),
                                subtitle = stringResource(R.string.home_trim_sub),
                                icon = Icons.Filled.ContentCut,
                                gradient = TRIM_GRADIENT,
                                glow = TRIM_GLOW,
                                onClick = onOpenTrim,
                                iconSize = iconSize,
                                titleSp = cardTitleSp,
                                subtitleSp = cardSubSp,
                                modifier = Modifier.weight(1f).height(cardHeight)
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            FeatureCard(
                                title = stringResource(R.string.home_merge_title),
                                subtitle = stringResource(R.string.home_merge_sub),
                                icon = Icons.Filled.Link,
                                gradient = MERGE_GRADIENT,
                                glow = MERGE_GLOW,
                                onClick = onOpenMerge,
                                iconSize = iconSize,
                                titleSp = cardTitleSp,
                                subtitleSp = cardSubSp,
                                modifier = Modifier.weight(1f).height(cardHeight)
                            )
                            FeatureCard(
                                title = stringResource(R.string.home_player_title),
                                subtitle = stringResource(R.string.home_player_sub),
                                icon = Icons.Filled.PlayCircle,
                                gradient = PLAYER_GRADIENT,
                                glow = PLAYER_GLOW,
                                onClick = onOpenPlayer,
                                iconSize = iconSize,
                                titleSp = cardTitleSp,
                                subtitleSp = cardSubSp,
                                modifier = Modifier.weight(1f).height(cardHeight)
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                }

                item(key = "home_converter_banner", contentType = "converter_banner") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(converterHeight)
                            .clip(SHAPE_22)
                            .background(CONVERTER_GRADIENT)
                            .border(1.dp, WHITE_14, SHAPE_22)
                            .clickable(onClick = onOpenConverter)
                            .padding(horizontal = 16.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(if (wide) 44.dp else 52.dp)
                                .clip(SHAPE_16)
                                .background(WHITE_16),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Filled.GraphicEq,
                                null,
                                tint = Color.White,
                                modifier = Modifier.size(if (wide) 26.dp else 30.dp)
                            )
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.home_converter_title),
                                color = Color.White,
                                fontSize = if (wide) 17.sp else 19.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                stringResource(R.string.home_converter_sub),
                                color = WHITE_88,
                                fontSize = 12.sp
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(SHAPE_50)
                                .background(WHITE_18),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Filled.ChevronRight,
                                null,
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(if (wide) 14.dp else 22.dp))
                }

                item(key = "home_recent_header", contentType = "recent_header") {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            stringResource(R.string.home_recent_title),
                            color = pal.title,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(SHAPE_8)
                                .clickable { showAllHistory = true }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        ) {
                            Text(
                                stringResource(R.string.home_recent_show_all),
                                color = pal.link,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                Icons.Filled.ArrowForward,
                                null,
                                tint = pal.link,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }

                if (recents.isEmpty()) {
                    item(key = "home_recent_empty", contentType = "recent_empty") {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(SHAPE_16)
                                .background(pal.cardBg)
                                .border(1.dp, pal.cardStroke, SHAPE_16)
                                .padding(vertical = 22.dp, horizontal = 16.dp)
                        ) {
                            Icon(
                                Icons.Filled.Movie,
                                null,
                                tint = pal.accentText,
                                modifier = Modifier.size(30.dp)
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                stringResource(R.string.home_recent_empty_title),
                                color = pal.title.copy(alpha = 0.9f),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                stringResource(R.string.home_recent_empty_sub),
                                color = pal.accentText,
                                fontSize = 11.sp
                            )
                        }
                    }
                } else {
                    items(
                        items = recents,
                        key = { it.uriString },
                        contentType = { "recent_row" }
                    ) { item ->
                        RecentRow(
                            pal = pal,
                            item = item,
                            thumbnail = thumbs[item.uriString],
                            durationMs = durations[item.uriString] ?: item.durationMs,
                            onOpen = onOpenFile,
                            onRemove = onRemoveItem
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    item(key = "clear_all_recents", contentType = "clear_all") {
                        Spacer(Modifier.height(4.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(SHAPE_12)
                                .background(pal.cardBg)
                                .border(1.dp, pal.cardStroke, SHAPE_12)
                                .clickable(onClick = onClearAll)
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Filled.Delete,
                                    contentDescription = null,
                                    tint = DANGER_RED,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.home_recent_clear_all),
                                    color = DANGER_RED,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDownloadsDialog) {
        DownloadsDialog(onDismiss = { showDownloadsDialog = false })
    }

    if (showAllHistory) {
        var historyQuery by remember { mutableStateOf("") }
        val filtered = remember(recents, historyQuery) {
            val q = historyQuery.trim().lowercase()
            if (q.isEmpty()) recents else recents.filter { it.name.lowercase().contains(q) }
        }
        Dialog(
            onDismissRequest = { showAllHistory = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = pal.bgTop
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .systemBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        IconButton(onClick = { showAllHistory = false }) {
                            Icon(Icons.Filled.Close, contentDescription = "Kapat", tint = pal.title)
                        }
                        Text(
                            text = "Tüm Geçmiş (${recents.size})",
                            color = pal.title,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        if (recents.isNotEmpty()) {
                            TextButton(onClick = onClearAll) {
                                Text("Temizle", color = DANGER_RED, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = historyQuery,
                        onValueChange = { historyQuery = it },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = pal.accentText) },
                        placeholder = { Text("Geçmişte ara…", color = pal.accentText) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(12.dp))
                    if (filtered.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("Kayıt bulunamadı", color = pal.accentText, fontSize = 14.sp)
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(items = filtered, key = { it.uriString }) { item ->
                                RecentRow(
                                    pal = pal,
                                    item = item,
                                    thumbnail = thumbs[item.uriString],
                                    durationMs = durations[item.uriString] ?: item.durationMs,
                                    onOpen = {
                                        showAllHistory = false
                                        onOpenFile(it)
                                    },
                                    onRemove = onRemoveItem
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeBackdrop(pal: HomePalette, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val bgBrush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0f to pal.bgTop,
                    0.28f to pal.bgMid,
                    0.62f to pal.bgMid2,
                    1f to pal.bgBottom
                ),
                startY = 0f,
                endY = h
            )
            val glowCenter = Offset(w * 0.9f, -h * 0.02f)
            val glowRadius = w * 1.05f
            val glowBrush = if (pal.glow.alpha > 0f) {
                Brush.radialGradient(
                    colors = listOf(pal.glow, pal.glow.copy(alpha = 0f)),
                    center = glowCenter,
                    radius = glowRadius
                )
            } else null

            data class CachedBand(val path: Path, val brush: Brush, val stroke: Stroke)
            fun makeBand(centerY: Float, amplitude: Float, thickness: Float, alpha: Float, color: Color): CachedBand {
                val path = Path().apply {
                    moveTo(-w * 0.1f, centerY)
                    cubicTo(
                        w * 0.18f, centerY - amplitude,
                        w * 0.42f, centerY + amplitude * 0.55f,
                        w * 0.62f, centerY - amplitude * 0.45f
                    )
                    cubicTo(
                        w * 0.78f, centerY - amplitude * 1.15f,
                        w * 0.9f, centerY + amplitude * 0.35f,
                        w * 1.1f, centerY - amplitude * 0.35f
                    )
                }
                val brush = Brush.horizontalGradient(
                    listOf(
                        Color.Transparent,
                        color.copy(alpha = alpha),
                        color.copy(alpha = alpha * 0.85f),
                        Color.Transparent
                    )
                )
                return CachedBand(path, brush, Stroke(width = thickness, cap = StrokeCap.Round))
            }

            // Reduced from 4 overlapping strokes (incl. 96dp overdraw) to 2 clean GPU-light bands
            val bands = if (pal.bandAlpha > 0f) {
                val f = pal.bandAlpha / 0.30f
                listOf(
                    makeBand(h * 0.105f, h * 0.035f, 24.dp.toPx(), 0.22f * f, Color(0xFFC084FC)),
                    makeBand(h * 0.150f, h * 0.028f, 9.dp.toPx(), 0.16f * f, Color(0xFF818CF8))
                )
            } else emptyList()

            onDrawBehind {
                drawRect(brush = bgBrush)
                if (glowBrush != null) {
                    drawCircle(brush = glowBrush, radius = glowRadius, center = glowCenter)
                }
                for (b in bands) {
                    drawPath(path = b.path, brush = b.brush, style = b.stroke)
                }
            }
        }
    )
}

@Composable
private fun FeatureCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    gradient: Brush,
    glow: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconSize: Dp = 44.dp,
    titleSp: Int = 20,
    subtitleSp: Int = 12
) {
    Box(
        modifier = modifier
            .clip(SHAPE_24)
            .background(gradient)
            .border(1.dp, WHITE_12, SHAPE_24)
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawWithCache {
                    val center = Offset(size.width / 2f, size.height * 0.34f)
                    val radius = size.minDimension * 0.72f
                    val glowBrush = Brush.radialGradient(
                        colors = listOf(glow.copy(alpha = 0.40f), Color.Transparent),
                        center = center,
                        radius = radius
                    )
                    onDrawBehind {
                        drawCircle(brush = glowBrush, radius = radius, center = center)
                    }
                }
        )
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 10.dp)
        ) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(iconSize))
            Spacer(Modifier.height(if (iconSize.value >= 40f) 10.dp else 6.dp))
            Text(
                title,
                color = Color.White,
                fontSize = titleSp.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                subtitle,
                color = WHITE_85,
                fontSize = subtitleSp.sp,
                lineHeight = (subtitleSp + 3).sp,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun RecentRow(
    pal: HomePalette,
    item: RecentMedia,
    thumbnail: Bitmap?,
    durationMs: Long,
    onOpen: (RecentMedia) -> Unit,
    onRemove: (RecentMedia) -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    val subtitle = remember(item.lastUsedMs, durationMs) {
        buildRecentSubtitle(item.lastUsedMs, durationMs)
    }
    val imageBitmap = remember(thumbnail) { thumbnail?.asImageBitmap() }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(SHAPE_14)
            .background(pal.cardBg)
            .border(1.dp, pal.cardStroke, SHAPE_14)
            .clickable { onOpen(item) }
            .padding(horizontal = 8.dp, vertical = 8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(width = 64.dp, height = 48.dp)
                .clip(SHAPE_10)
                .background(pal.thumbBrush),
            contentAlignment = Alignment.Center
        ) {
            if (imageBitmap != null) {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    if (item.isAudio) Icons.Filled.MusicNote else Icons.Filled.Movie,
                    null,
                    tint = pal.link,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                item.name,
                color = pal.title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Text(
                subtitle,
                color = pal.accentText,
                fontSize = 11.sp,
                maxLines = 1
            )
        }
        Box {
            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(34.dp)) {
                Icon(
                    Icons.Filled.MoreVert,
                    stringResource(R.string.home_more_desc),
                    tint = pal.accentText,
                    modifier = Modifier.size(20.dp)
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.home_action_play)) },
                    onClick = {
                        menuOpen = false
                        onOpen(item)
                    }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.home_action_remove)) },
                    onClick = {
                        menuOpen = false
                        onRemove(item)
                    }
                )
            }
        }
    }
}

private val recentDateFormat = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("dd.MM", Locale.getDefault())
}

private fun buildRecentSubtitle(lastUsedMs: Long, durationMs: Long): String {
    val date = if (lastUsedMs > 0L) {
        recentDateFormat.get()?.format(Date(lastUsedMs)).orEmpty()
    } else {
        ""
    }
    val duration = formatRecentDuration(durationMs)
    return when {
        date.isNotEmpty() && duration.isNotEmpty() -> "$date  ·  $duration"
        date.isNotEmpty() -> date
        else -> duration
    }
}

private fun formatRecentDuration(ms: Long): String {
    if (ms <= 0L) return ""
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return buildString(8) {
        if (hours > 0) {
            if (hours < 10) append('0')
            append(hours).append(':')
        }
        if (minutes < 10) append('0')
        append(minutes).append(':')
        if (seconds < 10) append('0')
        append(seconds)
    }
}
