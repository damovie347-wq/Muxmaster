package com.example.muxmaster.ui.screens

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.collectAsState
import com.example.muxmaster.cast.CastDiagLogger
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.text.font.FontFamily
import android.widget.Toast
import android.content.ClipboardManager
import android.content.ClipData
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.muxmaster.R
import com.example.muxmaster.data.YouTubeAudioPreference
import com.example.muxmaster.data.YouTubeHdrPreference
import com.example.muxmaster.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val SETTINGS_SHAPE_14 = RoundedCornerShape(14.dp)
private val SETTINGS_SHAPE_12 = RoundedCornerShape(12.dp)
private val SETTINGS_SHAPE_10 = RoundedCornerShape(10.dp)
private val SETTINGS_SHAPE_8 = RoundedCornerShape(8.dp)
private val SETTINGS_SHAPE_5 = RoundedCornerShape(5.dp)
private val SETTINGS_SHAPE_3 = RoundedCornerShape(3.dp)
private val SETTINGS_WHITE_14 = Color.White.copy(alpha = 0.14f)

private val YT_AUDIO_OPTIONS = listOf(
    YouTubeAudioPreference.AUTO to "Otomatik",
    YouTubeAudioPreference.OPUS to "Opus",
    YouTubeAudioPreference.M4A to "M4A (AAC)"
)

private val YT_HDR_OPTIONS = listOf(
    YouTubeHdrPreference.AUTO to "Otomatik",
    YouTubeHdrPreference.SDR to "SDR",
    YouTubeHdrPreference.HDR to "HDR"
)

private fun queryIgnoringBatteryOptimizations(context: Context): Boolean {
    val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    return pm.isIgnoringBatteryOptimizations(context.packageName)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    outputFolderUri: Uri?,
    onPickOutputFolder: () -> Unit,
    onNavigateBack: () -> Unit,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit
) {
    val context = LocalContext.current
    val currentLang = LocalConfiguration.current.locales[0].language
    val scope = rememberCoroutineScope()

    var batteryOptimizationIgnored by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val ignored = withContext(Dispatchers.IO) {
            loadSkipSeconds(context)
            loadSwipeGesturesEnabled(context)
            loadClassicSliderEnabled(context)
            loadYouTubeAudioPref(context)
            loadYouTubeHdrPref(context)
            queryIgnoringBatteryOptimizations(context)
        }
        batteryOptimizationIgnored = ignored
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch {
                    batteryOptimizationIgnored = withContext(Dispatchers.IO) {
                        queryIgnoringBatteryOptimizations(context)
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val trLabel = stringResource(R.string.settings_language_tr)
    val enLabel = stringResource(R.string.settings_language_en)
    val deLabel = stringResource(R.string.settings_language_de)
    val languages = remember(trLabel, enLabel, deLabel) {
        listOf("tr" to trLabel, "en" to enLabel, "de" to deLabel)
    }

    val chipColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = Purple,
        selectedLabelColor = Color.White,
        containerColor = SurfaceHigh,
        labelColor = TextSec
    )
    val switchColors = SwitchDefaults.colors(
        checkedThumbColor = Color.White,
        checkedTrackColor = Purple,
        uncheckedThumbColor = TextSec,
        uncheckedTrackColor = SurfaceHigh
    )

    Scaffold(
        containerColor = BgDark,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title), fontWeight = FontWeight.Bold, color = TextPrimary) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.Filled.ArrowBack, stringResource(R.string.settings_nav_back_desc), tint = TextSec)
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
            // ── Dil ──────────────────────────────────────────────────────
            Text(
                stringResource(R.string.settings_language_title),
                color = TextSec, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Card(
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Outline),
                shape = SETTINGS_SHAPE_14,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    languages.forEachIndexed { index, (code, label) ->
                        if (index > 0) Divider(color = Outline, thickness = 0.5.dp)
                        val selectLang = remember(code, context) {
                            {
                                AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(code))
                                (context as? Activity)?.recreate()
                                Unit
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = selectLang)
                                .padding(horizontal = 14.dp, vertical = 4.dp)
                        ) {
                            RadioButton(
                                selected = currentLang == code,
                                onClick = selectLang,
                                colors = RadioButtonDefaults.colors(selectedColor = Purple, unselectedColor = TextMuted)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(label, color = TextPrimary, fontSize = 14.sp)
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))

            // ── Görünüm ──────────────────────────────────────────────────
            Text(
                stringResource(R.string.settings_theme_title),
                color = TextSec, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Card(
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Outline),
                shape = SETTINGS_SHAPE_14,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        ThemePreviewTile(
                            label = stringResource(R.string.settings_theme_light),
                            previewBg = Color(0xFFF5F5F7),
                            previewSurface = Color(0xFFFFFFFF),
                            previewAccent = Color(0xFF6E56CF),
                            selected = themeMode == ThemeMode.LIGHT,
                            onClick = { onThemeModeChange(ThemeMode.LIGHT) },
                            modifier = Modifier.weight(1f)
                        )
                        ThemePreviewTile(
                            label = stringResource(R.string.settings_theme_dark),
                            previewBg = Color(0xFF0F0F10),
                            previewSurface = Color(0xFF1F1F28),
                            previewAccent = Color(0xFF7C6FE0),
                            selected = themeMode == ThemeMode.DARK,
                            onClick = { onThemeModeChange(ThemeMode.DARK) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        ThemePreviewTile(
                            label = stringResource(R.string.settings_theme_amoled),
                            previewBg = Color(0xFF000000),
                            previewSurface = Color(0xFF0A0A0C),
                            previewAccent = Color(0xFF7C6FE0),
                            selected = themeMode == ThemeMode.AMOLED,
                            onClick = { onThemeModeChange(ThemeMode.AMOLED) },
                            modifier = Modifier.weight(1f)
                        )
                        ThemePreviewTile(
                            label = stringResource(R.string.settings_theme_system),
                            previewBg = Color(0xFF20202A),
                            previewSurface = Color(0xFF2E2E3A),
                            previewAccent = Color(0xFFB3A6EE),
                            selected = themeMode == ThemeMode.SYSTEM,
                            onClick = { onThemeModeChange(ThemeMode.SYSTEM) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        stringResource(R.string.settings_theme_desc),
                        color = TextMuted, fontSize = 11.sp
                    )
                }
            }

            Spacer(Modifier.height(24.dp))

            // ── Video Oynatıcı Atlama Süresi ──────────────────────────────
            Text(
                "Video Oynatıcı Atlama Süresi",
                color = TextSec, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Card(
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Outline),
                shape = SETTINGS_SHAPE_14,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text(
                        "Video oynarken ekranın sağ/sol kısmına çift tıkladığında veya ileri/geri butonlarına bastığında kaç saniye atlanacağını seç (orta kısma çift tıklamak videoyu durdurur/oynatır).",
                        color = TextMuted, fontSize = 11.sp, modifier = Modifier.padding(bottom = 10.dp)
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        SKIP_SECOND_OPTIONS.forEach { sec ->
                            val selected = skipSecondsState.intValue == sec
                            FilterChip(
                                selected = selected,
                                onClick = { saveSkipSeconds(context, sec) },
                                label = { Text("${sec} sn", fontSize = 11.sp) },
                                modifier = Modifier.weight(1f),
                                colors = chipColors
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))

            // ── Oynatıcı Kaydırma Hareketleri ─────────────────────────────
            Text(
                stringResource(R.string.settings_swipe_gestures_section),
                color = TextSec, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Card(
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Outline),
                shape = SETTINGS_SHAPE_14,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            saveSwipeGesturesEnabled(context, !swipeGesturesEnabledState.value)
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            stringResource(R.string.settings_swipe_gestures_title),
                            color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            stringResource(R.string.settings_swipe_gestures_desc),
                            color = TextMuted, fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = swipeGesturesEnabledState.value,
                        onCheckedChange = { saveSwipeGesturesEnabled(context, it) },
                        colors = switchColors
                    )
                }
            }

            Spacer(Modifier.height(24.dp))

            // ── Oynatıcı İlerleme Çubuğu ──────────────────────────────────
            Text(
                stringResource(R.string.settings_classic_slider_section),
                color = TextSec, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Card(
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Outline),
                shape = SETTINGS_SHAPE_14,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            saveClassicSliderEnabled(context, !classicSliderEnabledState.value)
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            stringResource(R.string.settings_classic_slider_title),
                            color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            stringResource(R.string.settings_classic_slider_desc),
                            color = TextMuted, fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = classicSliderEnabledState.value,
                        onCheckedChange = { saveClassicSliderEnabled(context, it) },
                        colors = switchColors
                    )
                }
            }

            Spacer(Modifier.height(24.dp))

            // ── YouTube Ses Formatı ───────────────────────────────────────
            Text(
                "YouTube Ses Formatı",
                color = TextSec, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Card(
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Outline),
                shape = SETTINGS_SHAPE_14,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text(
                        "YouTube videolarında tercih edilen ses kodeğini seçin. Cihaz veya video seçili formatı desteklemiyorsa otomatik olarak uyumlu ses akışına geçilir.",
                        color = TextMuted, fontSize = 11.sp, modifier = Modifier.padding(bottom = 10.dp)
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        YT_AUDIO_OPTIONS.forEach { (pref, label) ->
                            val selected = youtubeAudioPrefState.value == pref
                            FilterChip(
                                selected = selected,
                                onClick = { saveYouTubeAudioPref(context, pref) },
                                label = { Text(label, fontSize = 11.sp) },
                                modifier = Modifier.weight(1f),
                                colors = chipColors
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))

            // ── YouTube HDR / SDR Tercihi ─────────────────────────────────
            Text(
                "YouTube HDR / SDR Tercihi",
                color = TextSec, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Card(
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Outline),
                shape = SETTINGS_SHAPE_14,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text(
                        "Açılışta varsayılan olarak SDR veya HDR akışından hangisinin seçileceğini belirleyin. Kalite menüsünden dilediğiniz zaman değiştirebilirsiniz.",
                        color = TextMuted, fontSize = 11.sp, modifier = Modifier.padding(bottom = 10.dp)
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        YT_HDR_OPTIONS.forEach { (pref, label) ->
                            val selected = youtubeHdrPrefState.value == pref
                            FilterChip(
                                selected = selected,
                                onClick = { saveYouTubeHdrPref(context, pref) },
                                label = { Text(label, fontSize = 11.sp) },
                                modifier = Modifier.weight(1f),
                                colors = chipColors
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))

            // ── Varsayılan Çıktı Klasörü ─────────────────────────────────
            Text(
                stringResource(R.string.settings_output_folder_title),
                color = TextSec, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Card(
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Outline),
                shape = SETTINGS_SHAPE_14,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text(
                        stringResource(R.string.settings_output_folder_desc),
                        color = TextMuted, fontSize = 11.sp, modifier = Modifier.padding(bottom = 10.dp)
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SurfaceHigh, SETTINGS_SHAPE_10)
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Filled.Folder, null, tint = Amber, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            outputFolderUri?.lastPathSegment ?: stringResource(R.string.settings_output_folder_none),
                            color = if (outputFolderUri != null) TextPrimary else TextMuted,
                            fontSize = 12.sp, maxLines = 1, modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onPickOutputFolder) {
                            Text(
                                if (outputFolderUri == null) stringResource(R.string.action_select) else stringResource(R.string.action_change),
                                color = PurpleLight, fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))

            // ── Arka Plan Performansı ────────────────────────────────────
            Text(
                stringResource(R.string.settings_battery_title),
                color = TextSec, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Card(
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Outline),
                shape = SETTINGS_SHAPE_14,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text(
                        stringResource(R.string.settings_battery_desc),
                        color = TextMuted, fontSize = 11.sp, modifier = Modifier.padding(bottom = 10.dp)
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SurfaceHigh, SETTINGS_SHAPE_10)
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Filled.BatteryChargingFull, null, tint = if (batteryOptimizationIgnored) Green else Amber, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (batteryOptimizationIgnored) stringResource(R.string.settings_battery_status_ok) else stringResource(R.string.settings_battery_status_restricted),
                            color = TextPrimary, fontSize = 12.sp, maxLines = 1, modifier = Modifier.weight(1f)
                        )
                        if (!batteryOptimizationIgnored) {
                            TextButton(onClick = {
                                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                }
                                runCatching { context.startActivity(intent) }
                            }) {
                                Text(stringResource(R.string.settings_battery_action), color = PurpleLight, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // ── CAST / DLNA TANI LOGLARI ────────────────────────────────────
            val diagEnabled by CastDiagLogger.enabled.collectAsState()
            val diagVersion by CastDiagLogger.version.collectAsState()
            val diagLines = remember(diagVersion, diagEnabled) {
                if (diagEnabled || diagVersion > 0L) CastDiagLogger.snapshot() else emptyList()
            }
            val diagPreview = remember(diagLines) {
                if (diagLines.isEmpty()) "Henüz kayıt yok. DLNA / Cast veya Proxy kullanıldığında olaylar burada listelenir."
                else diagLines.takeLast(80).joinToString("\n")
            }

            Surface(
                color = Surface,
                border = BorderStroke(1.dp, Outline),
                shape = SETTINGS_SHAPE_14,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(14.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Cast / DLNA Tanı Logları",
                                color = TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "Hafif bellek içi halka tampon (en fazla 400 satır). Sorun yaşandığında kopyalayıp paylaşın.",
                                color = TextMuted,
                                fontSize = 11.sp
                            )
                        }
                        Switch(
                            checked = diagEnabled,
                            onCheckedChange = { enabled ->
                                CastDiagLogger.setEnabled(context, enabled)
                            }
                        )
                    }

                    Spacer(Modifier.height(10.dp))

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = {
                                val text = CastDiagLogger.dumpText()
                                if (text.isBlank()) {
                                    Toast.makeText(context, "Kopyalanacak log yok", Toast.LENGTH_SHORT).show()
                                } else {
                                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("MuxMaster Cast Logs", text))
                                    Toast.makeText(context, "${diagLines.size} satır kopyalandı", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = SETTINGS_SHAPE_10
                        ) {
                            Text("Tümünü Kopyala", color = PurpleLight, fontSize = 12.sp, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = {
                                CastDiagLogger.clear()
                                Toast.makeText(context, "Loglar temizlendi", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.weight(1f),
                            shape = SETTINGS_SHAPE_10
                        ) {
                            Text("Temizle", color = TextSec, fontSize = 12.sp, maxLines = 1)
                        }
                    }

                    if (diagEnabled || diagLines.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 84.dp, max = 220.dp)
                                .clip(SETTINGS_SHAPE_10)
                                .background(Color(0xFF0E1015))
                                .border(0.5.dp, Outline, SETTINGS_SHAPE_10)
                                .verticalScroll(rememberScrollState())
                                .horizontalScroll(rememberScrollState())
                                .padding(10.dp)
                        ) {
                            Text(
                                text = diagPreview,
                                color = Color(0xFFD0D7DE),
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ThemePreviewTile(
    label: String,
    previewBg: Color,
    previewSurface: Color,
    previewAccent: Color,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent90 = remember(previewAccent) { previewAccent.copy(alpha = 0.9f) }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(SETTINGS_SHAPE_12)
            .background(if (selected) Purple.copy(alpha = 0.10f) else SurfaceHigh)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) Purple else Outline,
                shape = SETTINGS_SHAPE_12
            )
            .clickable(onClick = onClick)
            .padding(8.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .clip(SETTINGS_SHAPE_8)
                .background(previewBg)
                .border(0.5.dp, SETTINGS_WHITE_14, SETTINGS_SHAPE_8)
        ) {
            Box(
                modifier = Modifier
                    .padding(start = 6.dp, top = 6.dp)
                    .fillMaxWidth(0.55f)
                    .height(6.dp)
                    .clip(SETTINGS_SHAPE_3)
                    .background(previewAccent)
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp)
                    .fillMaxWidth(0.62f)
                    .height(22.dp)
                    .clip(SETTINGS_SHAPE_5)
                    .background(previewSurface)
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .size(16.dp)
                    .clip(SETTINGS_SHAPE_5)
                    .background(accent90)
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (selected) {
                Icon(
                    Icons.Filled.CheckCircle,
                    null,
                    tint = Purple,
                    modifier = Modifier.size(13.dp)
                )
                Spacer(Modifier.width(4.dp))
            }
            Text(
                label,
                color = if (selected) PurpleLight else TextSec,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1
            )
        }
    }
}
