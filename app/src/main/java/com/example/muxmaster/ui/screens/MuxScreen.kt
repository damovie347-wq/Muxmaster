package com.example.muxmaster.ui.screens

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.CallMerge
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.muxmaster.R
import com.example.muxmaster.model.AudioTrackItem
import com.example.muxmaster.model.TrackSource
import com.example.muxmaster.ui.components.AudioTrackCard
import com.example.muxmaster.ui.components.BottomMuxBar
import com.example.muxmaster.ui.components.SubtitleTrackCard
import com.example.muxmaster.ui.components.VideoCard
import com.example.muxmaster.ui.theme.*
import com.example.muxmaster.viewmodel.AudioConversionEngine
import com.example.muxmaster.viewmodel.ChannelMode
import com.example.muxmaster.viewmodel.FileSizeUnit
import com.example.muxmaster.viewmodel.MuxViewModel
import com.example.muxmaster.viewmodel.OutputFormat
import com.example.muxmaster.viewmodel.TargetMode
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val INPLACE_OPUS_PRESETS = listOf(16, 24, 32, 64, 96, 128, 192)
private val INPLACE_XHE_PRESETS = listOf(12, 16, 24, 32, 48, 64, 96)
private val INPLACE_HE_PRESETS = listOf(16, 24, 32, 48, 64, 96, 128)
private val INPLACE_MP3_PRESETS = listOf(32, 64, 96, 128, 192, 256, 320)
private val OUTPUT_FORMAT_ROWS = OutputFormat.entries.chunked(3)
private val TRACK_LIST_PADDING = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 220.dp)
private val SHAPE_10 = RoundedCornerShape(10.dp)
private val SHAPE_8 = RoundedCornerShape(8.dp)

private val INPLACE_SIZE_PRESETS = listOf(
    Triple("500 KB", "500", FileSizeUnit.KB),
    Triple("750 KB", "750", FileSizeUnit.KB),
    Triple("1 MB", "1", FileSizeUnit.MB),
    Triple("2 MB", "2", FileSizeUnit.MB),
    Triple("5 MB", "5", FileSizeUnit.MB),
    Triple("10 MB", "10", FileSizeUnit.MB)
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun MuxScreen(
    viewModel: MuxViewModel,
    onPickVideo: () -> Unit,
    onPickFolder: () -> Unit = {},
    onPickAudio: () -> Unit,
    onPickSubtitle: () -> Unit,
    onPickOutputFolder: () -> Unit,
    onNavigateToConverter: () -> Unit,
    onNavigateToTrim: () -> Unit,
    onNavigateToMerge: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateHome: () -> Unit,
    onOpenPlayer: () -> Unit = {}
) {
    val pagerState = rememberPagerState(pageCount = { 2 })
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var isBottomBarVisible by remember { mutableStateOf(true) }
    val audioListState = rememberLazyListState()
    val subtitleListState = rememberLazyListState()

    var trackToConvert by remember { mutableStateOf<AudioTrackItem?>(null) }

    LaunchedEffect(viewModel.videoFile, viewModel.isMuxing, viewModel.resultMessage) {
        if (viewModel.videoFile == null || viewModel.isMuxing || viewModel.resultMessage != null) {
            isBottomBarVisible = true
        }
    }

    val nestedScrollConnection = remember(viewModel.videoFile, viewModel.isMuxing) {
        object : NestedScrollConnection {
            private var accY = 0f
            private var lastToggleTime = 0L

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (viewModel.videoFile == null || viewModel.isMuxing) return Offset.Zero
                val dy = available.y
                if ((dy < 0f && accY > 0f) || (dy > 0f && accY < 0f)) {
                    accY = 0f
                }
                accY += dy
                val now = SystemClock.elapsedRealtime()
                if (now - lastToggleTime >= 260L) {
                    if (accY < -36f && isBottomBarVisible) {
                        isBottomBarVisible = false
                        accY = 0f
                        lastToggleTime = now
                    } else if (accY > 36f && !isBottomBarVisible) {
                        isBottomBarVisible = true
                        accY = 0f
                        lastToggleTime = now
                    }
                }
                return Offset.Zero
            }
        }
    }

    LaunchedEffect(viewModel.exportMessage) {
        val msg = viewModel.exportMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearExportResult()
        }
    }

    val onSelectPage = remember(scope, pagerState) {
        { target: Int ->
            scope.launch { pagerState.animateScrollToPage(target) }
            Unit
        }
    }

    val showBottomBar = isBottomBarVisible || viewModel.videoFile == null || viewModel.isMuxing || viewModel.resultMessage != null

    Scaffold(
        containerColor = BgDark,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Mux Master", fontWeight = FontWeight.Bold, color = TextPrimary) },
                navigationIcon = {
                    IconButton(onClick = onNavigateHome) {
                        Icon(Icons.Filled.ArrowBack, "Ana ekran", tint = TextSec)
                    }
                },
                actions = {
                    IconButton(onClick = onOpenPlayer) {
                        Icon(Icons.Filled.PlayCircle, "Video Oynatıcı", tint = TextSec)
                    }
                    IconButton(onClick = onNavigateToSettings) {
                        Icon(Icons.Filled.Settings, stringResource(R.string.nav_settings_desc), tint = TextSec)
                    }
                    IconButton(onClick = onNavigateToTrim) {
                        Icon(Icons.Filled.ContentCut, "Video Kırp", tint = TextSec)
                    }
                    IconButton(onClick = onNavigateToMerge) {
                        Icon(Icons.Filled.CallMerge, "Video Birleştir", tint = TextSec)
                    }
                    IconButton(onClick = onNavigateToConverter) {
                        Icon(Icons.Filled.Tune, stringResource(R.string.nav_converter_desc), tint = TextSec)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BgDark)
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            val busy = viewModel.isMuxing || viewModel.isLoading

            if (viewModel.videoFile == null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    TopVideoAndFolderSection(
                        viewModel = viewModel,
                        busy = busy,
                        onPickFolder = onPickFolder,
                        onPickVideo = onPickVideo
                    )
                    Spacer(Modifier.weight(1f))
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(nestedScrollConnection)
                ) {
                    if (viewModel.isConvertingTrack && trackToConvert == null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                                .background(SurfaceHigh, SHAPE_10)
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = PurpleLight)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "${viewModel.convertingTrackName} (%${viewModel.convertingTrackProgress})",
                                color = TextPrimary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = viewModel::cancelTrackConvert, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Filled.Close, stringResource(R.string.cancel_desc), tint = Red, modifier = Modifier.size(16.dp))
                            }
                        }
                    }

                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) { page ->
                        if (page == 0) {
                            val allAudioSel = viewModel.allAudioSelected
                            val selAudioCnt = viewModel.selectedAudioCount
                            val audioTracks = viewModel.audioTracks
                            LazyColumn(
                                state = audioListState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = TRACK_LIST_PADDING
                            ) {
                                item(key = "audio_top_video", contentType = "top_video") {
                                    TopVideoAndFolderSection(
                                        viewModel = viewModel,
                                        busy = busy,
                                        onPickFolder = onPickFolder,
                                        onPickVideo = onPickVideo
                                    )
                                    Spacer(Modifier.height(12.dp))
                                }
                                item(key = "audio_tabs_row", contentType = "tabs_row") {
                                    TrackTabsAndAddRow(
                                        currentPage = pagerState.currentPage,
                                        audioCount = audioTracks.size,
                                        subtitleCount = viewModel.subtitleTracks.size,
                                        totalInTab = audioTracks.size,
                                        selectedInTab = selAudioCnt,
                                        allSelectedInTab = allAudioSel,
                                        isExporting = viewModel.isExporting,
                                        onToggleSelectAll = viewModel::toggleSelectAllAudio,
                                        onExportSelected = viewModel::exportSelectedAudioTracks,
                                        onSelectPage = onSelectPage,
                                        onAddClick = onPickAudio
                                    )
                                }
                                if (audioTracks.isEmpty()) {
                                    item(key = "audio_empty", contentType = "empty_hint") {
                                        EmptyHint(stringResource(R.string.empty_audio_hint))
                                    }
                                } else {
                                    itemsIndexed(
                                        items = audioTracks,
                                        key = { _, track -> "audio_${track.id}" },
                                        contentType = { _, _ -> "audio_track" }
                                    ) { idx, track ->
                                        val isExpanded = viewModel.expandedAudioIds[track.id] ?: false
                                        val onToggleExpand = remember(track.id, isExpanded) {
                                            { viewModel.expandedAudioIds[track.id] = !isExpanded }
                                        }
                                        val onRemove = remember(track.id) { { viewModel.removeAudio(track.id) } }
                                        val onMoveUp = remember(track.id) { { viewModel.moveAudioUp(track.id) } }
                                        val onMoveDown = remember(track.id) { { viewModel.moveAudioDown(track.id) } }
                                        val onExport = remember(track) { { viewModel.exportAudioTrack(track) } }
                                        val onConvertAudio = remember(track) { { trackToConvert = track } }
                                        AudioTrackCard(
                                            track = track,
                                            selectionModeActive = !allAudioSel,
                                            selectedCount = selAudioCnt,
                                            canMoveUp = idx > 0,
                                            canMoveDown = idx < audioTracks.size - 1,
                                            expanded = isExpanded,
                                            onToggleExpand = onToggleExpand,
                                            onUpdate = viewModel::updateAudio,
                                            onRemove = onRemove,
                                            onMoveUp = onMoveUp,
                                            onMoveDown = onMoveDown,
                                            onExport = onExport,
                                            onExportSelected = viewModel::exportSelectedAudioTracks,
                                            onConvertAudio = onConvertAudio,
                                            isConvertingThisTrack = viewModel.isConvertingTrack && viewModel.convertingTrackId == track.id,
                                            convertingProgress = viewModel.convertingTrackProgress,
                                            onCancelConvert = viewModel::cancelTrackConvert
                                        )
                                    }
                                }
                            }
                        } else {
                            val allSubSel = viewModel.allSubtitlesSelected
                            val selSubCnt = viewModel.selectedSubtitleCount
                            val subtitleTracks = viewModel.subtitleTracks
                            LazyColumn(
                                state = subtitleListState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = TRACK_LIST_PADDING
                            ) {
                                item(key = "sub_top_video", contentType = "top_video") {
                                    TopVideoAndFolderSection(
                                        viewModel = viewModel,
                                        busy = busy,
                                        onPickFolder = onPickFolder,
                                        onPickVideo = onPickVideo
                                    )
                                    Spacer(Modifier.height(12.dp))
                                }
                                item(key = "sub_tabs_row", contentType = "tabs_row") {
                                    TrackTabsAndAddRow(
                                        currentPage = pagerState.currentPage,
                                        audioCount = viewModel.audioTracks.size,
                                        subtitleCount = subtitleTracks.size,
                                        totalInTab = subtitleTracks.size,
                                        selectedInTab = selSubCnt,
                                        allSelectedInTab = allSubSel,
                                        isExporting = viewModel.isExporting,
                                        onToggleSelectAll = viewModel::toggleSelectAllSubtitles,
                                        onExportSelected = viewModel::exportSelectedSubtitleTracks,
                                        onSelectPage = onSelectPage,
                                        onAddClick = onPickSubtitle
                                    )
                                }
                                if (subtitleTracks.isEmpty()) {
                                    item(key = "sub_empty", contentType = "empty_hint") {
                                        EmptyHint(stringResource(R.string.empty_subtitle_hint))
                                    }
                                } else {
                                    itemsIndexed(
                                        items = subtitleTracks,
                                        key = { _, track -> "sub_${track.id}" },
                                        contentType = { _, _ -> "subtitle_track" }
                                    ) { idx, track ->
                                        val isExpanded = viewModel.expandedSubtitleIds[track.id] ?: false
                                        val onToggleExpand = remember(track.id, isExpanded) {
                                            { viewModel.expandedSubtitleIds[track.id] = !isExpanded }
                                        }
                                        val onRemove = remember(track.id) { { viewModel.removeSubtitle(track.id) } }
                                        val onMoveUp = remember(track.id) { { viewModel.moveSubtitleUp(track.id) } }
                                        val onMoveDown = remember(track.id) { { viewModel.moveSubtitleDown(track.id) } }
                                        val onExport = remember(track) { { viewModel.exportSubtitleTrack(track) } }
                                        SubtitleTrackCard(
                                            track = track,
                                            selectionModeActive = !allSubSel,
                                            selectedCount = selSubCnt,
                                            canMoveUp = idx > 0,
                                            canMoveDown = idx < subtitleTracks.size - 1,
                                            expanded = isExpanded,
                                            onToggleExpand = onToggleExpand,
                                            onUpdate = viewModel::updateSubtitle,
                                            onRemove = onRemove,
                                            onMoveUp = onMoveUp,
                                            onMoveDown = onMoveDown,
                                            onExport = onExport,
                                            onExportSelected = viewModel::exportSelectedSubtitleTracks
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = showBottomBar,
                enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                BottomMuxBar(
                    outputFolderUri = viewModel.outputFolderUri,
                    outputFileName = viewModel.outputFileName,
                    isMuxing = viewModel.isMuxing,
                    muxProgress = viewModel.muxProgress,
                    resultMessage = viewModel.resultMessage,
                    isSuccess = viewModel.isSuccess,
                    canStartMux = viewModel.videoFile != null && viewModel.outputFolderUri != null && !viewModel.isConvertingTrack,
                    onPickFolder = onPickOutputFolder,
                    onFileNameChange = viewModel::updateOutputFileName,
                    onStart = viewModel::startMux,
                    onCancel = viewModel::cancelMux,
                    onDismissResult = {
                        if (viewModel.isSuccess) viewModel.dismissAndReset() else viewModel.clearResult()
                    }
                )
            }

            AnimatedVisibility(
                visible = !showBottomBar && viewModel.videoFile != null,
                enter = fadeIn() + slideInVertically(initialOffsetY = { it }),
                exit = fadeOut() + slideOutVertically(targetOffsetY = { it }),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 14.dp)
            ) {
                Surface(
                    onClick = { isBottomBarVisible = true },
                    color = Purple,
                    shape = RoundedCornerShape(24.dp),
                    shadowElevation = 6.dp
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                    ) {
                        Icon(Icons.Filled.ExpandLess, null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            stringResource(R.string.action_show_mux_bar),
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }

    val activeTrack = trackToConvert
    if (activeTrack != null) {
        val isConvertingThis = viewModel.isConvertingTrack && viewModel.convertingTrackId == activeTrack.id
        InPlaceAudioConvertDialog(
            track = activeTrack,
            videoDurationMs = viewModel.videoFile?.durationMs ?: 0L,
            isConverting = isConvertingThis,
            progress = viewModel.convertingTrackProgress,
            convertingName = viewModel.convertingTrackName,
            onDismiss = {
                trackToConvert = null
            },
            onCancelConvert = {
                viewModel.cancelTrackConvert()
                trackToConvert = null
            },
            onStartConvert = { format, mode, bitrateKbps, targetSizeBytes, chMode ->
                viewModel.convertAudioTrackInPlace(
                    track = activeTrack,
                    format = format,
                    targetMode = mode,
                    bitrateKbps = bitrateKbps,
                    targetSizeBytes = targetSizeBytes,
                    channelMode = chMode,
                    onComplete = {
                        if (trackToConvert?.id == activeTrack.id) {
                            trackToConvert = null
                        }
                    }
                )
            }
        )
    }
}

@Composable
private fun TopVideoAndFolderSection(
    viewModel: MuxViewModel,
    busy: Boolean,
    onPickFolder: () -> Unit,
    onPickVideo: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
    ) {
        OutlinedButton(
            onClick = onPickFolder,
            enabled = !busy,
            shape = SHAPE_10,
            border = BorderStroke(1.dp, Purple)
        ) {
            Icon(Icons.Filled.FolderOpen, null, tint = PurpleLight, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Klasör Seç", color = TextPrimary, fontSize = 13.sp)
        }
        if (viewModel.folderQueue.isNotEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .weight(1f)
                    .background(Surface, SHAPE_10)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Icon(Icons.Filled.Folder, null, tint = PurpleLight, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        viewModel.folderName.ifBlank { "Klasör" },
                        color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${viewModel.queueIndex + 1} / ${viewModel.folderQueue.size} video",
                        color = TextSec, fontSize = 11.sp
                    )
                }
                IconButton(
                    onClick = viewModel::prevInQueue,
                    enabled = viewModel.hasPrevInQueue && !busy,
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        Icons.Filled.SkipPrevious, "Önceki video",
                        tint = if (viewModel.hasPrevInQueue && !busy) TextPrimary else TextMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = viewModel::nextInQueue,
                    enabled = viewModel.hasNextInQueue && !busy,
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        Icons.Filled.ArrowForward, "Sonraki video",
                        tint = if (viewModel.hasNextInQueue && !busy) PurpleLight else TextMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = viewModel::clearFolderQueue,
                    enabled = !busy,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(Icons.Filled.Close, "Kuyruğu kapat", tint = TextMuted, modifier = Modifier.size(16.dp))
                }
            }
        }
    }

    VideoCard(
        video = viewModel.videoFile,
        isLoading = viewModel.isLoading,
        loadingMessage = viewModel.loadingMessage,
        onPickVideo = onPickVideo,
        onClear = viewModel::clearVideo
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrackTabsAndAddRow(
    currentPage: Int,
    audioCount: Int,
    subtitleCount: Int,
    totalInTab: Int,
    selectedInTab: Int,
    allSelectedInTab: Boolean,
    isExporting: Boolean,
    onToggleSelectAll: () -> Unit,
    onExportSelected: () -> Unit,
    onSelectPage: (Int) -> Unit,
    onAddClick: () -> Unit
) {
    TabRow(selectedTabIndex = currentPage, containerColor = BgDark, contentColor = Purple) {
        Tab(
            selected = currentPage == 0,
            onClick = { onSelectPage(0) },
            text = { Text(stringResource(R.string.tab_audio, audioCount)) }
        )
        Tab(
            selected = currentPage == 1,
            onClick = { onSelectPage(1) },
            text = { Text(stringResource(R.string.tab_subtitle, subtitleCount)) }
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (totalInTab > 0) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(SHAPE_8)
                        .background(if (allSelectedInTab) Purple.copy(alpha = 0.18f) else SurfaceHigh)
                        .border(1.dp, if (allSelectedInTab) Purple else Outline, SHAPE_8)
                        .clickable(onClick = onToggleSelectAll)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Checkbox(
                        checked = allSelectedInTab,
                        onCheckedChange = null,
                        colors = CheckboxDefaults.colors(
                            checkedColor = Purple,
                            uncheckedColor = TextSec,
                            checkmarkColor = Color.White
                        ),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "${stringResource(R.string.action_select_all)} ($selectedInTab/$totalInTab)",
                        color = if (allSelectedInTab) PurpleLight else TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }

                if (selectedInTab > 0) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(SHAPE_8)
                            .background(Amber.copy(alpha = 0.16f))
                            .border(1.dp, Amber.copy(alpha = 0.5f), SHAPE_8)
                            .clickable(enabled = !isExporting, onClick = onExportSelected)
                            .padding(horizontal = 9.dp, vertical = 6.dp)
                    ) {
                        if (isExporting) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Amber)
                        } else {
                            Icon(
                                Icons.Filled.FileDownload,
                                contentDescription = null,
                                tint = Amber,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "${stringResource(R.string.action_export)} ($selectedInTab)",
                            color = Amber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }
        } else {
            Text(
                stringResource(R.string.long_press_track_hint),
                color = TextMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }

        TextButton(onClick = onAddClick) {
            Icon(Icons.Filled.Add, null, tint = Purple, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(
                if (currentPage == 0) stringResource(R.string.add_audio_button) else stringResource(R.string.add_subtitle_button),
                color = Purple,
                fontSize = 12.sp,
                maxLines = 1
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InPlaceAudioConvertDialog(
    track: AudioTrackItem,
    videoDurationMs: Long,
    isConverting: Boolean,
    progress: Int,
    convertingName: String,
    onDismiss: () -> Unit,
    onCancelConvert: () -> Unit,
    onStartConvert: (OutputFormat, TargetMode, Int, Long?, ChannelMode) -> Unit
) {
    var selectedFormat by remember { mutableStateOf(OutputFormat.OPUS) }
    var targetMode by remember { mutableStateOf(TargetMode.BITRATE) }
    var bitrateText by remember { mutableStateOf("64") }
    var targetSizeText by remember { mutableStateOf("1") }
    var targetSizeUnit by remember { mutableStateOf(FileSizeUnit.MB) }
    var channelMode by remember { mutableStateOf(ChannelMode.AUTO) }

    val fallbackTitle = stringResource(R.string.audio_track_fallback_title, track.existingStreamIndex)
    val trackName = remember(track.title, track.source, track.fileDisplayName, fallbackTitle) {
        track.title.ifBlank {
            if (track.source == TrackSource.EXISTING) fallbackTitle else track.fileDisplayName
        }
    }

    val parsedBitrate = remember(bitrateText) { bitrateText.toIntOrNull() }
    val parsedTargetBytes: Long? = remember(targetSizeText, targetSizeUnit) {
        val v = targetSizeText.replace(',', '.').toDoubleOrNull()
        if (v != null && v > 0.0) {
            val b = (v * targetSizeUnit.bytesPerUnit.toDouble()).toLong()
            if (b in (8L * 1024L)..(500L * 1024L * 1024L)) b else null
        } else null
    }

    val isInputValid = remember(targetMode, parsedBitrate, parsedTargetBytes) {
        if (targetMode == TargetMode.BITRATE) {
            parsedBitrate != null && parsedBitrate in 6..512
        } else {
            parsedTargetBytes != null
        }
    }

    val chipColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = Purple, selectedLabelColor = Color.White,
        containerColor = SurfaceHigh, labelColor = TextSec
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = Surface),
            border = BorderStroke(1.dp, Outline),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Autorenew, null, tint = PurpleLight, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.inplace_convert_title),
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                        Text(
                            trackName,
                            color = TextSec,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Filled.Close, stringResource(R.string.action_close), tint = TextSec, modifier = Modifier.size(18.dp))
                    }
                }

                Spacer(Modifier.height(12.dp))

                Text(stringResource(R.string.target_format_title), color = TextSec, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                OUTPUT_FORMAT_ROWS.forEach { rowFormats ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        rowFormats.forEach { fmt ->
                            FilterChip(
                                selected = selectedFormat == fmt,
                                onClick = { if (!isConverting) selectedFormat = fmt },
                                enabled = !isConverting,
                                label = { Text(fmt.label, fontSize = 11.sp) },
                                modifier = Modifier.weight(1f),
                                colors = chipColors
                            )
                        }
                        repeat(3 - rowFormats.size) { Spacer(Modifier.weight(1f)) }
                    }
                }

                Spacer(Modifier.height(10.dp))

                Text(stringResource(R.string.target_mode_title), color = TextSec, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = targetMode == TargetMode.BITRATE,
                        onClick = { if (!isConverting) targetMode = TargetMode.BITRATE },
                        enabled = !isConverting,
                        label = { Text(stringResource(R.string.target_mode_bitrate), fontSize = 11.sp) },
                        modifier = Modifier.weight(1f),
                        colors = chipColors
                    )
                    FilterChip(
                        selected = targetMode == TargetMode.FILE_SIZE,
                        onClick = { if (!isConverting) targetMode = TargetMode.FILE_SIZE },
                        enabled = !isConverting,
                        label = { Text(stringResource(R.string.target_mode_filesize), fontSize = 11.sp) },
                        modifier = Modifier.weight(1f),
                        colors = chipColors
                    )
                }

                Spacer(Modifier.height(10.dp))

                if (targetMode == TargetMode.BITRATE) {
                    val presets = when (selectedFormat) {
                        OutputFormat.OPUS -> INPLACE_OPUS_PRESETS
                        OutputFormat.XHE_AAC -> INPLACE_XHE_PRESETS
                        OutputFormat.HE_AAC, OutputFormat.HE_AAC_V2 -> INPLACE_HE_PRESETS
                        OutputFormat.MP3 -> INPLACE_MP3_PRESETS
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        presets.forEach { preset ->
                            FilterChip(
                                selected = bitrateText == preset.toString(),
                                onClick = { if (!isConverting) bitrateText = preset.toString() },
                                enabled = !isConverting,
                                label = { Text("${preset}k", fontSize = 10.sp) },
                                modifier = Modifier.weight(1f),
                                colors = chipColors
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = bitrateText,
                        onValueChange = { if (!isConverting) bitrateText = it.filter { ch -> ch.isDigit() }.take(4) },
                        label = { Text(stringResource(R.string.custom_bitrate_label), fontSize = 11.sp) },
                        singleLine = true,
                        enabled = !isConverting,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        suffix = { Text(stringResource(R.string.kbps_suffix), fontSize = 11.sp, color = TextMuted) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Purple, unfocusedBorderColor = Outline,
                            focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary
                        )
                    )
                } else {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        INPLACE_SIZE_PRESETS.forEach { (label, valStr, unit) ->
                            FilterChip(
                                selected = targetSizeText == valStr && targetSizeUnit == unit,
                                onClick = {
                                    if (!isConverting) {
                                        targetSizeText = valStr
                                        targetSizeUnit = unit
                                    }
                                },
                                enabled = !isConverting,
                                label = { Text(label, fontSize = 10.sp, maxLines = 1) },
                                modifier = Modifier.weight(1f),
                                colors = chipColors
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = targetSizeText,
                            onValueChange = { raw ->
                                if (!isConverting) {
                                    val norm = raw.replace(',', '.')
                                    val sb = StringBuilder()
                                    var dot = false
                                    for (ch in norm) {
                                        if (ch.isDigit()) sb.append(ch)
                                        else if (ch == '.' && !dot) { dot = true; sb.append(ch) }
                                        if (sb.length >= 7) break
                                    }
                                    targetSizeText = sb.toString()
                                }
                            },
                            label = { Text(stringResource(R.string.custom_filesize_label), fontSize = 11.sp) },
                            singleLine = true,
                            enabled = !isConverting,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            suffix = { Text(targetSizeUnit.label, fontSize = 11.sp, color = TextMuted) },
                            modifier = Modifier.weight(1f),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Purple, unfocusedBorderColor = Outline,
                                focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary
                            )
                        )
                        FileSizeUnit.entries.forEach { unit ->
                            FilterChip(
                                selected = targetSizeUnit == unit,
                                onClick = { if (!isConverting) targetSizeUnit = unit },
                                enabled = !isConverting,
                                label = { Text(unit.label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                colors = chipColors
                            )
                        }
                    }
                    if (parsedTargetBytes != null && videoDurationMs > 0L) {
                        val autoKbps = remember(videoDurationMs, parsedTargetBytes, selectedFormat) {
                            (AudioConversionEngine.calculateBpsForFileSize(videoDurationMs, parsedTargetBytes, selectedFormat) / 1000.0)
                                .roundToInt().coerceAtLeast(6)
                        }
                        Text(
                            stringResource(R.string.filesize_auto_bitrate_preview, autoKbps, "$targetSizeText ${targetSizeUnit.label}"),
                            color = TextSec,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                Text("Kanal", color = TextSec, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                val monoLabel = stringResource(R.string.channel_mono)
                val stereoLabel = stringResource(R.string.channel_stereo)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = channelMode == ChannelMode.AUTO,
                        onClick = { if (!isConverting) channelMode = ChannelMode.AUTO },
                        enabled = !isConverting,
                        label = { Text("Otomatik", fontSize = 11.sp) },
                        modifier = Modifier.weight(1f),
                        colors = chipColors
                    )
                    FilterChip(
                        selected = channelMode == ChannelMode.MONO,
                        onClick = { if (!isConverting) channelMode = ChannelMode.MONO },
                        enabled = !isConverting,
                        label = { Text(monoLabel, fontSize = 11.sp) },
                        modifier = Modifier.weight(1f),
                        colors = chipColors
                    )
                    FilterChip(
                        selected = channelMode == ChannelMode.STEREO,
                        onClick = { if (!isConverting) channelMode = ChannelMode.STEREO },
                        enabled = !isConverting,
                        label = { Text(stereoLabel, fontSize = 11.sp) },
                        modifier = Modifier.weight(1f),
                        colors = chipColors
                    )
                }

                Spacer(Modifier.height(14.dp))

                if (isConverting) {
                    Column(Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LinearProgressIndicator(
                                progress = { progress / 100f },
                                modifier = Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)),
                                color = Purple, trackColor = SurfaceHigh
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.progress_percent, progress), color = TextSec, fontSize = 12.sp)
                        }
                        if (convertingName.isNotBlank()) {
                            Text(
                                stringResource(R.string.converting_file, convertingName),
                                color = TextMuted, fontSize = 11.sp, maxLines = 1,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onDismiss,
                                modifier = Modifier.weight(1f).height(44.dp),
                                shape = SHAPE_10,
                                colors = ButtonDefaults.buttonColors(containerColor = Purple)
                            ) {
                                Icon(Icons.Filled.VisibilityOff, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    stringResource(R.string.action_hide_background),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    maxLines = 1
                                )
                            }
                            OutlinedButton(
                                onClick = onCancelConvert,
                                modifier = Modifier.height(44.dp),
                                border = BorderStroke(1.dp, Red),
                                shape = SHAPE_10
                            ) {
                                Icon(Icons.Filled.Close, null, tint = Red, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.cancel_desc), color = Red, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            }
                        }
                    }
                } else {
                    Button(
                        onClick = {
                            onStartConvert(
                                selectedFormat,
                                targetMode,
                                parsedBitrate ?: 64,
                                parsedTargetBytes,
                                channelMode
                            )
                        },
                        enabled = isInputValid,
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Purple, disabledContainerColor = SurfaceHigh)
                    ) {
                        Icon(Icons.Filled.Autorenew, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(R.string.inplace_convert_action, selectedFormat.label.uppercase()),
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyHint(text: String) {
    Box(modifier = Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) {
        Text(text, color = TextMuted, fontSize = 13.sp)
    }
}
