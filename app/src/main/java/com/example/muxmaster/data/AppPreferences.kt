package com.example.muxmaster.data

import android.content.Context
import android.net.Uri

class AppPreferences(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var defaultOutputFolder: Uri?
        get() = prefs.getString(KEY_OUTPUT_FOLDER, null)?.let {
            try { Uri.parse(it) } catch (_: Exception) { null }
        }
        set(value) {
            prefs.edit().putString(KEY_OUTPUT_FOLDER, value?.toString()).apply()
        }

    var themeMode: String
        get() = prefs.getString(KEY_THEME_MODE, "dark") ?: "dark"
        set(value) { prefs.edit().putString(KEY_THEME_MODE, value).apply() }

    var castDiagLogsEnabled: Boolean
        get() = prefs.getBoolean(KEY_CAST_DIAG_LOGS, false)
        set(value) { prefs.edit().putBoolean(KEY_CAST_DIAG_LOGS, value).apply() }

    /**
     * Klasör kuyruğunda kalınan video numarası.
     *
     * Aynı klasör yeniden seçildiğinde (uygulama kapatılıp açıldığında dahil) tek tek
     * ileri basmak gerekmez: kaldığın video numarasından devam edilir.
     */
    fun loadQueuePosition(folderKey: String): Int {
        if (folderKey.isBlank()) return 0
        val saved = prefs.getString(KEY_QUEUE_FOLDER, null) ?: return 0
        if (saved != folderKey) return 0
        return prefs.getInt(KEY_QUEUE_INDEX, 0)
    }

    fun saveQueuePosition(folderKey: String, index: Int) {
        if (folderKey.isBlank()) return
        prefs.edit()
            .putString(KEY_QUEUE_FOLDER, folderKey)
            .putInt(KEY_QUEUE_INDEX, index.coerceAtLeast(0))
            .apply()
    }

    /**
     * Videonun son oynatılan konumunu (milisaniye) saklar.
     * En fazla 50 kayıt tutulur; videonun ilk 5 sn veya son 10 sn içindeyse temizlenir.
     */
    fun savePlaybackPosition(mediaKey: String, positionMs: Long, durationMs: Long) {
        if (mediaKey.isBlank()) return
        val key = normalizeMediaKey(mediaKey)
        val entries = loadPositionMap()
        val nearStart = positionMs < 5_000L
        val nearEnd = durationMs > 15_000L && positionMs >= durationMs - 10_000L
        if (nearStart || nearEnd) {
            entries.remove(key)
        } else {
            entries.remove(key)
            entries[key] = positionMs to durationMs.coerceAtLeast(0L)
            while (entries.size > MAX_SAVED_POSITIONS) {
                val oldest = entries.keys.firstOrNull() ?: break
                entries.remove(oldest)
            }
        }
        persistPositionMap(entries)
    }

    fun loadPlaybackPosition(mediaKey: String): Pair<Long, Long>? {
        if (mediaKey.isBlank()) return null
        val key = normalizeMediaKey(mediaKey)
        val entry = loadPositionMap()[key] ?: return null
        val (pos, dur) = entry
        if (pos < 5_000L) return null
        if (dur > 15_000L && pos >= dur - 10_000L) return null
        return entry
    }

    fun clearPlaybackPosition(mediaKey: String) {
        if (mediaKey.isBlank()) return
        val entries = loadPositionMap()
        if (entries.remove(normalizeMediaKey(mediaKey)) != null) {
            persistPositionMap(entries)
        }
    }

    private fun normalizeMediaKey(raw: String): String {
        val trimmed = raw.trim()
        val base = if (trimmed.startsWith("http", ignoreCase = true)) {
            val noHash = trimmed.substringBefore('#')
            val pathPart = noHash.substringBefore('?')
            val queryPart = noHash.substringAfter('?', "")
            // YouTube watch URL'lerinde ?v= parametresi videoyu benzersiz tanımlar; asla atma
            val ytId = if (pathPart.contains("youtube.com", ignoreCase = true) && queryPart.isNotEmpty()) {
                queryPart.split('&').firstOrNull { it.startsWith("v=") }?.substringAfter("v=")?.takeIf { it.isNotBlank() }
            } else null
            if (ytId != null) {
                "yt:$ytId"
            } else {
                pathPart
            }
        } else {
            trimmed
        }
        return base.hashCode().toUInt().toString(16)
    }

    private fun loadPositionMap(): LinkedHashMap<String, Pair<Long, Long>> {
        val raw = prefs.getString(KEY_PLAYBACK_POSITIONS, null).orEmpty()
        val map = LinkedHashMap<String, Pair<Long, Long>>()
        if (raw.isEmpty()) return map
        raw.split('\n').forEach { line ->
            val parts = line.split('|')
            if (parts.size == 3) {
                val k = parts[0]
                val p = parts[1].toLongOrNull()
                val d = parts[2].toLongOrNull()
                if (k.isNotEmpty() && p != null && d != null) {
                    map[k] = p to d
                }
            }
        }
        return map
    }

    private fun persistPositionMap(map: LinkedHashMap<String, Pair<Long, Long>>) {
        val serialized = map.entries.joinToString("\n") { (k, v) -> "$k|${v.first}|${v.second}" }
        prefs.edit().putString(KEY_PLAYBACK_POSITIONS, serialized).apply()
    }

    companion object {
        private const val PREFS_NAME = "muxmaster_prefs"
        private const val KEY_OUTPUT_FOLDER = "default_output_folder"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_QUEUE_FOLDER = "queue_folder"
        private const val KEY_QUEUE_INDEX = "queue_index"
        private const val KEY_CAST_DIAG_LOGS = "cast_diag_logs_enabled"
        private const val KEY_PLAYBACK_POSITIONS = "playback_positions"
        private const val MAX_SAVED_POSITIONS = 50
    }
}
