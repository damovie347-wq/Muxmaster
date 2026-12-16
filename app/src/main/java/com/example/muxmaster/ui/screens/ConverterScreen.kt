package com.example.muxmaster.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.muxmaster.R
import com.example.muxmaster.ui.theme.*
import com.example.muxmaster.viewmodel.ChannelMode
import com.example.muxmaster.viewmodel.ConvertQueueItem
import com.example.muxmaster.viewmodel.ConvertStatus
import com.example.muxmaster.viewmodel.ConverterViewModel
import com.example.muxmaster.viewmodel.FileSizeUnit
import com.example.muxmaster.viewmodel.OutputFormat
import com.example.muxmaster.viewmodel.TargetMode
import java.util.Locale
import kotlin.math.roundToInt

private val MP3_BITRATE_PRESETS = listOf(32, 64, 96, 128, 192, 256, 320)
private val OPUS_BITRATE_PRESETS = listOf(16, 24, 32, 64, 96, 128, 192)
private val XHE_BITRATE_PRESETS = listOf(12, 16, 24, 32, 48, 64, 96)
private val HE_BITRATE_PRESETS = listOf(16, 24, 32, 48, 64, 96, 128)
private val CONVERTER_FORMAT_ROWS = OutputFormat.entries.chunked(3)

private val CONV_SHAPE_14 = RoundedCornerShape(14.dp)
private val CONV_SHAPE_12 = RoundedCornerShape(12.dp)
private val CONV_SHAPE_10 = RoundedCornerShape(10.dp)
private val CONV_SHAPE_3 = RoundedCornerShape(3.dp)
private val CONV_RED_15 = Red.copy(alpha = 0.15f)
private val CONV_GREEN_15 = Green.copy(alpha = 0.15f)

private data class SizePreset(val label: String, val valueText: String, val unit: FileSizeUnit)

private val FILE_SIZE_PRESETS = listOf(
    SizePreset("250 KB", "250", FileSizeUnit.KB),
    SizePreset("500 KB", "500", FileSizeUnit.KB),
    SizePreset("750 KB", "750", FileSizeUnit.KB),
    SizePreset("1 MB", "1", FileSizeUnit.MB),
    SizePreset("1.5 MB", "1.5", FileSizeUnit.MB),
    SizePreset("2 MB", "2", FileSizeUnit.MB),
    SizePreset("5 MB", "5", FileSizeUnit.MB)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConverterScreen(
    viewModel: ConverterViewModel,
    onPickAudio: () -> Unit,
    onPickOutputFolder: () -> Unit,
    onNavigateBack: () -> Unit
) {
    val chipColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = Purple, selectedLabelColor = Color.White,
        containerColor = SurfaceHigh, labelColor = TextSec
    )

    Scaffold(
        containerColor = BgDark,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.converter_title), fontWeight = FontWeight.Bold, color = TextPrimary) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.Filled.ArrowBack, stringResource(R.string.nav_back_to_mux_desc), tint = TextSec)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BgDark)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {

            // ── 1) KAYNAK DOSYALAR (çoklu) ────────────────────────────────────
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                val sourceTitle = stringResource(R.string.source_files_title)
                SectionTitle(if (viewModel.queue.isNotEmpty()) "$sourceTitle (${viewModel.queue.size})" else sourceTitle)
                Spacer(Modifier.weight(1f))
                if (viewModel.queue.isNotEmpty() && !viewModel.isConverting) {
                    TextButton(onClick = viewModel::clearQueue, contentPadding = PaddingValues(0.dp)) {
                        Text(stringResource(R.string.clear_all), color = TextSec, fontSize = 11.sp)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Outline),
                shape = CONV_SHAPE_14,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(14.dp)) {
                    if (viewModel.queue.isEmpty() && !viewModel.isLoading) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.MusicNote, null, tint = TextMuted, modifier = Modifier.size(28.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(stringResource(R.string.no_file_selected), color = TextSec, modifier = Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(12.dp))
                    } else {
                        viewModel.queue.forEachIndexed { index, item ->
                            key(item.id) {
                                if (index > 0) Divider(color = Outline, thickness = 0.5.dp)
                                val autoKbps = remember(
                                    item.id,
                                    item.durationMs,
                                    viewModel.targetMode,
                                    viewModel.targetSizeText,
                                    viewModel.targetSizeUnit,
                                    viewModel.outputFormat
                                ) {
                                    if (viewModel.targetMode == TargetMode.FILE_SIZE) {
                                        viewModel.previewAutoBitrateKbps(item)
                                    } else null
                                }
                                val onRemove = remember(item.id) { { viewModel.removeFromQueue(item.id) } }
                                QueueItemRow(
                                    item = item,
                                    autoBitrateKbps = autoKbps,
                                    onRemove = onRemove,
                                    removeEnabled = !viewModel.isConverting
                                )
                            }
                        }
                        if (viewModel.isLoading) {
                            if (viewModel.queue.isNotEmpty()) Divider(color = Outline, thickness = 0.5.dp)
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Purple)
                                Spacer(Modifier.width(10.dp))
                                Text(viewModel.loadingMessage, color = TextSec, fontSize = 12.sp, maxLines = 1, modifier = Modifier.weight(1f))
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    Button(
                        onClick = onPickAudio,
                        enabled = !viewModel.isLoading && !viewModel.isConverting,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Purple)
                    ) {
                        Icon(Icons.Filled.FileOpen, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (viewModel.queue.isEmpty()) stringResource(R.string.pick_audio_multi) else stringResource(R.string.add_more_files))
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            // ── 2) HEDEF FORMAT ───────────────────────────────────────────────
            SectionTitle(stringResource(R.string.target_format_title))
            CONVERTER_FORMAT_ROWS.forEach { rowFormats ->
                Row(modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowFormats.forEach { fmt ->
                        val selected = viewModel.outputFormat == fmt
                        FilterChip(
                            selected = selected,
                            onClick = { viewModel.selectFormat(fmt) },
                            enabled = !viewModel.isConverting,
                            label = { Text(fmt.label, fontSize = 12.sp) },
                            modifier = Modifier.weight(1f),
                            colors = chipColors
                        )
                    }
                    repeat(3 - rowFormats.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // ── 3) KODLAMA MODU: HEDEF BİTRATE vs HEDEF DOSYA BOYUTU ──────────
            SectionTitle(stringResource(R.string.target_mode_title))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = viewModel.targetMode == TargetMode.BITRATE,
                    onClick = { viewModel.selectTargetMode(TargetMode.BITRATE) },
                    enabled = !viewModel.isConverting,
                    label = { Text(stringResource(R.string.target_mode_bitrate), fontSize = 12.sp) },
                    modifier = Modifier.weight(1f),
                    colors = chipColors
                )
                FilterChip(
                    selected = viewModel.targetMode == TargetMode.FILE_SIZE,
                    onClick = { viewModel.selectTargetMode(TargetMode.FILE_SIZE) },
                    enabled = !viewModel.isConverting,
                    label = { Text(stringResource(R.string.target_mode_filesize), fontSize = 12.sp) },
                    modifier = Modifier.weight(1f),
                    colors = chipColors
                )
            }

            Spacer(Modifier.height(14.dp))

            if (viewModel.targetMode == TargetMode.BITRATE) {
                SectionTitle(stringResource(R.string.target_bitrate_title, viewModel.outputFormat.label))

                val presets = when (viewModel.outputFormat) {
                    OutputFormat.OPUS -> OPUS_BITRATE_PRESETS
                    OutputFormat.XHE_AAC -> XHE_BITRATE_PRESETS
                    OutputFormat.HE_AAC, OutputFormat.HE_AAC_V2 -> HE_BITRATE_PRESETS
                    OutputFormat.MP3 -> MP3_BITRATE_PRESETS
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    presets.forEach { preset ->
                        val selected = viewModel.bitrateKbpsText == preset.toString()
                        FilterChip(
                            selected = selected,
                            onClick = { viewModel.updateBitrateText(preset.toString()) },
                            enabled = !viewModel.isConverting,
                            label = { Text("${preset}k", fontSize = 11.sp) },
                            modifier = Modifier.weight(1f),
                            colors = chipColors
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                OutlinedTextField(
                    value = viewModel.bitrateKbpsText,
                    onValueChange = viewModel::updateBitrateText,
                    label = { Text(stringResource(R.string.custom_bitrate_label), fontSize = 11.sp) },
                    singleLine = true,
                    enabled = !viewModel.isConverting,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    suffix = { Text(stringResource(R.string.kbps_suffix), fontSize = 12.sp, color = TextMuted) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Purple, unfocusedBorderColor = Outline,
                        focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary
                    )
                )

                val parsedBr = remember(viewModel.bitrateKbpsText) { viewModel.bitrateKbpsText.toIntOrNull() }
                val brHint = when {
                    parsedBr == null || parsedBr < 6 -> stringResource(R.string.bitrate_invalid)
                    parsedBr < 32  -> stringResource(R.string.bitrate_speech_only)
                    parsedBr < 64  -> stringResource(R.string.bitrate_low_music)
                    parsedBr <= 128 -> stringResource(R.string.bitrate_good)
                    parsedBr <= 192 -> stringResource(R.string.bitrate_high)
                    else -> stringResource(R.string.bitrate_too_high)
                }
                Text(brHint, color = if (parsedBr != null && parsedBr >= 6) TextSec else Red, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
            } else {
                SectionTitle(stringResource(R.string.target_filesize_title, viewModel.outputFormat.label))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FILE_SIZE_PRESETS.forEach { preset ->
                        val selected = viewModel.targetSizeText == preset.valueText && viewModel.targetSizeUnit == preset.unit
                        FilterChip(
                            selected = selected,
                            onClick = { viewModel.applySizePreset(preset.valueText, preset.unit) },
                            enabled = !viewModel.isConverting,
                            label = { Text(preset.label, fontSize = 10.sp, maxLines = 1) },
                            modifier = Modifier.weight(1f),
                            colors = chipColors
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = viewModel.targetSizeText,
                        onValueChange = viewModel::updateTargetSizeText,
                        label = { Text(stringResource(R.string.custom_filesize_label), fontSize = 11.sp) },
                        singleLine = true,
                        enabled = !viewModel.isConverting,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        suffix = { Text(viewModel.targetSizeUnit.label, fontSize = 12.sp, color = TextMuted) },
                        modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Purple, unfocusedBorderColor = Outline,
                            focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary
                        )
                    )
                    FileSizeUnit.entries.forEach { unit ->
                        FilterChip(
                            selected = viewModel.targetSizeUnit == unit,
                            onClick = { viewModel.selectTargetSizeUnit(unit) },
                            enabled = !viewModel.isConverting,
                            label = { Text(unit.label, fontWeight = FontWeight.SemiBold, fontSize = 12.sp) },
                            colors = chipColors
                        )
                    }
                }

                val targetBytes = remember(viewModel.targetSizeText, viewModel.targetSizeUnit) {
                    viewModel.parseTargetSizeBytes()
                }
                val firstItem = viewModel.queue.firstOrNull()
                val firstAutoKbps = remember(firstItem?.id, firstItem?.durationMs, viewModel.targetSizeText, viewModel.targetSizeUnit, viewModel.outputFormat) {
                    firstItem?.let { viewModel.previewAutoBitrateKbps(it) }
                }
                val sizeHint = when {
                    targetBytes == null -> stringResource(R.string.filesize_invalid)
                    firstAutoKbps != null -> stringResource(
                        R.string.filesize_auto_bitrate_preview,
                        firstAutoKbps,
                        "${viewModel.targetSizeText} ${viewModel.targetSizeUnit.label}"
                    )
                    else -> stringResource(R.string.filesize_auto_bitrate_hint)
                }
                Text(
                    sizeHint,
                    color = if (targetBytes != null) TextSec else Red,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            Spacer(Modifier.height(16.dp))

            // ── KANAL (Otomatik / Mono / Stereo) ─────────────────────────────
            SectionTitle("Kanal")
            val monoLabel = stringResource(R.string.channel_mono)
            val stereoLabel = stringResource(R.string.channel_stereo)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = viewModel.channelMode == ChannelMode.AUTO,
                    onClick = { viewModel.selectChannelMode(ChannelMode.AUTO) },
                    enabled = !viewModel.isConverting,
                    label = { Text("Otomatik", fontSize = 12.sp) },
                    modifier = Modifier.weight(1f),
                    colors = chipColors
                )
                FilterChip(
                    selected = viewModel.channelMode == ChannelMode.MONO,
                    onClick = { viewModel.selectChannelMode(ChannelMode.MONO) },
                    enabled = !viewModel.isConverting,
                    label = { Text(monoLabel, fontSize = 12.sp) },
                    modifier = Modifier.weight(1f),
                    colors = chipColors
                )
                FilterChip(
                    selected = viewModel.channelMode == ChannelMode.STEREO,
                    onClick = { viewModel.selectChannelMode(ChannelMode.STEREO) },
                    enabled = !viewModel.isConverting,
                    label = { Text(stereoLabel, fontSize = 12.sp) },
                    modifier = Modifier.weight(1f),
                    colors = chipColors
                )
            }
            if (viewModel.outputFormat == OutputFormat.HE_AAC_V2 && viewModel.channelMode == ChannelMode.MONO) {
                Text("HE-AAC v2 yalnızca stereo destekler; Mono seçilince HE-AAC (v1) mono üretilir.", color = TextSec, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
            }

            Spacer(Modifier.height(20.dp))

            // ── 4) ÇIKTI KLASÖRÜ ──────────────────────────────────────────────
            SectionTitle(stringResource(R.string.output_folder_title))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Surface, CONV_SHAPE_10)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Filled.Folder, null, tint = Amber, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    viewModel.outputFolderUri?.lastPathSegment ?: stringResource(R.string.output_folder_none),
                    color = if (viewModel.outputFolderUri != null) TextPrimary else TextMuted,
                    fontSize = 12.sp, maxLines = 1, modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onPickOutputFolder, enabled = !viewModel.isConverting) {
                    Text(if (viewModel.outputFolderUri == null) stringResource(R.string.action_select) else stringResource(R.string.action_change), color = PurpleLight, fontSize = 12.sp)
                }
            }
            Text(
                stringResource(R.string.output_folder_hint),
                color = TextMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 4.dp)
            )

            Spacer(Modifier.height(16.dp))

            // ── 5) SONUÇ ──────────────────────────────────────────────────────
            AnimatedVisibility(visible = viewModel.resultMessage != null && !viewModel.isConverting, enter = fadeIn(), exit = fadeOut()) {
                val msg = viewModel.resultMessage
                if (msg != null) {
                    val bg = if (viewModel.isSuccess) CONV_GREEN_15 else CONV_RED_15
                    val fg = if (viewModel.isSuccess) Green else Red
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                            .background(bg, CONV_SHAPE_10)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Icon(if (viewModel.isSuccess) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline, null, tint = fg, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(msg, color = fg, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        IconButton(onClick = { if (viewModel.isSuccess) viewModel.dismissAndReset() else viewModel.clearResult() }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Filled.Close, stringResource(R.string.action_close), tint = fg.copy(alpha = 0.7f), modifier = Modifier.size(16.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }

            // ── 6) DÖNÜŞTÜR / İPTAL (progress izole) ────────────────────────
            ConvertActionSection(viewModel = viewModel)

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ConvertActionSection(viewModel: ConverterViewModel) {
    if (viewModel.isConverting) {
        val progress = viewModel.convertProgress
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.weight(1f).height(6.dp).clip(CONV_SHAPE_3),
                    color = Purple, trackColor = SurfaceHigh
                )
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.progress_percent, progress), color = TextSec, fontSize = 12.sp)
            }
            if (viewModel.currentFileName.isNotBlank()) {
                Text(
                    stringResource(R.string.converting_file, viewModel.currentFileName),
                    color = TextMuted, fontSize = 11.sp, maxLines = 1,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth().height(50.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {}, enabled = false,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    shape = CONV_SHAPE_12,
                    colors = ButtonDefaults.buttonColors(disabledContainerColor = SurfaceHigh)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = PurpleLight)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.converting_label, progress), fontWeight = FontWeight.SemiBold, color = TextPrimary)
                }
                IconButton(
                    onClick = viewModel::cancelConvert,
                    modifier = Modifier.size(50.dp).clip(CONV_SHAPE_12).background(CONV_RED_15)
                ) {
                    Icon(Icons.Filled.Close, stringResource(R.string.cancel_desc), tint = Red, modifier = Modifier.size(22.dp))
                }
            }
        }
    } else {
        val pendingCount = remember(viewModel.queue) {
            viewModel.queue.count { it.status == ConvertStatus.PENDING || it.status == ConvertStatus.ERROR }
        }
        Button(
            onClick = viewModel::startConvert,
            enabled = pendingCount > 0 && viewModel.outputFolderUri != null && viewModel.isTargetValid(),
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = CONV_SHAPE_12,
            colors = ButtonDefaults.buttonColors(containerColor = Purple, disabledContainerColor = SurfaceHigh)
        ) {
            Icon(Icons.Filled.Autorenew, null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            val label = if (pendingCount > 1) {
                stringResource(R.string.convert_button_multi, pendingCount, viewModel.outputFormat.label.uppercase(Locale.US))
            } else {
                stringResource(R.string.convert_button_single, viewModel.outputFormat.label.uppercase(Locale.US))
            }
            Text(label, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
    }
}

@Composable
private fun QueueItemRow(
    item: ConvertQueueItem,
    autoBitrateKbps: Int?,
    onRemove: () -> Unit,
    removeEnabled: Boolean
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
    ) {
        if (item.status == ConvertStatus.CONVERTING) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Purple)
        } else {
            val (icon, tint) = when (item.status) {
                ConvertStatus.PENDING -> Icons.Filled.Schedule to TextMuted
                ConvertStatus.DONE -> Icons.Filled.CheckCircle to Green
                ConvertStatus.ERROR -> Icons.Filled.ErrorOutline to Red
                else -> Icons.Filled.Schedule to TextMuted
            }
            Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(item.displayName, color = TextPrimary, fontSize = 13.sp, maxLines = 1, fontWeight = FontWeight.Medium)
            val subtitle = when (item.status) {
                ConvertStatus.PENDING -> {
                    val base = stringResource(R.string.queue_item_subtitle, item.sourceCodec, channelLabel(item.sourceChannels), item.fileSizeMb)
                    if (autoBitrateKbps != null) "$base · → ~${autoBitrateKbps} kbps" else base
                }
                ConvertStatus.CONVERTING -> stringResource(R.string.converting_label, item.progress)
                ConvertStatus.DONE -> {
                    val outMb = item.outputSizeMb ?: 0f
                    val formattedSize = if (outMb < 1.0f) {
                        "${(outMb * 1024f).roundToInt()} KB"
                    } else {
                        String.format(Locale.US, "%.2f MB", outMb)
                    }
                    stringResource(R.string.done_label_text, formattedSize)
                }
                ConvertStatus.ERROR -> item.errorMessage ?: stringResource(R.string.err_ffmpeg_code, "?")
            }
            Text(subtitle, color = if (item.status == ConvertStatus.ERROR) Red else TextSec, fontSize = 11.sp, maxLines = 1)
        }
        if (removeEnabled && item.status != ConvertStatus.CONVERTING) {
            IconButton(onClick = onRemove, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Filled.Close, stringResource(R.string.delete_desc), tint = TextSec, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = TextSec, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 8.dp))
}

@Composable
private fun channelLabel(ch: Int): String = when (ch) {
    1 -> stringResource(R.string.channel_mono)
    2 -> stringResource(R.string.channel_stereo)
    6 -> stringResource(R.string.channel_51)
    8 -> stringResource(R.string.channel_71)
    else -> stringResource(R.string.channel_generic, ch)
}
