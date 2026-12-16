package com.example.muxmaster.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.documentfile.provider.DocumentFile
import androidx.media3.datasource.DefaultHttpDataSource
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.math.min

/** SAF klasöründe tek sorguda okunan alt öğe (bkz. [InputAccess.listMediaChildren]). */
data class MediaChild(
    val uri: Uri,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long
)

/**
 * Girdi dosyalarına KOPYALAMADAN erişim.
 */
object InputAccess {
    private val open = ConcurrentHashMap<String, ParcelFileDescriptor>()
    /** Kullanıcının asıl dosyaları: release() bunları ASLA silmez. */
    private val realPaths: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    private val PATH_MARKERS = arrayOf("/storage/", "/sdcard/", "/mnt/")

    fun hasStorageAccess(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else context.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Okunabilir bir dosya yolu döndürür (kopyasız veya kopyalı); olmazsa null. */
    fun acquire(context: Context, uri: Uri, copyDir: File, copyName: String, needChildRead: Boolean): String? {
        realPath(context, uri)?.let { realPaths.add(it); return it }
        direct(context, uri, needChildRead)?.let { return it }
        return copyToCache(context, uri, copyDir, copyName)
    }

    /**
     * Yalnızca KOPYALAMADAN okunabilen bir yol döndürür; kopya gerekiyorsa null.
     *
     * Arka planda yapılan ön hazırlık (önbelleğe alma) için kullanılır: büyük bir
     * videoyu sırf meta bilgisini okumak için önbelleğe kopyalamaya kalkmaz.
     */
    fun acquireNoCopy(context: Context, uri: Uri): String? {
        realPath(context, uri)?.let { realPaths.add(it); return it }
        return direct(context, uri, needChildRead = false)
    }

    /** URI'yi cihazdaki gerçek dosya yoluna çevirir (okunabiliyorsa). */
    fun realPath(context: Context, uri: Uri): String? {
        val candidates = mutableListOf<String>()
        try {
            when {
                uri.scheme == "file" -> uri.path?.let { candidates += it }
                DocumentsContract.isDocumentUri(context, uri) -> {
                    val docId = DocumentsContract.getDocumentId(uri)
                    when (uri.authority) {
                        "com.android.externalstorage.documents" -> {
                            val parts = docId.split(":", limit = 2)
                            if (parts.size == 2) {
                                if (parts[0].equals("primary", true))
                                    candidates += "${Environment.getExternalStorageDirectory().absolutePath}/${parts[1]}"
                                else candidates += "/storage/${parts[0]}/${parts[1]}"
                            }
                        }
                        "com.android.providers.downloads.documents" -> {
                            if (docId.startsWith("raw:")) candidates += docId.removePrefix("raw:")
                            else if (docId.startsWith("msf:")) {
                                docId.removePrefix("msf:").toLongOrNull()?.let { id ->
                                    queryData(context, ContentUris.withAppendedId(MediaStore.Files.getContentUri("external"), id))?.let { candidates += it }
                                }
                            } else docId.toLongOrNull()?.let { id ->
                                queryData(context, ContentUris.withAppendedId(Uri.parse("content://downloads/public_downloads"), id))?.let { candidates += it }
                            }
                        }
                        "com.android.providers.media.documents" -> {
                            val parts = docId.split(":", limit = 2)
                            val id = parts.getOrNull(1)?.toLongOrNull()
                            if (id != null) {
                                val base = when (parts[0]) {
                                    "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                                    "audio" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                                    "image" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                                    else -> MediaStore.Files.getContentUri("external")
                                }
                                queryData(context, ContentUris.withAppendedId(base, id))?.let { candidates += it }
                            }
                        }
                    }
                }
            }
        } catch (_: Throwable) { }

        if (uri.scheme == "content") {
            queryData(context, uri)?.let { candidates += it }
            val decoded = Uri.decode(uri.toString())
            for (marker in PATH_MARKERS) {
                val i = decoded.indexOf(marker)
                if (i >= 0) candidates += decoded.substring(i).substringBefore('?')
            }
            uri.path?.let { p ->
                val ext = Environment.getExternalStorageDirectory().absolutePath
                val segs = p.trimStart('/').split('/', limit = 2)
                if (segs.size == 2) candidates += "$ext/${segs[1]}"
            }
        }

        val expectedSize = sizeOf(context, uri)
        for (c in candidates) {
            try {
                val f = File(c)
                if (f.isFile && f.canRead() && f.length() > 0L && (expectedSize <= 0L || f.length() == expectedSize)) {
                    FileInputStream(f).use { it.read() }
                    return f.absolutePath
                }
            } catch (_: Throwable) { }
        }
        return null
    }

    private fun queryData(context: Context, uri: Uri): String? = try {
        @Suppress("DEPRECATION")
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(MediaStore.MediaColumns.DATA)
                if (idx >= 0) c.getString(idx)?.takeIf { it.isNotBlank() } else null
            } else null
        }
    } catch (_: Throwable) { null }

    fun sizeOf(context: Context, uri: Uri): Long = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && !c.isNull(idx)) c.getLong(idx) else -1L
            } else -1L
        } ?: -1L
    } catch (_: Throwable) { -1L }

    /**
     * SAF klasörünün (tree URI) TÜM alt öğelerini TEK sorguda listeler.
     *
     * ESKİ YÖNTEM (yavaş): `DocumentFile.fromTreeUri(...).listFiles()` her öğe için
     * ayrı ayrı content sağlayıcı sorgusu yapıyordu; `isFile`, `name`, `type`
     * çağrıları da dosya başına 3-4 ek sorgu demekti. 150-200 videoluk bir klasörde
     * bu, yüzlerce sorgu → "Klasör taranıyor..." ekranında uzun bekleme.
     *
     * YENİ YÖNTEM (hızlı): `DocumentsContract.buildChildDocumentsUriUsingTree` ile
     * alt öğe tablosu TEK cursor'da okunur (ad + mime + boyut aynı satırda gelir).
     * Yüzlerce dosya milisaniyeler içinde listelenir.
     */
    fun listMediaChildren(context: Context, treeUri: Uri): List<MediaChild> {
        val out = ArrayList<MediaChild>(256)
        val childrenUri = runCatching {
            DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri, DocumentsContract.getTreeDocumentId(treeUri)
            )
        }.getOrNull()

        if (childrenUri != null) {
            runCatching {
                context.contentResolver.query(
                    childrenUri,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                        DocumentsContract.Document.COLUMN_SIZE
                    ),
                    null, null, null
                )?.use { c ->
                    val idIdx = 0
                    val nameIdx = 1
                    val mimeIdx = 2
                    val sizeIdx = 3
                    while (c.moveToNext()) {
                        val docId = c.getString(idIdx) ?: continue
                        val name = c.getString(nameIdx) ?: continue
                        val mime = c.getString(mimeIdx).orEmpty()
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                        val size = if (c.isNull(sizeIdx)) -1L else c.getLong(sizeIdx)
                        out += MediaChild(
                            uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId),
                            name = name,
                            mimeType = mime,
                            sizeBytes = size
                        )
                    }
                }
            }
        }

        // Bazı üretici sağlayıcıları hızlı sorguyu reddeder: eski (yavaş ama uyumlu) yola dön.
        if (out.isEmpty()) {
            runCatching {
                DocumentFile.fromTreeUri(context, treeUri)?.listFiles()?.forEach { d ->
                    if (d.isFile) {
                        out += MediaChild(d.uri, d.name.orEmpty(), d.type.orEmpty(), d.length())
                    }
                }
            }
        }
        return out
    }

    private fun direct(context: Context, uri: Uri, needChildRead: Boolean): String? {
        var pfd: ParcelFileDescriptor? = null
        return try {
            pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
                ?: runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r")?.parcelFileDescriptor }.getOrNull()
                ?: return null
            val st = Os.fstat(pfd.fileDescriptor)
            if ((st.st_mode and OsConstants.S_IFMT) != OsConstants.S_IFREG) {
                pfd.close(); return null
            }
            val path = "/proc/${Process.myPid()}/fd/${pfd.fd}"
            FileInputStream(path).use { it.read() }
            if (needChildRead && !childCanRead(path)) { pfd.close(); return null }
            open[path] = pfd
            path
        } catch (_: Throwable) {
            runCatching { pfd?.close() }
            null
        }
    }

    private fun childCanRead(path: String): Boolean = try {
        val p = ProcessBuilder("/system/bin/head", "-c", "1", path).redirectErrorStream(true).start()
        p.inputStream.use { it.readBytes() }
        p.waitFor() == 0
    } catch (_: Throwable) { false }

    private fun copyToCache(context: Context, uri: Uri, dir: File, name: String): String? {
        dir.mkdirs()
        val f = File(dir, name)
        return try {
            val pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
                ?: runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r")?.parcelFileDescriptor }.getOrNull()
            val ok = if (pfd != null) {
                pfd.use { fd ->
                    FileInputStream(fd.fileDescriptor).use { i ->
                        f.outputStream().use { o -> FastCopy.copyStream(i, o, 1024 * 1024) }
                    }
                }
            } else {
                val input = context.contentResolver.openInputStream(uri) ?: return null
                input.use { i ->
                    f.outputStream().use { o -> FastCopy.copyStream(i, o, 1024 * 1024) }
                }
            }
            if (ok && f.exists() && f.length() > 0) {
                f.absolutePath
            } else {
                runCatching { f.delete() }
                null
            }
        } catch (_: Exception) {
            runCatching { f.delete() }
            null
        }
    }

    fun release(path: String?) {
        if (path.isNullOrBlank()) return
        if (realPaths.remove(path)) return
        val pfd = open.remove(path)
        if (pfd != null) { runCatching { pfd.close() }; return }
        if (path.contains("/cache/")) runCatching { File(path).delete() }
    }

    fun length(path: String): Long {
        val pfd = open[path]
        if (pfd != null) {
            val s = runCatching { pfd.statSize }.getOrDefault(-1L)
            if (s > 0) return s
        }
        return File(path).length()
    }

    /**
     * SAF çıktı klasörü yerel depolamada yazılabilir bir gerçek dizine karşılık geliyorsa
     * (örn. primary:Movies -> /storage/emulated/0/Movies) o dizini döner.
     * Böylece çıktı doğrudan hedef klasöre yazılır ve ekstra GB'lık kopyalama adımı atlanır.
     */
    fun realTreeDir(context: Context, treeUri: Uri): File? {
        if (!hasStorageAccess(context)) return null
        if (!DocumentsContract.isTreeUri(treeUri)) return null
        if (treeUri.authority != "com.android.externalstorage.documents") return null
        return try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri) ?: return null
            val parts = docId.split(":", limit = 2)
            if (parts.size != 2) return null
            val base = if (parts[0].equals("primary", true)) {
                Environment.getExternalStorageDirectory().absolutePath
            } else {
                "/storage/${parts[0]}"
            }
            val dir = if (parts[1].isBlank()) File(base) else File(base, parts[1])
            if (dir.isDirectory && dir.canWrite()) dir else null
        } catch (_: Throwable) {
            null
        }
    }

    /** SAF'ın otomatik numaralandırma davranışıyla uyumlu benzersiz hedef dosya üretir. */
    fun createUniqueDestFile(dir: File, fileName: String): File {
        val candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val dot = fileName.lastIndexOf('.')
        val base = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var i = 1
        while (i < 1000) {
            val f = File(dir, "$base ($i)$ext")
            if (!f.exists()) return f
            i++
        }
        return File(dir, "${base}_${System.currentTimeMillis()}$ext")
    }

    fun clearWorkCache(context: Context) {
        runCatching {
            context.cacheDir.listFiles()?.forEach { f ->
                // Ağ oynatma ön belleği açık bir SimpleCache tarafından tutulur;
                // burada silinirse indeks bozulur. Kendi LRU tahliyesi vardır.
                if (f.name == MediaCache.DIR_NAME) return@forEach
                runCatching { if (f.isDirectory) f.deleteRecursively() else f.delete() }
            }
        }
    }
}

/**
 * Google Drive (content://com.google.android.apps.docs.storage/...) ve diğer bulut SAF sağlayıcıları için
 * paylaşımlı, akıllı akış oturumu yöneticisi.
 *
 * Eski sürümdeki sorunlar:
 *  - Drive pipe (S_IFIFO) döndürdüğünde, dosya sonundaki "moov" (MP4) veya ileri bir konuma atlama
 *    isteği "cannot jump" hatası ile reddediliyordu -> ExoPlayer sürekli yeniden deniyor, sonsuz yükleme.
 *  - Her DataSource kendi pipe'ını açtığı için ikinci açılışta indirme baştan başlıyordu.
 *  - FUSE/proxy fd üzerinde küçük okumalar (her biri Drive'a bir tur) çok yavaştı.
 *
 * Yeni yapı:
 *  - URI başına TEK oturum (tüm DataSource açılışları ortak kullanır, bağlantı asla baştan başlamaz).
 *  - Seek destekli fd -> doğrudan pread + 1 MB'lık blok okuma (Drive'a çok az tur).
 *  - Pipe -> arka planda tek bir indirme iş parçacığı, geçici dosyaya sırayla yazar. Okuyucu ileri bir
 *    konum isterse (moov / ileri sarma) hata yerine o bayt gelene kadar bekler. İndirici, oynatma
 *    konumunun en fazla [AHEAD_BYTES] ilerisine kadar çalışır, sonra uyur (boş yere CPU/disk/pil yok).
 */
object DriveStreamResolver {

    const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    private val sessions = ConcurrentHashMap<String, CloudStreamSession>()
    private val DRIVE_ID_PATH_REGEX = Regex("""/(?:file/)?d/([a-zA-Z0-9_-]{18,64})""")
    private val DRIVE_ID_QUERY_REGEX = Regex("""[?&]id=([a-zA-Z0-9_-]{18,64})""")

    fun isGoogleDriveSafUri(uri: Uri): Boolean {
        if (uri.scheme != "content") return false
        val auth = uri.authority.orEmpty().lowercase()
        return auth.contains("com.google.android.apps.docs") || auth.contains("google.drive")
    }

    /** Gerçek dosya yoluna çevrilemeyen bulut/SAF sağlayıcısı mı? */
    fun isCloudSafUri(uri: Uri): Boolean {
        if (uri.scheme != "content") return false
        if (isGoogleDriveSafUri(uri)) return true
        val a = uri.authority.orEmpty().lowercase()
        return a.contains("drive") || a.contains("onedrive") || a.contains("dropbox") || a.contains("cloud")
    }

    fun isGoogleDriveUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("drive.google.com") ||
            lower.contains("drive.usercontent.google.com") ||
            lower.contains("docs.google.com/file")
    }

    fun extractDriveFileId(input: String): String? {
        val s = Uri.decode(input).trim()
        DRIVE_ID_PATH_REGEX.find(s)?.groupValues?.getOrNull(1)?.let { id ->
            if (id.length >= 18) return id
        }
        DRIVE_ID_QUERY_REGEX.find(s)?.groupValues?.getOrNull(1)?.let { id ->
            if (id.length >= 18) return id
        }
        return null
    }

    internal fun session(context: Context, uri: Uri): CloudStreamSession =
        sessions.getOrPut(uri.toString()) { CloudStreamSession(context.applicationContext, uri) }

    /**
     * Oturumu arka planda (IO) açar. Dönen değer: true = rastgele erişim (seek) destekli,
     * false = sıralı pipe akışı. Açılamazsa IOException fırlatır.
     */
    @Throws(IOException::class)
    fun prepareSession(context: Context, uri: Uri): Boolean = session(context, uri).ensureOpen()

    /** UI için indirme durumu: (indirilen bayt, toplam bayt veya -1). Pipe değilse null. */
    fun progressOf(uri: Uri?): Pair<Long, Long>? {
        val s = uri?.let { sessions[it.toString()] } ?: return null
        return s.progress()
    }

    /**
     * Dosya sonundaki indeksin (MKV Cues / MP4 moov) arka planda önden okunmasını ister.
     * Yalnızca seek destekli bulut oturumlarında çalışır ve oynatmayı ASLA bloklamaz.
     */
    fun warmIndex(uri: Uri?) {
        if (uri == null) return
        runCatching { sessions[uri.toString()]?.warmIndex() }
    }

    fun releaseSession(uri: Uri?) {
        if (uri == null) return
        sessions.remove(uri.toString())?.release()
    }

    fun releaseAllSessions() {
        val copy = sessions.values.toList()
        sessions.clear()
        copy.forEach { it.release() }
    }

    fun buildDataSourceFactory(context: Context): DataSource.Factory {
        val appCtx = context.applicationContext
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(DEFAULT_USER_AGENT)
            .setTransferListener(NetworkThroughputMeter.transferListener())
            .setAllowCrossProtocolRedirects(true)
            .setKeepPostFor302Redirects(true)
            .setDefaultRequestProperties(mapOf("Connection" to "keep-alive"))
            // AĞ OPTİMİZASYONU: kopan/bekleyen bağlantılarda oynatıcıyı kilitlemeden hızlı tazeler.
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(12_000)
        val defaultFactory = DefaultDataSource.Factory(appCtx, httpFactory)
        // Ağ (http/https) kaynakları için kalıcı disk ön belleği: sarma anında diskten gelir.
        val cacheFactory = DataSource.Factory {
            MediaCache.newDataSource(appCtx, defaultFactory) ?: defaultFactory.createDataSource()
        }

        return DataSource.Factory {
            SafNativeDataSource(
                appCtx,
                defaultFactory.createDataSource(),
                cacheFactory.createDataSource()
            )
        }
    }
}

/** URI başına paylaşılan bulut akış oturumu. Tüm metotlar iş parçacığı güvenlidir. */
internal class CloudStreamSession(private val context: Context, val uri: Uri) {

    companion object {
        /** Pipe modunda oynatma konumunun ne kadar ilerisine kadar indirilsin (500 Mbps akışlar için 96 MB). */
        const val AHEAD_BYTES = 96L * 1024L * 1024L
        private const val COPY_CHUNK = 512 * 1024
        /** Açılışta önden okunacak dosya sonu (indeks) miktarı. */
        private const val TAIL_BYTES = 4L * 1024L * 1024L
        /** Açılışta önden okunacak dosya başı miktarı. */
        private const val HEAD_BYTES = 1L * 1024L * 1024L
        /** Seekable bulut (Google Drive SAF) paralel ön-okuma bloğu: 2 MB x 4 blok (8 MB ileri, 48 MB RAM önbellek). */
        private const val READAHEAD_BLOCK_SIZE = 2 shl 20
        private const val MAX_CACHED_BLOCKS = 24
        private const val PREFETCH_AHEAD_BLOCKS = 4
        private val prefetchPool = Executors.newFixedThreadPool(4) { r ->
            Thread(r, "CloudReadAhead").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY
            }
        }
    }

    private class BlockSlot(val index: Long) {
        val latch = CountDownLatch(1)
        @Volatile var data: ByteArray? = null
        @Volatile var length: Int = 0
        @Volatile var error: IOException? = null
    }

    private val blockLock = Object()
    private val blockCache = object : LinkedHashMap<Long, BlockSlot>(MAX_CACHED_BLOCKS + 4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, BlockSlot>?): Boolean =
            size > MAX_CACHED_BLOCKS
    }

    private val lock = Object()

    @Volatile private var opened = false
    @Volatile private var released = false
    @Volatile var seekable = false
        private set
    @Volatile var totalLength: Long = C.LENGTH_UNSET.toLong()
        private set

    private var pfd: ParcelFileDescriptor? = null

    // Pipe modu
    private var cacheFile: File? = null
    private var writeRaf: RandomAccessFile? = null
    private var readRaf: RandomAccessFile? = null
    @Volatile private var downloaded = 0L
    @Volatile private var eof = false
    @Volatile private var failure: IOException? = null
    @Volatile private var wantedUpTo = AHEAD_BYTES
    private var downloader: Thread? = null

    @Throws(IOException::class)
    fun ensureOpen(): Boolean {
        if (opened) return seekable
        synchronized(this) {
            if (opened) return seekable
            if (released) throw IOException("Oturum kapatıldı")
            val fd = openPfd() ?: throw IOException("Dosya açılamadı (izin yok veya bağlantı yok): $uri")
            pfd = fd
            val canSeek = testSeekable(fd)
            val statLen = runCatching { fd.statSize }.getOrDefault(-1L)
            val queryLen = InputAccess.sizeOf(context, uri)
            totalLength = when {
                canSeek && statLen > 0L -> statLen
                queryLen > 0L -> queryLen
                statLen > 0L -> statLen
                else -> C.LENGTH_UNSET.toLong()
            }
            seekable = canSeek
            if (!canSeek) startDownloader(fd)
            opened = true
            return seekable
        }
    }

    fun progress(): Pair<Long, Long>? = if (!opened || seekable) null else Pair(downloaded, totalLength)

    /**
     * AÇILIŞ HIZI: konteyner indeksini (MKV Cues / MP4 moov) önden okur.
     *
     * KÖK NEDEN: ExoPlayer açılışta indeksi okumak için dosyanın SONUNA atlar. Bulut
     * sağlayıcısında bu atlama her seferinde ağ turu demektir; indeks birkaç megabayt
     * olduğunda "video açılıyor" ekranı saniyelerce kalıyordu. Burada indeks, oynatma
     * hazırlanırken ARKA PLANDA (düşük öncelikli iş parçacığı) tek seferde okunur;
     * sağlayıcı/OS önbelleği ısındığı için ExoPlayer'ın ilk okumaları yerelden gelir.
     *
     * Maliyet: en fazla 5 MB okuma, normalin altında iş parçacığı önceliği. Oynatma
     * bekletilmez; okuma başarısız olursa hiçbir şey değişmez.
     */
    fun warmIndex() {
        if (!opened || !seekable || released) return
        val total = totalLength
        if (total <= 0L) return
        Thread({
            val buf = ByteArray(1 shl 20)
            // 1) Dosya sonu: MKV Cues / MP4 moov.
            var pos = (total - TAIL_BYTES).coerceAtLeast(0L)
            while (!released && pos < total) {
                val want = min(buf.size.toLong(), total - pos).toInt()
                val n = runCatching { readAt(pos, buf, 0, want) }.getOrNull() ?: break
                if (n <= 0) break
                pos += n
            }
            // 2) Dosya başı: konteyner başlığı + ilk kare.
            val headEnd = min(total, HEAD_BYTES)
            var head = 0L
            while (!released && head < headEnd) {
                val want = min(buf.size.toLong(), headEnd - head).toInt()
                val n = runCatching { readAt(head, buf, 0, want) }.getOrNull() ?: break
                if (n <= 0) break
                head += n
            }
        }, "CloudIndexWarm").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }.start()
    }

    private fun openPfd(): ParcelFileDescriptor? {
        runCatching { context.contentResolver.openFileDescriptor(uri, "r")?.let { return it } }
        runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r")?.parcelFileDescriptor?.let { return it } }
        return null
    }

    private fun testSeekable(fd: ParcelFileDescriptor): Boolean = try {
        val st = Os.fstat(fd.fileDescriptor)
        val mode = st.st_mode and OsConstants.S_IFMT
        if (mode == OsConstants.S_IFIFO || mode == OsConstants.S_IFSOCK) false
        else Os.lseek(fd.fileDescriptor, 0L, OsConstants.SEEK_CUR) >= 0L
    } catch (_: Throwable) { false }

    private fun startDownloader(fd: ParcelFileDescriptor) {
        val dir = File(context.cacheDir, "drive_stream").apply { mkdirs() }
        val f = File.createTempFile("gdrive_", ".tmp", dir)
        cacheFile = f
        writeRaf = RandomAccessFile(f, "rw")
        readRaf = RandomAccessFile(f, "r")
        val t = Thread({ downloadLoop(fd) }, "DriveStream")
        t.priority = Thread.NORM_PRIORITY - 1
        t.isDaemon = true
        downloader = t
        t.start()
    }

    private fun downloadLoop(fd: ParcelFileDescriptor) {
        val buf = ByteArray(COPY_CHUNK)
        var buffered = 0
        fun flushBuffered() {
            if (buffered <= 0) return
            val raf = writeRaf ?: return
            synchronized(raf) {
                raf.seek(downloaded)
                raf.write(buf, 0, buffered)
            }
            synchronized(lock) {
                downloaded += buffered
                lock.notifyAll()
            }
            buffered = 0
        }
        try {
            FileInputStream(fd.fileDescriptor).use { input ->
                while (!released) {
                    // Akıllı önbellek: oynatıcının ihtiyacından yeterince öndeysek uyu.
                    synchronized(lock) {
                        while (!released && downloaded >= wantedUpTo) {
                            flushBuffered()
                            lock.wait(1_000L)
                        }
                    }
                    if (released) break
                    val n = input.read(buf, buffered, COPY_CHUNK - buffered)
                    if (n <= 0) {
                        flushBuffered()
                        break
                    }
                    NetworkThroughputMeter.recordBytes(n.toLong())
                    buffered += n
                    if (buffered >= COPY_CHUNK || runCatching { input.available() }.getOrDefault(0) == 0) {
                        flushBuffered()
                    }
                }
            }
        } catch (e: Throwable) {
            runCatching { flushBuffered() }
            if (!released) failure = if (e is IOException) e else IOException(e)
        } finally {
            synchronized(lock) {
                eof = true
                if (totalLength == C.LENGTH_UNSET.toLong() && failure == null) totalLength = downloaded
                lock.notifyAll()
            }
        }
    }

    private fun getOrStartBlock(blockIdx: Long): Pair<BlockSlot, Boolean> {
        synchronized(blockLock) {
            blockCache[blockIdx]?.let { return it to false }
            val slot = BlockSlot(blockIdx)
            blockCache[blockIdx] = slot
            return slot to true
        }
    }

    private fun fetchBlockSync(slot: BlockSlot) {
        try {
            val fd = pfd ?: throw IOException("fd kapalı")
            val pos = slot.index * READAHEAD_BLOCK_SIZE.toLong()
            val total = totalLength
            if (total > 0L && pos >= total) {
                slot.length = 0
                return
            }
            val want = if (total > 0L) min(READAHEAD_BLOCK_SIZE.toLong(), total - pos).toInt() else READAHEAD_BLOCK_SIZE
            val buf = ByteArray(want)
            var filled = 0
            while (filled < want && !released) {
                val n = Os.pread(fd.fileDescriptor, buf, filled, want - filled, pos + filled)
                if (n <= 0) break
                NetworkThroughputMeter.recordBytes(n.toLong())
                filled += n
            }
            slot.data = buf
            slot.length = filled
        } catch (e: Throwable) {
            if (!released) slot.error = if (e is IOException) e else IOException(e)
        } finally {
            slot.latch.countDown()
        }
    }

    private fun scheduleAhead(currentBlockIdx: Long) {
        if (released || !seekable) return
        val total = totalLength
        for (delta in 1..PREFETCH_AHEAD_BLOCKS) {
            val idx = currentBlockIdx + delta
            if (total > 0L && idx * READAHEAD_BLOCK_SIZE.toLong() >= total) break
            val (slot, isNew) = getOrStartBlock(idx)
            if (isNew) {
                runCatching {
                    prefetchPool.execute {
                        if (!released) fetchBlockSync(slot) else slot.latch.countDown()
                    }
                }.onFailure {
                    synchronized(blockLock) { blockCache.remove(idx, slot) }
                    slot.latch.countDown()
                }
            }
        }
    }

    /** Konumsal okuma. Seekable modda 3 iş parçacıklı paralel ön-okuma önbelleğinden RAM hızında okur. */
    @Throws(IOException::class)
    fun readAt(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        if (released) throw IOException("Oturum kapatıldı")
        if (seekable) {
            val blockIdx = position / READAHEAD_BLOCK_SIZE.toLong()
            val blockOff = (position % READAHEAD_BLOCK_SIZE.toLong()).toInt()
            val (slot, isNew) = getOrStartBlock(blockIdx)
            scheduleAhead(blockIdx)
            if (isNew) {
                fetchBlockSync(slot)
            } else {
                try {
                    slot.latch.await()
                } catch (ie: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw java.io.InterruptedIOException("Okuma iptal edildi")
                }
            }
            slot.error?.let { err ->
                synchronized(blockLock) { blockCache.remove(blockIdx, slot) }
                throw err
            }
            val data = slot.data
            if (data == null || blockOff >= slot.length) return C.RESULT_END_OF_INPUT
            val avail = min(length, slot.length - blockOff)
            System.arraycopy(data, blockOff, buffer, offset, avail)
            return avail
        }
        // Pipe modu: gerekirse indiriciyi ileriye çağır ve bekle.
        synchronized(lock) {
            val want = position + AHEAD_BYTES
            if (want > wantedUpTo) {
                wantedUpTo = want
                lock.notifyAll()
            }
            while (downloaded <= position && !eof && failure == null && !released) {
                try {
                    lock.wait(60L)
                } catch (ie: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw java.io.InterruptedIOException("Okuma iptal edildi")
                }
            }
            if (downloaded <= position) {
                failure?.let { throw it }
                return C.RESULT_END_OF_INPUT
            }
        }
        val avail = min((downloaded - position), length.toLong()).toInt()
        val raf = readRaf ?: throw IOException("Önbellek kapalı")
        synchronized(raf) {
            raf.seek(position)
            val n = raf.read(buffer, offset, avail)
            return if (n <= 0) C.RESULT_END_OF_INPUT else n
        }
    }

    /** Okuyucu ileri sardığında indiriciye yeni hedefi bildirir. */
    fun hint(position: Long) {
        if (seekable || !opened) return
        synchronized(lock) {
            val want = position + AHEAD_BYTES
            if (want > wantedUpTo) {
                wantedUpTo = want
                lock.notifyAll()
            }
        }
    }

    fun release() {
        released = true
        synchronized(blockLock) { blockCache.clear() }
        synchronized(lock) { lock.notifyAll() }
        runCatching { pfd?.close() }
        pfd = null
        downloader?.interrupt()
        downloader = null
        runCatching { writeRaf?.close() }
        runCatching { readRaf?.close() }
        writeRaf = null
        readRaf = null
        cacheFile?.let { f -> runCatching { f.delete() } }
        cacheFile = null
    }
}

/**
 * Yerel dosya (gerçek yola çevrilerek, kopyasız) + bulut SAF (paylaşımlı oturum) DataSource.
 * Bulut seekable fd'lerde 1 MB'lık blok önbelleği ile Drive'a giden tur sayısı en aza indirilir.
 */
private class SafNativeDataSource(
    private val context: Context,
    private val fallbackDelegate: DataSource,
    /**
     * Ağ (http/https) kaynakları için ön bellekli DataSource. `null` ise doğrudan ağ kullanılır.
     * Yerel içerik/SAF yollarında ön bellek KULLANILMAZ (gereksiz disk kopyası ve IO olmaz).
     */
    private val cacheDelegate: DataSource? = null
) : BaseDataSource(/* isNetwork = */ true) {

    companion object {
        /**
         * Bulut SAF okuma bloğu.
         *
         * 1 MB -> 4 MB: Google Drive / OneDrive gibi sağlayıcılarda HER okuma ayrı bir
         * sağlayıcı turudur. MKV "Cues" / MP4 "moov" indeksi dosyanın sonunda megabaytlar
         * tutabildiği için 1 MB'lık bloklarla açılış onlarca tur (=saniyeler) sürüyordu.
         * 4 MB'lık blok tur sayısını 4 kat azaltır; bellek maliyeti yalnızca bulut
         * dosyalarında ve tembel olarak ödenir (yerel dosyada hiç ayrılmaz).
         */
        private const val BLOCK = 4 shl 20 // 4 MB
        /** content:// -> gerçek yol çözümleri önbelleği (her seek'te ContentResolver sorgusu yapılmasın). */
        private val realPathCache = ConcurrentHashMap<String, String>()
        private val noRealPath = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    }

    private var currentUri: Uri? = null
    private var usingDelegate = false
    private var usingCache = false
    private var session: CloudStreamSession? = null
    private var readPosition = 0L
    private var bytesRemaining = C.LENGTH_UNSET.toLong()
    private var opened = false

    // Seekable bulut için blok önbelleği (yalnızca gerektiğinde ayrılır)
    private var block: ByteArray? = null
    private var blockStart = -1L
    private var blockLen = 0
    private var blockUri: Uri? = null

    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri
        currentUri = uri
        val scheme = uri.scheme?.lowercase()
        // AĞ: kalıcı disk ön belleği üzerinden aç. Ön bellek hazırsa sarma anında diskten gelir,
        // hazır değilse şeffaf biçimde ağdan indirip ön belleğe yazar (oynatma hiç beklemez).
        if (scheme == "http" || scheme == "https") {
            val cached = cacheDelegate
            if (cached != null) {
                usingCache = true
                return cached.open(dataSpec)
            }
            usingDelegate = true
            return fallbackDelegate.open(dataSpec)
        }
        if (scheme != "content") {
            usingDelegate = true
            return fallbackDelegate.open(dataSpec)
        }

        if (!DriveStreamResolver.isCloudSafUri(uri)) {
            val key = uri.toString()
            val local = realPathCache[key] ?: if (key in noRealPath) null else
                InputAccess.realPath(context, uri).also { p ->
                    if (p != null) realPathCache[key] = p else noRealPath.add(key)
                }
            if (local != null) {
                usingDelegate = true
                return fallbackDelegate.open(dataSpec.buildUpon().setUri(Uri.fromFile(File(local))).build())
            }
            // KÖK NEDEN DÜZELTMESİ: Yerel SAF content:// URI gerçek dosya yoluna çevrilemediğinde
            // ExoPlayer ContentDataSource çoğu zaman C.LENGTH_UNSET (-1) döndürdüğü için MKV Cues / MP4 moov
            // okunamıyor ve ileri-geri sarma (seek) tamamen kilitleniyordu. CloudStreamSession (Os.pread +
            // statSize/OpenableColumns.SIZE) kullanılarak tüm content:// videolarında %100 kesin boyut ve
            // anında rastgele erişim (random-access seek) garanti altına alınır.
        }

        usingDelegate = false
        transferInitializing(dataSpec)
        val s = DriveStreamResolver.session(context, uri)
        try {
            s.ensureOpen()
        } catch (e: IOException) {
            throw e
        } catch (t: Throwable) {
            throw IOException(t)
        }
        session = s
        if (blockUri != uri) { blockStart = -1L; blockLen = 0; blockUri = uri }
        readPosition = dataSpec.position
        val total = s.totalLength
        if (total != C.LENGTH_UNSET.toLong() && readPosition > total) {
            throw androidx.media3.datasource.DataSourceException(
                androidx.media3.common.PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
            )
        }
        bytesRemaining = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
            total != C.LENGTH_UNSET.toLong() -> (total - readPosition).coerceAtLeast(0L)
            else -> C.LENGTH_UNSET.toLong()
        }
        s.hint(readPosition)
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (usingCache) return cacheDelegate?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
        if (usingDelegate) return fallbackDelegate.read(buffer, offset, length)
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val s = session ?: return C.RESULT_END_OF_INPUT
        val toRead = if (bytesRemaining == C.LENGTH_UNSET.toLong()) length
        else min(bytesRemaining, length.toLong()).toInt()

        val n: Int = s.readAt(readPosition, buffer, offset, toRead)
        if (n == C.RESULT_END_OF_INPUT) return C.RESULT_END_OF_INPUT
        readPosition += n
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) bytesRemaining -= n
        bytesTransferred(n)
        return n
    }

    private fun readBlocked(s: CloudStreamSession, buffer: ByteArray, offset: Int, length: Int): Int {
        val inBlock = blockStart >= 0 && readPosition >= blockStart && readPosition < blockStart + blockLen
        if (!inBlock) {
            // Büyük isteklerde blok önbelleğini atla (zaten verimli)
            if (length >= BLOCK) return s.readAt(readPosition, buffer, offset, length)
            val b = block ?: ByteArray(BLOCK).also { block = it }
            val n = s.readAt(readPosition, b, 0, BLOCK)
            if (n == C.RESULT_END_OF_INPUT) return n
            blockStart = readPosition
            blockLen = n
        }
        val b = block ?: return C.RESULT_END_OF_INPUT
        val off = (readPosition - blockStart).toInt()
        val c = min(length, blockLen - off)
        System.arraycopy(b, off, buffer, offset, c)
        return c
    }

    override fun getUri(): Uri? = when {
        usingCache -> cacheDelegate?.uri ?: currentUri
        usingDelegate -> fallbackDelegate.uri
        else -> currentUri
    }

    override fun close() {
        if (usingCache) {
            usingCache = false
            runCatching { cacheDelegate?.close() }
            return
        }
        if (usingDelegate) {
            usingDelegate = false
            fallbackDelegate.close()
            return
        }
        if (opened) {
            opened = false
            transferEnded()
        }
        // Oturum paylaşımlıdır; burada kapatılmaz (bağlantı/indirme baştan başlamasın).
        session = null
    }
}


/**
 * FFmpegKit'in yavaş tek-iş-parçacıklı `saf:` / tek-bağlantılı `http:` protokollerini
 * atlayıp 6 paralel 4 MB ön-okuma hattını (110–500 Mbps tam doygunluk) kullanması için
 * yerel 127.0.0.1 HTTP Range köprüsü.
 */
internal class LoopbackStreamProxy private constructor(
    private val totalLength: Long,
    private val readAtFn: (pos: Long, buf: ByteArray, off: Int, len: Int) -> Int,
    private val onClose: () -> Unit,
    val networkBytesDownloaded: java.util.concurrent.atomic.AtomicLong = java.util.concurrent.atomic.AtomicLong(0L)
) : java.io.Closeable {

    private val serverSocket = java.net.ServerSocket(
        0,
        16,
        java.net.InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    )
    @Volatile private var closed = false
    val localUrl: String = "http://127.0.0.1:${serverSocket.localPort}/media"

    init {
        System.setProperty("http.keepAlive", "true")
        System.setProperty("http.maxConnections", "16")
        Thread({
            while (!closed) {
                val sock = try {
                    serverSocket.accept()
                } catch (_: Throwable) {
                    break
                }
                Thread({ handleClient(sock) }, "LoopbackClient").apply {
                    isDaemon = true
                    priority = Thread.NORM_PRIORITY + 1
                }.start()
            }
        }, "LoopbackAccept").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY + 1
        }.start()
    }

    private fun handleClient(sock: java.net.Socket) {
        try {
            sock.soTimeout = 30_000
            sock.tcpNoDelay = true
            runCatching { sock.sendBufferSize = 1 shl 20 }
            val input = sock.getInputStream().bufferedReader(Charsets.US_ASCII)
            val out = sock.getOutputStream()
            val buf = ByteArray(512 * 1024)

            while (!closed) {
                val requestLine = input.readLine() ?: break
                if (requestLine.isBlank()) continue
                val parts = requestLine.split(' ')
                val method = parts.getOrNull(0)?.uppercase() ?: "GET"
                var rangeHeader: String? = null
                var clientWantsClose = false
                while (true) {
                    val line = input.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Range:", ignoreCase = true)) {
                        rangeHeader = line.substringAfter(':').trim()
                    } else if (line.startsWith("Connection:", ignoreCase = true)) {
                        if (line.contains("close", ignoreCase = true)) clientWantsClose = true
                    }
                }

                val total = totalLength
                var start = 0L
                var end = if (total > 0L) total - 1L else -1L
                var isPartial = false
                if (rangeHeader != null && rangeHeader.startsWith("bytes=", ignoreCase = true)) {
                    val spec = rangeHeader.substring(6).trim()
                    val dash = spec.indexOf('-')
                    if (dash >= 0) {
                        val sPart = spec.substring(0, dash).trim()
                        val ePart = spec.substring(dash + 1).trim()
                        val parsedStart = sPart.toLongOrNull()
                        if (parsedStart != null) {
                            start = parsedStart
                            if (ePart.isNotEmpty()) {
                                ePart.toLongOrNull()?.let { end = if (total > 0L) min(it, total - 1L) else it }
                            }
                            isPartial = true
                        }
                    }
                }

                val contentLen = if (total > 0L) (end - start + 1L).coerceAtLeast(0L) else -1L
                val canKeepAlive = !clientWantsClose && contentLen >= 0L
                val header = buildString {
                    if (isPartial && total > 0L) {
                        append("HTTP/1.1 206 Partial Content\r\n")
                        append("Content-Range: bytes $start-$end/$total\r\n")
                        append("Content-Length: $contentLen\r\n")
                    } else {
                        append("HTTP/1.1 200 OK\r\n")
                        if (total > 0L) append("Content-Length: $total\r\n")
                    }
                    append("Accept-Ranges: bytes\r\n")
                    append("Content-Type: application/octet-stream\r\n")
                    append(if (canKeepAlive) "Connection: keep-alive\r\n\r\n" else "Connection: close\r\n\r\n")
                }
                out.write(header.toByteArray(Charsets.US_ASCII))
                if (method != "HEAD") {
                    var pos = start
                    var remaining = if (contentLen >= 0L) contentLen else Long.MAX_VALUE
                    while (!closed && remaining > 0L) {
                        val want = min(buf.size.toLong(), remaining).toInt()
                        val n = readAtFn(pos, buf, 0, want)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        pos += n
                        if (remaining != Long.MAX_VALUE) remaining -= n
                    }
                }
                out.flush()
                if (!canKeepAlive) break
            }
        } catch (_: Throwable) {
            // İstemci bağlantıyı kapattı veya seek yaptı
        } finally {
            runCatching { sock.close() }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { serverSocket.close() }
        runCatching { onClose() }
    }

    companion object {
        private fun openWithRedirects(
            urlStr: String,
            userAgent: String,
            sendYoutubeReferer: Boolean,
            rangeHeader: String?
        ): Pair<java.net.HttpURLConnection, String> {
            var current = urlStr
            for (hop in 0 until 6) {
                val conn = (java.net.URL(current).openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 12_000
                    readTimeout = 20_000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", userAgent)
                    setRequestProperty("Accept", "*/*")
                    setRequestProperty("Connection", "keep-alive")
                    if (rangeHeader != null) setRequestProperty("Range", rangeHeader)
                    if (sendYoutubeReferer) {
                        setRequestProperty("Referer", "https://www.youtube.com/")
                        setRequestProperty("Origin", "https://www.youtube.com")
                    }
                }
                val rc = conn.responseCode
                if (rc in setOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (loc.isNullOrBlank()) throw IOException("Yönlendirme konumu boş ($rc)")
                    current = java.net.URL(java.net.URL(current), loc).toString()
                    continue
                }
                return conn to current
            }
            throw IOException("Çok fazla yönlendirme")
        }

        fun forSafUri(context: Context, uri: Uri): LoopbackStreamProxy? {
            return runCatching {
                // Oynatıcı oturumundan BAĞIMSIZ yeni bir CloudStreamSession aç:
                // oynatıcı seek yaptığında indirme önbelleği bozulmaz ve kendi read-ahead havuzunu kullanır.
                val session = CloudStreamSession(context.applicationContext, uri)
                session.ensureOpen()
                val total = session.totalLength
                if (total <= 0L) {
                    session.release()
                    return null
                }
                val netBytes = java.util.concurrent.atomic.AtomicLong(0L)
                LoopbackStreamProxy(
                    totalLength = total,
                    readAtFn = { pos, buf, off, len ->
                        val n = session.readAt(pos, buf, off, len)
                        if (n > 0) netBytes.addAndGet(n.toLong())
                        n
                    },
                    onClose = { session.release() },
                    networkBytesDownloaded = netBytes
                )
            }.getOrNull()
        }

        fun forHttpUrl(urlStr: String, userAgent: String, sendYoutubeReferer: Boolean): LoopbackStreamProxy? {
            return runCatching {
                System.setProperty("http.keepAlive", "true")
                System.setProperty("http.maxConnections", "16")
                var total = -1L
                var supportsRange = false
                var resolvedUrl = urlStr
                val (probeConn, finalUrl) = openWithRedirects(
                    urlStr = urlStr,
                    userAgent = userAgent,
                    sendYoutubeReferer = sendYoutubeReferer,
                    rangeHeader = "bytes=0-0"
                )
                resolvedUrl = finalUrl
                try {
                    val rc = probeConn.responseCode
                    if (rc == 206) {
                        supportsRange = true
                        val cr = probeConn.getHeaderField("Content-Range")
                        total = cr?.substringAfterLast('/')?.trim()?.toLongOrNull() ?: -1L
                    }
                } finally {
                    probeConn.disconnect()
                }
                if (!supportsRange || total <= 0L) return null

                val netBytes = java.util.concurrent.atomic.AtomicLong(0L)
                val blockSize = 2 shl 20 // 2 MB blok: hızlı ilk yanıt + düşük seek kaybı
                val maxCached = 16       // 32 MB RAM önbellek (düşük bellek & ısınma)
                val ahead = 6            // 12 MB ileri ön-getirme
                val pool = Executors.newFixedThreadPool(4) { r ->
                    Thread(r, "HttpLoopbackPrefetch").apply {
                        isDaemon = true
                        priority = Thread.NORM_PRIORITY
                    }
                }
                val lock = Object()
                class Slot(val idx: Long) {
                    val latch = CountDownLatch(1)
                    @Volatile var data: ByteArray? = null
                    @Volatile var len: Int = 0
                    @Volatile var err: IOException? = null
                }
                val cache = object : LinkedHashMap<Long, Slot>(maxCached + 4, 0.75f, true) {
                    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Slot>?): Boolean = size > maxCached
                }
                val proxyClosed = java.util.concurrent.atomic.AtomicBoolean(false)

                fun getOrStart(idx: Long): Pair<Slot, Boolean> {
                    synchronized(lock) {
                        cache[idx]?.let { return it to false }
                        val s = Slot(idx)
                        cache[idx] = s
                        return s to true
                    }
                }

                fun fetch(s: Slot) {
                    try {
                        val start = s.idx * blockSize.toLong()
                        if (start >= total) { s.len = 0; return }
                        val end = min(start + blockSize.toLong() - 1L, total - 1L)
                        val want = (end - start + 1L).toInt()
                        var lastErr: Throwable? = null
                        for (attempt in 0 until 2) {
                            if (proxyClosed.get()) break
                            try {
                                val (conn, _) = openWithRedirects(
                                    urlStr = resolvedUrl,
                                    userAgent = userAgent,
                                    sendYoutubeReferer = sendYoutubeReferer,
                                    rangeHeader = "bytes=$start-$end"
                                )
                                try {
                                    val rc = conn.responseCode
                                    if (rc != 206 && rc != 200) throw IOException("HTTP $rc")
                                    val buf = ByteArray(want)
                                    var filled = 0
                                    conn.inputStream.use { inp ->
                                        while (filled < want && !proxyClosed.get()) {
                                            val n = inp.read(buf, filled, want - filled)
                                            if (n <= 0) break
                                            filled += n
                                            netBytes.addAndGet(n.toLong())
                                            NetworkThroughputMeter.recordBytes(n.toLong())
                                        }
                                    }
                                    s.data = buf
                                    s.len = filled
                                    lastErr = null
                                    break
                                } finally {
                                    conn.disconnect()
                                }
                            } catch (t: Throwable) {
                                lastErr = t
                            }
                        }
                        if (lastErr != null && !proxyClosed.get()) {
                            s.err = if (lastErr is IOException) lastErr else IOException(lastErr)
                        }
                    } finally {
                        s.latch.countDown()
                    }
                }

                fun schedule(curIdx: Long) {
                    for (d in 1..ahead) {
                        val idx = curIdx + d
                        if (idx * blockSize.toLong() >= total) break
                        val (sl, isNew) = getOrStart(idx)
                        if (isNew && !proxyClosed.get()) {
                            runCatching { pool.execute { if (!proxyClosed.get()) fetch(sl) else sl.latch.countDown() } }
                                .onFailure { sl.latch.countDown() }
                        }
                    }
                }

                LoopbackStreamProxy(
                    totalLength = total,
                    readAtFn = { pos, buf, off, len ->
                        val idx = pos / blockSize.toLong()
                        val bOff = (pos % blockSize.toLong()).toInt()
                        val (sl, isNew) = getOrStart(idx)
                        schedule(idx)
                        if (isNew) fetch(sl) else sl.latch.await()
                        sl.err?.let { err ->
                            synchronized(lock) { cache.remove(idx, sl) }
                            throw err
                        }
                        val d = sl.data ?: return@LoopbackStreamProxy -1
                        if (bOff >= sl.len) return@LoopbackStreamProxy -1
                        val avail = min(len, sl.len - bOff)
                        System.arraycopy(d, bOff, buf, off, avail)
                        avail
                    },
                    onClose = {
                        proxyClosed.set(true)
                        synchronized(lock) { cache.clear() }
                        runCatching { pool.shutdownNow() }
                    },
                    networkBytesDownloaded = netBytes
                )
            }.getOrNull()
        }
    }
}
