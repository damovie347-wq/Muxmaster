package com.example.muxmaster.ui.screens

import com.example.muxmaster.ui.components.TvRemoteButton
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.muxmaster.ui.theme.BgDark
import com.example.muxmaster.ui.theme.PurpleLight
import com.example.muxmaster.ui.theme.TextMuted
import com.example.muxmaster.ui.theme.TextPrimary
import com.example.muxmaster.ui.theme.TextSec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

internal val PLAYABLE_EXT = setOf(
    "mkv", "mp4", "m4v", "webm", "avi", "mov", "ts", "m2ts", "mts", "3gp", "flv", "wmv", "mpg", "mpeg",
    "ogv", "mp3", "m4a", "aac", "flac", "opus", "ogg", "wav", "mka", "ac3", "eac3"
)
internal val AUDIO_EXT = setOf("mp3", "m4a", "aac", "flac", "opus", "ogg", "wav", "mka", "ac3", "eac3")

@Immutable
private data class BrowserEntry(
    val file: File,
    val name: String,
    val absolutePath: String,
    val isDirectory: Boolean,
    val isAudio: Boolean,
    val sizeLabelText: String
)

private data class CachedDir(
    val entries: List<BrowserEntry>,
    val scannedAtMs: Long
)

private object BrowserDirCache {
    private const val TTL_MS = 30_000L
    private val cache = LruCache<String, CachedDir>(16)

    fun getIfFresh(path: String): List<BrowserEntry>? {
        val hit = synchronized(cache) { cache.get(path) } ?: return null
        if (SystemClock.elapsedRealtime() - hit.scannedAtMs > TTL_MS) return null
        return hit.entries
    }

    fun put(path: String, entries: List<BrowserEntry>) {
        synchronized(cache) {
            cache.put(path, CachedDir(entries, SystemClock.elapsedRealtime()))
        }
    }

    fun invalidate(path: String) {
        synchronized(cache) { cache.remove(path) }
    }
}

/**
 * Oynatıcı giriş ekranı:
 * - URL aç
 * - Sistem seçicisiyle dosya seç (Google Drive hesapları dahil doğrudan uygulama içinde oynatır)
 * - Uygulama içi yerel dosya gezgini
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerHomeScreen(
    onBack: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onPickFile: () -> Unit,
    onPlayFile: (File) -> Unit,
    onOpenStreamUri: (Uri) -> Unit = { u -> onOpenUrl(u.toString()) },
    onNeedStorage: () -> Unit,
    hasStorage: () -> Boolean
) {
    var browsing by rememberSaveable { mutableStateOf(false) }

    if (browsing) {
        LocalFileBrowser(onClose = { browsing = false }, onPlayFile = onPlayFile)
        return
    }

    var url by rememberSaveable { mutableStateOf("") }
    Scaffold(
        containerColor = BgDark,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, "Geri", tint = TextSec)
                    }
                },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.PlayCircle, null, tint = PurpleLight, modifier = Modifier.size(30.dp))
                        Spacer(Modifier.size(12.dp))
                        Text("Video Oynatıcı", color = TextPrimary, fontWeight = FontWeight.Medium)
                    }
                },
                actions = { TvRemoteButton() },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BgDark)
            )
        }
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(24.dp).widthIn(max = 420.dp)
            ) {
                val clipboard = LocalClipboardManager.current
                val openUrl = remember(onOpenUrl) {
                    {
                        val trimmed = url.trim()
                        if (trimmed.isNotEmpty()) onOpenUrl(trimmed)
                    }
                }
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Video veya YouTube URL") },
                    placeholder = { Text("https://youtu.be/...") },
                    trailingIcon = {
                        IconButton(onClick = {
                            val clip = clipboard.getText()?.text?.trim().orEmpty()
                            if (clip.isNotBlank()) url = clip
                        }) {
                            Icon(Icons.Filled.ContentPaste, "Yapıştır")
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { openUrl() }),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.size(4.dp))
                Button(onClick = openUrl, enabled = url.isNotBlank()) {
                    Icon(Icons.Filled.Link, null, modifier = Modifier.padding(end = 8.dp))
                    Text("URL'yi aç")
                }
                OutlinedButton(onClick = onPickFile) {
                    Icon(Icons.Filled.UploadFile, null, modifier = Modifier.padding(end = 8.dp))
                    Text("Dosya seç")
                }
                OutlinedButton(onClick = { if (hasStorage()) browsing = true else onNeedStorage() }) {
                    Icon(Icons.Filled.FolderOpen, null, modifier = Modifier.padding(end = 8.dp))
                    Text("Dosya gezginini aç")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LocalFileBrowser(onClose: () -> Unit, onPlayFile: (File) -> Unit) {
    val rootPath = remember { Environment.getExternalStorageDirectory().absolutePath }
    var path by rememberSaveable { mutableStateOf(rootPath) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var entries by remember { mutableStateOf<List<BrowserEntry>>(BrowserDirCache.getIfFresh(path) ?: emptyList()) }
    val dir = remember(path) { File(path) }

    LaunchedEffect(path, refreshTick) {
        val cached = if (refreshTick == 0) BrowserDirCache.getIfFresh(path) else null
        if (cached != null) {
            entries = cached
            return@LaunchedEffect
        }
        entries = withContext(Dispatchers.IO) {
            val raw = File(path).listFiles() ?: emptyArray()
            val list = raw
                .asSequence()
                .filter { !it.name.startsWith(".") }
                .mapNotNull { f ->
                    val isDir = f.isDirectory
                    val ext = if (isDir) "" else f.extension.lowercase()
                    if (!isDir && ext !in PLAYABLE_EXT) return@mapNotNull null
                    BrowserEntry(
                        file = f,
                        name = f.name,
                        absolutePath = f.absolutePath,
                        isDirectory = isDir,
                        isAudio = !isDir && ext in AUDIO_EXT,
                        sizeLabelText = if (isDir) "" else sizeLabel(f.length())
                    )
                }
                .sortedWith(compareBy<BrowserEntry>({ !it.isDirectory }, { it.name.lowercase() }))
                .toList()
            BrowserDirCache.put(path, list)
            list
        }
    }

    val goUp = remember(path, rootPath, onClose) {
        {
            val parent = dir.parentFile
            if (dir.absolutePath == rootPath || parent == null) onClose()
            else path = parent.absolutePath
        }
    }
    val onEntryClick = remember(onPlayFile) {
        { entry: BrowserEntry ->
            if (entry.isDirectory) path = entry.absolutePath else onPlayFile(entry.file)
        }
    }
    BackHandler(onBack = goUp)

    Scaffold(
        containerColor = BgDark,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = goUp) {
                        Icon(Icons.Filled.ArrowBack, "Geri", tint = TextSec)
                    }
                },
                title = {
                    Column {
                        Text(
                            if (path == rootPath) "Dahili depolama" else dir.name,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            path,
                            color = TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                },
                actions = {
                    IconButton(onClick = {
                        BrowserDirCache.invalidate(path)
                        refreshTick++
                    }) {
                        Icon(Icons.Filled.Refresh, "Yenile", tint = TextSec)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BgDark)
            )
        }
    ) { pad ->
        if (entries.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                Text("Bu klasörde video yok", color = TextMuted)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(pad)) {
                items(
                    items = entries,
                    key = { it.absolutePath },
                    contentType = { if (it.isDirectory) "dir" else "file" }
                ) { entry ->
                    BrowserRow(entry = entry, onClick = onEntryClick)
                }
            }
        }
    }
}

@Composable
private fun BrowserRow(
    entry: BrowserEntry,
    onClick: (BrowserEntry) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick(entry) }
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Icon(
            imageVector = when {
                entry.isDirectory -> Icons.Filled.Folder
                entry.isAudio -> Icons.Filled.MusicNote
                else -> Icons.Filled.Movie
            },
            contentDescription = null,
            tint = if (entry.isDirectory) PurpleLight else TextSec,
            modifier = Modifier.size(28.dp)
        )
        Spacer(Modifier.size(16.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.name, color = TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!entry.isDirectory) {
                Text(
                    entry.sizeLabelText,
                    color = TextMuted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

private fun sizeLabel(b: Long): String = when {
    b >= 1L shl 30 -> String.format(Locale.US, "%.2f GB", b / (1L shl 30).toDouble())
    b >= 1L shl 20 -> String.format(Locale.US, "%.1f MB", b / (1L shl 20).toDouble())
    else -> "${b / 1024} KB"
}
