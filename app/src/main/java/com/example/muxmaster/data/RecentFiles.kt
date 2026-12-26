package com.example.muxmaster.data

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections
import java.util.concurrent.TimeUnit

/**
 * Ana ekrandaki "Son Dosyalar" listesinin tek bir satırı.
 *
 * [uriString] kalıcı olarak saklanır (SharedPreferences); uygulama yeniden açıldığında
 * dosya yine açılabilsin diye URI'nin okuma izni seçim anında alınmaya çalışılır.
 */
@Immutable
data class RecentMedia(
    val uriString: String,
    val name: String,
    val durationMs: Long = 0L,
    val lastUsedMs: Long = 0L
) {
    val isAudio: Boolean
        get() {
            val ext = name.substringAfterLast('.', "").lowercase()
            return ext in AUDIO_ONLY_EXTS
        }

    companion object {
        private val AUDIO_ONLY_EXTS = setOf(
            "mp3", "m4a", "aac", "flac", "opus", "ogg", "oga", "wav", "mka", "ac3", "eac3", "wma", "dts"
        )
    }
}

/**
 * "Son Dosyalar" listesini SharedPreferences içinde JSON olarak tutar ve bellekte önbellekler.
 * En fazla [MAX_ITEMS] kayıt saklanır, en son kullanılan en üstte olur.
 *
 * Disk yazımları [Dispatchers.IO] üzerinde debounced/birleştirilmiş olarak yapılır;
 * Compose ana iş parçacığı asla disk I/O veya JSON serileştirme ile bloklanmaz.
 */
object RecentFiles {
    private const val PREFS_NAME = "muxmaster_recent_files"
    private const val KEY_ITEMS = "items"
    private const val MAX_ITEMS = 100
    private const val WRITE_DEBOUNCE_MS = 450L
    private const val DUPLICATE_ADD_WINDOW_MS = 2_000L

    private val lock = Any()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var cached: List<RecentMedia>? = null
    private var pendingFlushJob: Job? = null
    private var dirtyVersion = 0L
    private var flushedVersion = 0L
    private var appContextRef: Context? = null

    fun load(context: Context): List<RecentMedia> {
        cached?.let { return it }
        synchronized(lock) {
            cached?.let { return it }
            val appCtx = context.applicationContext
            appContextRef = appCtx
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_ITEMS, null)
            val parsed = if (raw.isNullOrBlank()) {
                emptyList()
            } else {
                runCatching {
                    val array = JSONArray(raw)
                    buildList(array.length()) {
                        for (i in 0 until array.length()) {
                            val obj = array.optJSONObject(i) ?: continue
                            val uri = obj.optString("uri", "")
                            val name = obj.optString("name", "")
                            if (uri.isBlank() || name.isBlank()) continue
                            add(
                                RecentMedia(
                                    uriString = uri,
                                    name = name,
                                    durationMs = obj.optLong("durationMs", 0L),
                                    lastUsedMs = obj.optLong("lastUsedMs", 0L)
                                )
                            )
                        }
                    }
                }.getOrDefault(emptyList())
            }
            cached = parsed
            return parsed
        }
    }

    private fun scheduleFlushLocked(context: Context, delayMs: Long = WRITE_DEBOUNCE_MS) {
        appContextRef = context.applicationContext
        dirtyVersion++
        pendingFlushJob?.cancel()
        pendingFlushJob = ioScope.launch {
            delay(delayMs)
            flushNow()
        }
    }

    private fun flushNow() {
        val itemsToSave: List<RecentMedia>
        val versionToSave: Long
        val ctx: Context
        synchronized(lock) {
            if (flushedVersion >= dirtyVersion) return
            itemsToSave = cached ?: return
            versionToSave = dirtyVersion
            ctx = appContextRef ?: return
        }

        val array = JSONArray()
        for (item in itemsToSave) {
            array.put(
                JSONObject().apply {
                    put("uri", item.uriString)
                    put("name", item.name)
                    put("durationMs", item.durationMs)
                    put("lastUsedMs", item.lastUsedMs)
                }
            )
        }
        // commit() on Dispatchers.IO avoids QueuedWork main-thread fsync stalls during Activity.onStop()
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ITEMS, array.toString())
            .commit()

        synchronized(lock) {
            if (versionToSave > flushedVersion) {
                flushedVersion = versionToSave
            }
        }
    }

    /** Dosyayı listenin en başına ekler (zaten varsa yukarı taşır). */
    fun add(context: Context, uri: Uri, name: String?, durationMs: Long = 0L) {
        if (name.isNullOrBlank()) return
        val appCtx = context.applicationContext
        val uriString = uri.toString()
        MediaThumbs.clearFailed(uriString)

        val currentSnapshot = cached
        if (currentSnapshot == null) {
            ioScope.launch {
                val loaded = load(appCtx)
                applyAdd(appCtx, loaded, uriString, name, durationMs)
            }
            return
        }
        applyAdd(appCtx, currentSnapshot, uriString, name, durationMs)
    }

    private fun applyAdd(
        appCtx: Context,
        initialList: List<RecentMedia>,
        uriString: String,
        name: String,
        durationMs: Long
    ) {
        synchronized(lock) {
            val current = cached ?: initialList
            val now = System.currentTimeMillis()
            val top = current.firstOrNull()
            if (top != null &&
                top.uriString == uriString &&
                top.name == name &&
                (durationMs <= 0L || top.durationMs == durationMs) &&
                (now - top.lastUsedMs) < DUPLICATE_ADD_WINDOW_MS
            ) {
                return
            }
            val existing = current.firstOrNull { it.uriString == uriString }
            val entry = RecentMedia(
                uriString = uriString,
                name = name,
                durationMs = if (durationMs > 0L) durationMs else (existing?.durationMs ?: 0L),
                lastUsedMs = now
            )
            val updated = (listOf(entry) + current.filter { it.uriString != uriString }).take(MAX_ITEMS)
            cached = updated
            scheduleFlushLocked(appCtx)
        }
    }

    /** Hesaplanan süreyi kalıcı olarak kaydeder, böylece sonraki açılışlarda yeniden okunmaz. */
    fun updateDuration(context: Context, uriString: String, durationMs: Long) {
        if (durationMs <= 0L) return
        val appCtx = context.applicationContext
        if (cached == null) {
            ioScope.launch {
                load(appCtx)
                applyUpdateDuration(appCtx, uriString, durationMs)
            }
            return
        }
        applyUpdateDuration(appCtx, uriString, durationMs)
    }

    private fun applyUpdateDuration(appCtx: Context, uriString: String, durationMs: Long) {
        synchronized(lock) {
            val current = cached ?: return
            var changed = false
            val updated = current.map { item ->
                if (item.uriString == uriString && item.durationMs <= 0L) {
                    changed = true
                    item.copy(durationMs = durationMs)
                } else {
                    item
                }
            }
            if (changed) {
                cached = updated
                scheduleFlushLocked(appCtx)
            }
        }
    }

    fun remove(context: Context, uriString: String) {
        val appCtx = context.applicationContext
        if (cached == null) {
            ioScope.launch {
                load(appCtx)
                applyRemove(appCtx, uriString)
            }
            return
        }
        applyRemove(appCtx, uriString)
    }

    private fun applyRemove(appCtx: Context, uriString: String) {
        synchronized(lock) {
            val current = cached ?: return
            val updated = current.filter { it.uriString != uriString }
            if (updated.size != current.size) {
                cached = updated
                scheduleFlushLocked(appCtx, delayMs = 250L)
            }
        }
    }

    fun clear(context: Context) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val current = cached
            if (current != null && current.isEmpty()) return
            cached = emptyList()
            scheduleFlushLocked(appCtx, delayMs = 200L)
        }
    }
}

/**
 * Son dosyalar listesindeki videoların süresini ve küçük önizleme resmini
 * (thumbnail) tek geçişte çıkarır ve bellek içi LRU önbellekte tutar.
 */
object MediaThumbs {

    data class MediaMeta(val durationMs: Long, val thumbnail: Bitmap?)

    private val thumbCache = LruCache<String, Bitmap>(24)
    private val failedMetaKeys: MutableSet<String> =
        Collections.synchronizedSet(object : LinkedHashSet<String>() {
            override fun add(element: String): Boolean {
                if (size >= 64) {
                    val it = iterator()
                    if (it.hasNext()) {
                        it.next()
                        it.remove()
                    }
                }
                return super.add(element)
            }
        })

    fun clearFailed(uriString: String) {
        failedMetaKeys.remove(uriString)
    }

    fun cachedThumbnail(uriString: String): Bitmap? {
        val bmp = thumbCache.get(uriString) ?: return null
        if (bmp.isRecycled) {
            thumbCache.remove(uriString)
            return null
        }
        return bmp
    }

    private fun retrieverFor(context: Context, uri: Uri): MediaMetadataRetriever? {
        val retriever = MediaMetadataRetriever()
        return try {
            if (uri.scheme == "file") {
                retriever.setDataSource(uri.path)
            } else {
                retriever.setDataSource(context, uri)
            }
            retriever
        } catch (_: Exception) {
            runCatching { retriever.release() }
            null
        }
    }

    /** Tek MediaMetadataRetriever oturumunda hem süreyi hem de küçük önizlemeyi çıkarır. */
    fun loadMeta(
        context: Context,
        uri: Uri,
        knownDurationMs: Long,
        needThumb: Boolean,
        maxWidth: Int = 160,
        maxHeight: Int = 120
    ): MediaMeta {
        val key = uri.toString()
        val cachedThumb = if (needThumb) cachedThumbnail(key) else null
        val needDur = knownDurationMs <= 0L
        val needFetchThumb = needThumb && cachedThumb == null
        if (!needDur && !needFetchThumb) {
            return MediaMeta(knownDurationMs, cachedThumb)
        }
        if (failedMetaKeys.contains(key)) {
            return MediaMeta(knownDurationMs, cachedThumb)
        }
        val retriever = retrieverFor(context, uri) ?: run {
            failedMetaKeys.add(key)
            return MediaMeta(knownDurationMs, cachedThumb)
        }
        return try {
            val dur = if (needDur) {
                runCatching {
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L
                }.getOrDefault(0L)
            } else knownDurationMs

            val thumb = if (needFetchThumb) {
                extractScaledFrame(retriever, maxWidth, maxHeight)?.also { bmp ->
                    thumbCache.put(key, bmp)
                }
            } else cachedThumb

            if (dur <= 0L && (!needFetchThumb || thumb == null)) {
                failedMetaKeys.add(key)
            }
            MediaMeta(dur, thumb)
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun durationMs(context: Context, uri: Uri): Long {
        val retriever = retrieverFor(context, uri) ?: return 0L
        return try {
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** Videodan küçük bir kare alır; ses dosyalarında null döner. */
    fun thumbnail(context: Context, uri: Uri, maxWidth: Int = 160, maxHeight: Int = 120): Bitmap? {
        val key = uri.toString()
        cachedThumbnail(key)?.let { return it }
        val retriever = retrieverFor(context, uri) ?: return null
        return try {
            extractScaledFrame(retriever, maxWidth, maxHeight)?.also { thumbCache.put(key, it) }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun extractScaledFrame(
        retriever: MediaMetadataRetriever,
        maxWidth: Int,
        maxHeight: Int
    ): Bitmap? {
        return try {
            val timeUs = TimeUnit.SECONDS.toMicros(1L)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    maxWidth,
                    maxHeight
                )
            } else {
                val frame = retriever.getFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                ) ?: return null
                val scale = minOf(
                    maxWidth.toFloat() / frame.width.coerceAtLeast(1),
                    maxHeight.toFloat() / frame.height.coerceAtLeast(1)
                ).coerceAtMost(1f)
                if (scale >= 1f) {
                    frame
                } else {
                    val scaled = Bitmap.createScaledBitmap(
                        frame,
                        (frame.width * scale).toInt().coerceAtLeast(1),
                        (frame.height * scale).toInt().coerceAtLeast(1),
                        true
                    )
                    if (scaled !== frame) frame.recycle()
                    scaled
                }
            }
        } catch (_: Exception) {
            null
        }
    }
}
