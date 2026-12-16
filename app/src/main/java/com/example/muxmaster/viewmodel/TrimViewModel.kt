package com.example.muxmaster.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.arthenica.ffmpegkit.FFmpegKit
import com.example.muxmaster.data.AppPreferences
import com.example.muxmaster.data.FastCopy
import com.example.muxmaster.data.FrameClock
import com.example.muxmaster.data.PerfLab
import com.example.muxmaster.data.InputAccess
import com.example.muxmaster.data.TrackProber
import com.example.muxmaster.model.TimeRange
import com.example.muxmaster.model.VideoFile
import com.example.muxmaster.service.MuxCancelBus
import com.example.muxmaster.service.MuxForegroundService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Video Kırpma (Trim) özelliği için ViewModel.
 *
 * Kırpma tamamen "stream copy" (-c copy) ile yapılır: video/ses/altyazı yeniden
 * encode edilmez, bu yüzden kalite kaybı OLMAZ ve işlem çok hızlıdır. Tek
 * teknik sınırlama (ffmpeg'in doğası gereği): yeniden encode yapılmadığı için
 * başlangıç noktası videonun bir keyframe'ine hizalanmak zorundadır. Bu hizalama,
 * istenen noktadan SONRAKİ ilk keyframe'e (ffprobe ile bulunarak) yapılır, böylece
 * kesim hiçbir zaman kullanıcının istediğinden daha erken başlamaz (bkz. startTrim
 * ve TrackProber.findForwardKeyframeSec).
 */
/** Klasörden seçilen kuyruktaki tek bir video/ses dosyası. */
data class TrimQueueEntry(val uri: Uri, val name: String)

class TrimViewModel(private val app: Application) : AndroidViewModel(app) {

    private val prefs = AppPreferences(app)

    var videoFile by mutableStateOf<VideoFile?>(null)
        private set
    var isLoading by mutableStateOf(false)
        private set
    var loadingMessage by mutableStateOf("")
        private set

    // Kırpma aralığı (videonun kendi zaman çizelgesinde, milisaniye cinsinden)
    var trimStartMs by mutableStateOf(0L)
        private set
    var trimEndMs by mutableStateOf(0L)
        private set

    var outputFolderUri by mutableStateOf<Uri?>(null)
        private set
    var outputFileName by mutableStateOf("output_trim.mkv")
        private set

    var isTrimming by mutableStateOf(false)
        private set
    var trimProgress by mutableStateOf(0)
        private set
    var resultMessage by mutableStateOf<String?>(null)
        private set
    var isSuccess by mutableStateOf(false)
        private set

    // Klasör kuyruğu ("Klasör Seç" -> sonraki videoya geç)
    var folderQueue by mutableStateOf<List<TrimQueueEntry>>(emptyList())
        private set
    var queueIndex by mutableStateOf(-1)
        private set
    var folderName by mutableStateOf("")
        private set
    /** Açık klasörün kimliği: kalınan video numarası bu anahtarla hatırlanır. */
    private var currentFolderKey = ""
    /** Başlangıcı tam istenen kareden başlat (başlangıç–ilk keyframe arası yeniden kodlanır). */
    var preciseCut by mutableStateOf(true)
        private set
    fun updatePreciseCut(v: Boolean) { preciseCut = v }
    private var x264Checked = false
    private var x264Available = false

    // ── BOYUTA GÖRE BÖLME (SPLIT) ───────────────────────────────────────────
    /**
     * Açıkken ana düğme kesmek yerine BÖLER: video, kullanıcının yazdığı boyuta
     * göre (örn. 1.5 GB, 700 MB) parçalara ayrılır.
     *
     * Hazır şablon / sabit seçenek YOKTUR: boyut serbestçe yazılır, parça sayısı
     * dosya boyundan otomatik hesaplanır.
     *
     * Bölme TEK GEÇİŞTE yapılır: dosya bir kez okunur, ffmpeg'in "segment" muxer'ı
     * parçaları anahtar kare sınırlarından yazar. Yeniden kodlama yoktur (kalite
     * kaybı yok). Her parçayı ayrı ayrı "-ss/-t" ile kesmek dosyayı N kez okumak
     * ve her parça için ayrı ffmpeg süreci başlatmak demekti; tek geçiş hem daha
     * hızlı hem de parçalar arasında kopukluk bırakmaz.
     */
    var splitMode by mutableStateOf(false)
        private set

    /** Kullanıcının yazdığı parça boyutu (serbest metin: "1.5", "1,5", "750"). */
    var splitSizeText by mutableStateOf("1.5")
        private set

    /** true: MB, false: GB */
    var splitUnitMb by mutableStateOf(false)
        private set

    fun updateSplitMode(v: Boolean) { if (!isTrimming) splitMode = v }

    /**
     * Bölme gerçekten etkin mi? Çoklu kesim listesi doluyken (MAKAS ile eklenmiş
     * aralıklar varken) bölme devre dışı kalır: iki iş aynı anda çalıştırılmaz.
     */
    val splitActive: Boolean get() = splitMode && !isMultiCut

    fun updateSplitSizeText(t: String) {
        splitSizeText = t.filter { it.isDigit() || it == '.' || it == ',' }.take(7)
    }

    fun updateSplitUnit(useMb: Boolean) { splitUnitMb = useMb }

    /** Kaynak dosyanın gerçek boyu (bayt); önbellekteki kopyadan okunur. */
    val sourceBytes: Long
        get() {
            val path = videoFile?.cachePath ?: return 0L
            if (path.isBlank()) return 0L
            return runCatching { File(path).length() }.getOrDefault(0L)
        }

    /** Yazılan boyutun bayt karşılığı (geçersizse 0). */
    val splitTargetBytes: Long
        get() {
            val v = splitSizeText.replace(',', '.').toDoubleOrNull() ?: return 0L
            if (v <= 0.0) return 0L
            val unit = if (splitUnitMb) 1024.0 * 1024.0 else 1024.0 * 1024.0 * 1024.0
            return (v * unit).toLong()
        }

    /** Hedef boyuta göre parça sayısı: dosya boyu / hedef (yukarı yuvarlanır). */
    val splitPartCount: Int
        get() {
            val total = sourceBytes
            val target = splitTargetBytes
            if (total <= 0L || target <= 0L) return 1
            return ((total + target - 1) / target).toInt().coerceIn(1, MAX_SPLIT_PARTS)
        }

    /** Parça başına yaklaşık süre (ms). */
    val splitPartDurationMs: Long
        get() {
            val dur = videoFile?.durationMs ?: 0L
            val n = splitPartCount
            if (dur <= 0L || n <= 0) return 0L
            return dur / n
        }

    /** Bölme panelindeki özet: "≈ 7 parça · her biri ~1.43 GB · ~18 dk 20 sn". */
    val splitSummary: String
        get() {
            val total = sourceBytes
            val target = splitTargetBytes
            if (total <= 0L) return "Dosya boyu okunamadı."
            if (target <= 0L) return "Geçerli bir boyut yaz (örn. 1.5 GB veya 700 MB)."
            if (target >= total) return "Hedef boyut dosyadan büyük; bölmeye gerek yok."
            val n = splitPartCount
            val eachMb = total.toDouble() / n / (1024.0 * 1024.0)
            val eachText = if (eachMb >= 1024.0)
                String.format(Locale.getDefault(), "%.2f GB", eachMb / 1024.0)
            else
                String.format(Locale.getDefault(), "%.0f MB", eachMb)
            return String.format(
                Locale.getDefault(),
                "≈ %d parça · her biri ~%s · ~%s · kesimler anahtar kareye oturduğu için boyut ±%%10 oynayabilir",
                n, eachText, formatDurationShort(splitPartDurationMs)
            )
        }

    private fun formatDurationShort(ms: Long): String {
        if (ms <= 0L) return "—"
        val totalSec = ms / 1000L
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val sec = totalSec % 60L
        return if (h > 0L) String.format(Locale.US, "%d sa %02d dk", h, m)
        else String.format(Locale.US, "%d dk %02d sn", m, sec)
    }

    // ── ÇOKLU KESİM (MAKAS) ─────────────────────────────────────────────────
    /**
     * Videodan SİLİNECEK aralıklar (milisaniye, videonun kendi zaman çizelgesinde).
     *
     * Liste boşsa klasik "tek aralık" kırpma modu geçerlidir: trimStart..trimEnd
     * arası TUTULUR. Liste doluysa "çoklu kesim" modu geçerlidir: bu aralıklar
     * videodan çıkarılır, kalan parçalar sırayla birleştirilir.
     */
    var cutRanges by mutableStateOf<List<TimeRange>>(emptyList())
        private set

    /** URI -> ffprobe sonucu. Aynı dosyaya dönüldüğünde yeniden analiz edilmez (anında açılır). */
    private val probeCache = java.util.concurrent.ConcurrentHashMap<String, TrackProber.ProbeResult>()

    val isMultiCut: Boolean get() = cutRanges.isNotEmpty()

    /** Çoklu kesim modunda videoda KALACAK parçalar (kesim aralıklarının tersi). */
    fun keepSegments(): List<TimeRange> {
        val dur = videoFile?.durationMs ?: 0L
        if (dur <= 0L) return emptyList()
        val merged = mergedCutRanges(dur)
        val out = mutableListOf<TimeRange>()
        var cursor = 0L
        merged.forEach { r ->
            if (r.startMs > cursor) out += TimeRange(cursor, r.startMs)
            if (r.endMs > cursor) cursor = r.endMs
        }
        if (cursor < dur) out += TimeRange(cursor, dur)
        return out.filter { it.durationMs >= MIN_SEGMENT_MS }
    }

    /** Çoklu kesimden sonra kalacak toplam süre. */
    val keptDurationMs: Long get() = keepSegments().sumOf { it.durationMs }

    /** Üst üste binen/taşan kesim aralıklarını süreye göre kırpıp birleştirir. */
    private fun mergedCutRanges(dur: Long): List<TimeRange> {
        val clamped = cutRanges.mapNotNull {
            val s = it.startMs.coerceIn(0L, dur)
            val e = it.endMs.coerceIn(0L, dur)
            if (e > s) TimeRange(s, e) else null
        }.sortedBy { it.startMs }
        val out = mutableListOf<TimeRange>()
        clamped.forEach { r ->
            val last = out.lastOrNull()
            if (last != null && r.startMs <= last.endMs) {
                out[out.lastIndex] = TimeRange(last.startMs, maxOf(last.endMs, r.endMs))
            } else {
                out += r
            }
        }
        return out
    }

    /**
     * Yeni bir kesim aralığı ekler. Varsayılan olarak oynatıcının bulunduğu yerden
     * [DEFAULT_CUT_LENGTH_MS] kadarını keser; orası doluysa en yakın boş bölüme taşınır.
     */
    fun addCutRange(playheadMs: Long): Int {
        val dur = videoFile?.durationMs ?: return -1
        if (dur <= MIN_CUT_MS || isTrimming) return -1
        val window = findFreeWindow(dur, playheadMs.coerceIn(0L, dur)) ?: return -1
        val list = (cutRanges + window).sortedBy { it.startMs }
        cutRanges = list
        return list.indexOf(window)
    }

    /**
     * MAKAS düğmesi: Başlangıç–Bitiş alanlarında seçili aralık varsa ONU kesilecek
     * aralık olarak ekler (kullanıcı slider'la seçtiği bölümü tek dokunuşla çıkarır).
     * Seçim anlamlı değilse (çok kısa ya da videonun tamamı) oynatıcının bulunduğu
     * yerden varsayılan uzunlukta bir aralık eklenir.
     */
    fun addCutRangeFromSelection(playheadMs: Long): Int {
        val dur = videoFile?.durationMs ?: return -1
        if (dur <= MIN_CUT_MS || isTrimming) return -1
        val s = trimStartMs.coerceIn(0L, dur)
        val e = trimEndMs.coerceIn(0L, dur)
        val len = e - s
        val usable = len >= MIN_SELECTION_MS && len <= dur - 400L
        return if (usable) {
            val list = (cutRanges + TimeRange(s, e)).sortedBy { it.startMs }
            cutRanges = list
            list.indexOf(TimeRange(s, e))
        } else {
            addCutRange(playheadMs)
        }
    }

    /**
     * TAM ARALIKLA kesim ekler (A–B işaretleme): oynatıcıda başlangıç ve bitiş
     * damgalanır, aradaki bölüm doğrudan kesilecekler listesine girer. Dakika/saniye
     * yazmaya gerek yoktur. Aralık videonun sınırlarına kırpılır; iki damga arası
     * [MIN_CUT_MS]'den kısaysa reddedilir (-1 döner).
     */
    fun addCutRangeExact(startMs: Long, endMs: Long): Int {
        val dur = videoFile?.durationMs ?: return -1
        if (dur <= MIN_CUT_MS || isTrimming) return -1
        val clock = frameClock
        var s = clock.snap(minOf(startMs, endMs)).coerceIn(0L, dur)
        var e = clock.snap(maxOf(startMs, endMs)).coerceIn(0L, dur)
        if (e - s < maxOf(MIN_CUT_MS, clock.frameStepMs)) return -1
        if (s >= dur - MIN_CUT_MS) {
            // Damgalar videonun en sonunda: aralığı sona yasla.
            e = dur
            s = (dur - MIN_CUT_MS).coerceAtLeast(0L)
        }
        val range = TimeRange(s, e)
        val list = (cutRanges + range).sortedBy { it.startMs }
        cutRanges = list
        return list.indexOfFirst { it.startMs == s && it.endMs == e }
    }

    /** Son eklenen kesim aralığını geri alır (hızlı işaretlemede yanlış damga için). */
    fun removeLastCutRange() {
        if (isTrimming || cutRanges.isEmpty()) return
        cutRanges = cutRanges.dropLast(1)
    }

    /**
     * Çoklu kesimde seçili aralığın BAŞLANGICINI oynatıcının bulunduğu ana taşır.
     * (Tek dokunuş: videoyu istenen yere kadar oynat → "Başlangıç" düğmesi.)
     */
    fun setCutStartFromPlayhead(index: Int, playheadMs: Long) {
        val dur = videoFile?.durationMs ?: return
        val r = cutRanges.getOrNull(index) ?: return
        if (isTrimming) return
        val s = playheadMs.coerceIn(0L, dur)
        val e = if (s >= r.endMs - MIN_CUT_MS) {
            (s + DEFAULT_CUT_LENGTH_MS).coerceAtMost(dur)
        } else {
            r.endMs
        }
        updateCutRange(index, s, e)
    }

    /**
     * Çoklu kesimde seçili aralığın BİTİŞİNİ oynatıcının bulunduğu ana taşır.
     * Başlangıç noktası ile çakışırsa aralık [DEFAULT_CUT_LENGTH_MS] kadar geriye alınır.
     */
    fun setCutEndFromPlayhead(index: Int, playheadMs: Long) {
        val dur = videoFile?.durationMs ?: return
        val r = cutRanges.getOrNull(index) ?: return
        if (isTrimming) return
        val e = playheadMs.coerceIn(0L, dur)
        val s = if (e <= r.startMs + MIN_CUT_MS) {
            (e - DEFAULT_CUT_LENGTH_MS).coerceAtLeast(0L)
        } else {
            r.startMs
        }
        updateCutRange(index, s, e)
    }

    /** Aralığı [deltaMs] kadar kaydırır (başlangıç/bitiş birlikte, sınırlar içinde). */
    fun nudgeCutRange(index: Int, deltaMs: Long) {
        val dur = videoFile?.durationMs ?: return
        val r = cutRanges.getOrNull(index) ?: return
        if (isTrimming || r.durationMs <= 0L) return
        val len = r.durationMs
        val s = (r.startMs + deltaMs).coerceIn(0L, (dur - len).coerceAtLeast(0L))
        updateCutRange(index, s, s + len)
    }

    private fun findFreeWindow(dur: Long, preferredStart: Long): TimeRange? {
        val merged = mergedCutRanges(dur)
        var start = preferredStart.coerceIn(0L, dur)
        merged.forEach { r ->
            if (start < r.endMs && start + MIN_CUT_MS > r.startMs) start = r.endMs
        }
        if (start + MIN_CUT_MS <= dur) {
            return TimeRange(start, minOf(start + DEFAULT_CUT_LENGTH_MS, dur))
        }
        // Sonda yer kalmadı: sondan geriye doğru son 10 saniyeyi dene.
        val tailStart = (dur - DEFAULT_CUT_LENGTH_MS).coerceAtLeast(0L)
        val tailBlocked = merged.any { tailStart < it.endMs && dur > it.startMs }
        if (!tailBlocked) return TimeRange(tailStart, dur)
        // O da doluysa en geniş boş bölümü bul.
        var cursor = 0L
        var best: TimeRange? = null
        var bestLen = -1L
        merged.forEach { r ->
            val len = r.startMs - cursor
            if (len >= MIN_CUT_MS && len > bestLen) { bestLen = len; best = TimeRange(cursor, r.startMs) }
            if (r.endMs > cursor) cursor = r.endMs
        }
        val tailLen = dur - cursor
        if (tailLen >= MIN_CUT_MS && tailLen > bestLen) { bestLen = tailLen; best = TimeRange(cursor, dur) }
        val b = best ?: return null
        return TimeRange(b.startMs, minOf(b.startMs + DEFAULT_CUT_LENGTH_MS, b.endMs))
    }

    fun updateCutRange(index: Int, startMs: Long, endMs: Long) {
        val dur = videoFile?.durationMs ?: return
        if (index !in cutRanges.indices) return
        val clock = frameClock
        val minGap = maxOf(MIN_CUT_MS, clock.frameStepMs)
        var s = clock.snap(startMs).coerceIn(0L, dur)
        var e = clock.snap(endMs).coerceIn(0L, dur)
        if (e - s < minGap) {
            if (s + minGap <= dur) e = clock.snap(s + minGap).coerceIn(0L, dur)
            else s = clock.snap((dur - minGap).coerceAtLeast(0L)).coerceIn(0L, dur)
            if (e - s < minGap) e = (s + minGap).coerceAtMost(dur)
        }
        val list = cutRanges.toMutableList()
        list[index] = TimeRange(s, e)
        cutRanges = list
    }

    fun removeCutRange(index: Int) {
        if (index !in cutRanges.indices) return
        cutRanges = cutRanges.filterIndexed { i, _ -> i != index }
    }

    fun clearCutRanges() { cutRanges = emptyList() }

    /** Klasör kuyruğunu kapatır (çarpı düğmesi). Açık olan video etkilenmez. */
    fun clearFolderQueue() {
        folderQueue = emptyList(); queueIndex = -1; folderName = ""
    }

    val hasNextInQueue: Boolean get() = queueIndex >= 0 && queueIndex < folderQueue.size - 1
    val hasPrevInQueue: Boolean get() = queueIndex > 0 && folderQueue.isNotEmpty()

    /**
     * KUYRUĞUN İSTENEN VİDEOSUNA ATLA (1 tabanlı numara).
     *
     * 300 videoluk klasörde 50. videoda kaldıysan tek tek "sonraki"ye basmak yerine
     * numarayı yazıp doğrudan o videoya gidilir. Numara klasör sınırlarına kırpılır;
     * aynı videoya gidilecekse hiçbir şey yapılmaz (gereksiz yeniden yükleme olmaz).
     */
    fun jumpToQueueIndex(oneBasedIndex: Int): Boolean {
        if (isTrimming || isLoading) return false
        if (folderQueue.isEmpty()) return false
        val idx = (oneBasedIndex - 1).coerceIn(0, folderQueue.size - 1)
        if (idx == queueIndex) return true
        queueIndex = idx
        val e = folderQueue[idx]
        onVideoSelected(e.uri, e.name, fromQueue = true)
        return true
    }

    private var trimJob: Job? = null

    private fun workDir(): File = File(app.cacheDir, "trim_work").also { it.mkdirs() }

    init {
        prefs.defaultOutputFolder?.let { outputFolderUri = it }
    }

    fun cancelTrim() { trimJob?.cancel() }
    fun clearResult() { resultMessage = null; isSuccess = false }

    fun dismissAndReset() {
        resultMessage = null; isSuccess = false; trimProgress = 0
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                workDir().listFiles()
                    ?.filter { !it.name.startsWith("input_video") }
                    ?.forEach { it.delete() }
            }
        }
    }

    fun clearVideo() {
        if (isTrimming) return
        val old = videoFile?.cachePath
        videoFile = null
        trimStartMs = 0L; trimEndMs = 0L
        cutRanges = emptyList()
        resultMessage = null; isSuccess = false; trimProgress = 0
        viewModelScope.launch(Dispatchers.IO) {
            if (old != null) runCatching { InputAccess.release(old) }
            runCatching { workDir().deleteRecursively() }
        }
    }

    override fun onCleared() {
        super.onCleared()
        val old = videoFile?.cachePath
        if (old != null) runCatching { InputAccess.release(old) }
        runCatching { workDir().deleteRecursively() }
    }

    /** Klasör seçtirir: içindeki tüm video/ses dosyalarını kuyruğa alır, ilkini açar. */
    fun onFolderSelected(treeUri: Uri) {
        try {
            app.contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) { }
        viewModelScope.launch {
            isLoading = true
            loadingMessage = "Klasör taranıyor..."
            // HIZ: klasör TEK bir cursor sorgusuyla listelenir (bkz.
            // InputAccess.listMediaChildren). 200 videoluk klasör bile anında açılır;
            // dosya başına ayrı sağlayıcı sorgusu yapılmaz.
            val items = withContext(Dispatchers.IO) {
                runCatching {
                    InputAccess.listMediaChildren(app, treeUri)
                        .filter { isMediaName(it.name, it.mimeType) }
                        .sortedBy { it.name.lowercase() }
                        .map { TrimQueueEntry(it.uri, it.name.ifBlank { "video.mkv" }) }
                }.getOrNull() ?: emptyList()
            }
            isLoading = false
            if (items.isEmpty()) {
                resultMessage = "Klasörde video veya ses dosyası bulunamadı."
                isSuccess = false
                return@launch
            }
            folderQueue = items
            currentFolderKey = treeUri.toString()
            // KALDIĞIN YERDEN DEVAM: aynı klasör yeniden seçildiğinde (uygulama kapatılıp
            // açıldığında dahil) en son açık olan video numarasından başlanır.
            val resumeIndex = prefs.loadQueuePosition(currentFolderKey).coerceIn(0, items.size - 1)
            queueIndex = resumeIndex
            folderName = runCatching { DocumentFile.fromTreeUri(app, treeUri)?.name }.getOrNull()
                ?: (treeUri.lastPathSegment ?: "")
            onVideoSelected(items[resumeIndex].uri, items[resumeIndex].name, fromQueue = true)
        }
    }

    /** Kuyruktaki sonraki dosyaya, hiçbir şey yapmadan sıfırdan geçer. */
    fun nextInQueue() {
        if (isTrimming || isLoading || !hasNextInQueue) return
        queueIndex += 1
        val e = folderQueue[queueIndex]
        onVideoSelected(e.uri, e.name, fromQueue = true)
    }

    fun prevInQueue() {
        if (isTrimming || isLoading || !hasPrevInQueue) return
        queueIndex -= 1
        val e = folderQueue[queueIndex]
        onVideoSelected(e.uri, e.name, fromQueue = true)
    }

    private fun isMediaName(name: String, mime: String): Boolean {
        val t = mime.orEmpty()
        if (t.startsWith("video/") || t.startsWith("audio/")) return true
        return extensionFromName(name) in MEDIA_EXTS
    }

    fun onVideoSelected(uri: Uri, displayName: String, fromQueue: Boolean = false) {
        if (!fromQueue) { folderQueue = emptyList(); queueIndex = -1; folderName = ""; currentFolderKey = "" }
        if (fromQueue) prefs.saveQueuePosition(currentFolderKey, queueIndex)
        val key = uri.toString()
        viewModelScope.launch {
            isLoading = true
            loadingMessage = "Dosya analiz ediliyor..."
            resultMessage = null; isSuccess = false
            // ── DÜZELTME: "SONRAKİ VİDEO"DA YUKARI ZIPLAMA ANİMASYONU ────────────
            // Eskiden videoFile burada null yapılıyordu. O anda oynatıcı ve tüm kırpma
            // kontrolleri kompozisyondan çıkıyor, sayfa içeriği kısalıyor, kaydırma
            // konumu yukarı kırpılıyor ve yeni video gelince ekran "yukarı gidip geliyordu".
            // Klasör içinde gezinirken eski video EKRANDA KALIR; yeni dosya hazır olunca
            // tek seferde değişir. Böylece hiçbir sıçrama/animasyon oluşmaz.
            val previous = videoFile
            val oldPath = previous?.cachePath
            if (!fromQueue) videoFile = null // tek dosya modunda eski oynatıcı hemen kapanır
            withContext(Dispatchers.IO) {
                if (!fromQueue && oldPath != null) runCatching { InputAccess.release(oldPath) }
                runCatching {
                    workDir().listFiles()
                        ?.filter { !it.name.startsWith("input_video") }?.forEach { it.delete() }
                }
            }

            val ext = extensionFromName(displayName).ifBlank { "mkv" }
            val cacheFile = withContext(Dispatchers.IO) {
                copyUriToCache(uri, "input_video_${System.currentTimeMillis()}.$ext")
            }
            if (cacheFile == null) {
                resultMessage = "Video okunamadı."
                isLoading = false
                return@launch
            }

            val sizeMb = withContext(Dispatchers.IO) { InputAccess.length(cacheFile).toFloat() / (1024 * 1024) }
            // HIZ: aynı dosya daha önce analiz edildiyse ffprobe (en yavaş adım) hiç
            // çalıştırılmaz. Klasörde ileri/geri gezinirken video ANINDA açılır.
            val cachedProbe = probeCache[key]
            val probe = cachedProbe ?: withContext(Dispatchers.IO) { TrackProber.probe(cacheFile) }
            if (cachedProbe == null && probe.durationMs > 0L) probeCache[key] = probe

            val audioOnly = !probe.hasVideo
            if (audioOnly && probe.audioStreams.isEmpty()) {
                withContext(Dispatchers.IO) { runCatching { InputAccess.release(cacheFile) } }
                resultMessage = "Geçerli bir video/ses dosyası değil."
                isSuccess = false
                isLoading = false
                return@launch
            }
            videoFile = VideoFile(
                uri = uri, displayName = displayName, cachePath = cacheFile,
                videoCodec = if (audioOnly) (probe.audioStreams.firstOrNull()?.codec?.uppercase() ?: "AUDIO") else probe.videoCodec,
                resolution = if (audioOnly) "Ses" else probe.resolution,
                durationMs = probe.durationMs, fileSizeMb = sizeMb,
                videoStreamIndex = probe.videoStreamIndex,
                isAudioOnly = audioOnly,
                pixFmt = probe.pixFmt,
                fps = probe.fps,
                frameCount = probe.frameCount
            )
            trimStartMs = 0L
            trimEndMs = probe.durationMs
            cutRanges = emptyList()

            val rawName = displayName.substringBeforeLast('.', displayName)
            outputFileName = "${rawName}_kirpilmis.$ext"

            isLoading = false
            prefetchQueueNeighbors()

            // Klasör geçişinde eski dosyanın cache'i, oynatıcı yeni dosyaya geçtikten
            // sonra bırakılır (ekranda kalan eski görüntü bir anda kararmasın).
            if (fromQueue && oldPath != null && oldPath != cacheFile) {
                val releasePath: String = oldPath
                viewModelScope.launch {
                    delay(1200)
                    withContext(Dispatchers.IO) { runCatching { InputAccess.release(releasePath) } }
                }
            }
        }
    }

    /**
     * Klasör kuyruğundaki ÖNCEKİ ve SONRAKİ dosyanın meta bilgisini arka planda
     * hazırlar. Böylece "sonraki video"ya basıldığında ffprobe beklenmez; geçiş
     * anında olur. Kopyalama YAPILMAZ: dosya kopyalanmadan okunamıyorsa atlanır.
     */
    private fun prefetchQueueNeighbors() {
        if (folderQueue.isEmpty()) return
        val targets = listOfNotNull(
            folderQueue.getOrNull(queueIndex + 1),
            folderQueue.getOrNull(queueIndex - 1)
        ).filter { probeCache[it.uri.toString()] == null }
        if (targets.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            targets.forEach { entry ->
                val k = entry.uri.toString()
                if (probeCache.containsKey(k)) return@forEach
                val path = runCatching { InputAccess.acquireNoCopy(app, entry.uri) }.getOrNull()
                    ?: return@forEach
                runCatching {
                    val probe = TrackProber.probe(path)
                    if (probe.durationMs > 0L) probeCache[k] = probe
                }
                runCatching { InputAccess.release(path) }
            }
        }
    }

    /**
     * Videonun GERÇEK kare zamanlaması. Kare hassas sarma/kırpma bundan hesaplanır:
     * 30 FPS -> 33,33 ms, 60 FPS -> 16,67 ms. Kare bilgisi yoksa [FrameClock.NONE].
     */
    val frameClock: FrameClock
        get() {
            val v = videoFile ?: return FrameClock.NONE
            return FrameClock.of(v.fps, v.durationMs, v.frameCount)
        }

    /**
     * Slider, zaman çizelgesi veya manuel giriş her değiştiğinde çağrılır.
     *
     * KARE HASSASİYETİ: gelen değerler videonun gerçek kare sınırlarına oturtulur.
     * Böylece kesim noktası "kare arası" bir ana denk gelmez; çıktı da kare hizalı olur.
     */
    fun setTrimRange(startMs: Long, endMs: Long) {
        val video = videoFile ?: return
        val dur = video.durationMs
        if (dur <= 0L) return
        val clock = frameClock
        val minGap = maxOf(MIN_GAP_MS, clock.frameStepMs)
        var s = clock.snap(startMs).coerceIn(0L, dur)
        var e = clock.snap(endMs).coerceIn(0L, dur)
        if (e - s < minGap) {
            if (s + minGap <= dur) {
                e = clock.snap(s + minGap).coerceIn(0L, dur)
            } else {
                s = clock.snap((dur - minGap).coerceAtLeast(0L)).coerceIn(0L, dur)
            }
            if (e - s < minGap) e = (s + minGap).coerceAtMost(dur)
        }
        trimStartMs = s
        trimEndMs = e
    }

    fun setTrimStart(ms: Long) = setTrimRange(ms, trimEndMs)
    fun setTrimEnd(ms: Long) = setTrimRange(trimStartMs, ms)

    fun setOutputFolder(uri: Uri) {
        outputFolderUri = uri
        try {
            app.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (_: SecurityException) { }
        prefs.defaultOutputFolder = uri
    }

    fun updateOutputFileName(name: String) { outputFileName = name }

    fun startTrim() {
        val video = videoFile
        val outFolder = outputFolderUri
        if (video == null) { resultMessage = "Önce bir video seç."; isSuccess = false; return }
        if (outFolder == null) { resultMessage = "Önce çıktı klasörü seç."; isSuccess = false; return }
        if (isMultiCut) {
            if (keepSegments().isEmpty()) {
                resultMessage = "Kesilecek aralıklar videonun tamamını kapsıyor; en az bir bölüm kalmalı."
                isSuccess = false
                return
            }
        } else if (trimEndMs <= trimStartMs) {
            resultMessage = "Bitiş noktası başlangıçtan sonra olmalı."; isSuccess = false; return
        }
        if (isTrimming) return

        trimJob = viewModelScope.launch {
            MuxForegroundService.start(app)
            MuxCancelBus.onCancelRequested = { cancelTrim() }
            val startedAt = PerfLab.start()
            val inputBytes = sourceBytes
            var copyMs = 0L
            var copyGain: PerfLab.CopyGain? = null
            var tempOutputRef: File? = null
            try {
                isTrimming = true; resultMessage = null; isSuccess = false; trimProgress = 0
                MuxForegroundService.update(app, 0, "Kırpılıyor…")

                val outExt = extensionFromName(outputFileName).ifBlank { extensionFromName(video.displayName).ifBlank { "mkv" } }
                val directDir = withContext(Dispatchers.IO) { InputAccess.realTreeDir(app, outFolder) }
                val tempOutput = if (directDir != null) {
                    File(directDir, ".trimtmp_${System.currentTimeMillis()}.$outExt")
                } else {
                    File(workDir(), "trim_out_${System.currentTimeMillis()}.$outExt")
                }
                tempOutput.delete()
                tempOutputRef = tempOutput

                var usedSmart = false
                var smartFailed = false
                var rc: Int? = null
                var multiParts = 0

                if (isMultiCut) {
                    // Çoklu kesim: her korunacak parça ayrı ayrı kayıpsız kesilir,
                    // ardından hepsi tek dosyada birleştirilir.
                    val keep = keepSegments()
                    multiParts = keep.size
                    MuxForegroundService.update(app, 0, "Çoklu kesim başlıyor…")
                    rc = if (buildMultiCut(video, keep, tempOutput)) 0 else 1
                } else {
                    val startSec = trimStartMs / 1000.0
                    val endSec = trimEndMs / 1000.0

                    // "-c copy" (kalite kaybı olmadan) kesimde başlangıç noktası MUTLAKA bir
                    // video keyframe'ine denk gelmek zorundadır; aksi halde çıktı decode
                    // edilemez. Müdahale etmezsek ffmpeg kendi "-ss" (girdi seeği) davranışıyla
                    // istenen noktadan ÖNCEKİ en yakın keyframe'e atlar. Keyframe aralığı (GOP)
                    // geniş olan bazı videolarda bu, kullanıcının istediği saniyeden 20-30
                    // saniye hatta daha fazla ERKEN başlayan yanlış kesimlere yol açıyordu.
                    // Bunun yerine, istenen noktadan İTİBAREN SONRAKİ ilk keyframe'i ffprobe ile
                    // bulup kesimi tam olarak oradan başlatıyoruz; böylece kesim hiçbir zaman
                    // istenenden daha erken başlamaz (en kötüsü, genelde çok kısa süren bir
                    // sonraki keyframe'e kadar birazcık geç başlar - bu çok daha az sorunludur).
                    // Sadece-ses dosyalarında keyframe kavramı yok (her ses karesi kesilebilir).
                    val keyframeSec: Double? = if (video.isAudioOnly) null else {
                        withContext(Dispatchers.IO) {
                            TrackProber.findForwardKeyframeSec(video.cachePath, video.videoStreamIndex, startSec, endSec)
                        }
                    }
                    val snappedStartSec = keyframeSec ?: startSec

                    // HASSAS KESİM (smart cut): başlangıç keyframe'e denk gelmiyorsa, başlangıç ile
                    // sonraki keyframe arasındaki kısa parça (en fazla bir GOP) yeniden kodlanır,
                    // kalan kısım kayıpsız kopyalanıp birleştirilir. Böylece kesim tam istenen
                    // karede başlar; ilk saniyeler atlanmaz, donma/kasma olmaz.
                    val wantSmart = preciseCut && !video.isAudioOnly &&
                        video.pixFmt == "yuv420p" && video.videoCodec.equals("H264", ignoreCase = true) &&
                        ((keyframeSec != null && keyframeSec - startSec > 0.040) ||
                            (keyframeSec == null && endSec - startSec <= 90.0))
                    if (wantSmart) {
                        val canEncode = withContext(Dispatchers.IO) { hasLibx264() }
                        if (canEncode) {
                            MuxForegroundService.update(app, 0, "Hassas kesim yapılıyor…")
                            val smartOk = smartCut(video, startSec, keyframeSec ?: endSec, endSec, tempOutput) { pct ->
                                trimProgress = pct
                                MuxForegroundService.update(app, pct, "Hassas kesim… %$pct")
                            }
                            if (smartOk) { usedSmart = true; rc = 0 }
                            else { smartFailed = true; runCatching { tempOutput.delete() }; trimProgress = 0 }
                        } else {
                            smartFailed = true
                        }
                    }

                    if (!usedSmart && preciseCut) {
                        val hasAudio = withContext(Dispatchers.IO) {
                            (probeCache[video.uri.toString()] ?: TrackProber.probe(video.cachePath))
                                .audioStreams.isNotEmpty()
                        }
                        MuxForegroundService.update(app, 0, "Kare hassas kesim yapılıyor…")
                        val accOk = singleCutFrameAccurate(
                            video = video,
                            startSec = startSec,
                            endSec = endSec,
                            hasAudio = hasAudio,
                            tempOutput = tempOutput
                        ) { pct ->
                            trimProgress = pct
                            MuxForegroundService.update(app, pct, "Kare hassas kesim… %$pct")
                        }
                        if (accOk) {
                            usedSmart = true
                            rc = 0
                        } else {
                            runCatching { tempOutput.delete() }
                            trimProgress = 0
                        }
                    }

                    if (!usedSmart) {
                        val durationSec = (endSec - snappedStartSec).coerceAtLeast(0.001)
                        val argList = mutableListOf(
                            "-y",
                            "-ss", String.format(Locale.US, "%.3f", snappedStartSec),
                            "-i", video.cachePath,
                            "-t", String.format(Locale.US, "%.3f", durationSec)
                        )
                        // Yalnızca gerçek video/ses/altyazı/ek dosya akışları kopyalanır.
                        if (!video.isAudioOnly) argList += listOf("-map", "0:v?")
                        argList += listOf("-map", "0:a?", "-map", "0:s?", "-map", "0:t?", "-c", "copy", "-avoid_negative_ts", "make_zero")
                        if (outExt.equals("mp4", ignoreCase = true) || outExt.equals("m4v", ignoreCase = true)) {
                            argList += listOf("-movflags", "+faststart")
                        }
                        argList += tempOutput.absolutePath
                        val args = argList.toTypedArray()
                        rc = runFfmpegAsync(args, (durationSec * 1000).toLong()) { pct ->
                            trimProgress = pct
                            MuxForegroundService.update(app, pct, "Kırpılıyor… %$pct")
                        }
                    }
                }

                val ok = rc == 0 && tempOutput.exists() && tempOutput.length() > 0L
                if (!ok) {
                    // buildMultiCut kendi özel hata mesajını yazdıysa onu koru.
                    if (resultMessage.isNullOrBlank()) {
                        resultMessage = "Kırpma başarısız oldu (kod: $rc)."
                    }
                    isSuccess = false
                    runCatching { tempOutput.delete() }
                } else {
                    val finalSizeBytes = tempOutput.length()
                    val mime = mimeTypeFor(outputFileName)
                    val copyOk = withContext(Dispatchers.IO) {
                        if (directDir != null && tempOutput.parentFile == directDir) {
                            val destFile = InputAccess.createUniqueDestFile(directDir, outputFileName)
                            if (tempOutput.renameTo(destFile)) {
                                android.media.MediaScannerConnection.scanFile(
                                    app, arrayOf(destFile.absolutePath), arrayOf(mime), null
                                )
                                return@withContext true
                            }
                        }
                        try {
                            val outDoc = DocumentFile.fromTreeUri(app, outFolder)?.createFile(mime, outputFileName)
                            val outUri = outDoc?.uri ?: return@withContext false
                            val stream = app.contentResolver.openOutputStream(outUri) ?: return@withContext false
                            val copied = stream.use { out -> FastCopy.copyTo(tempOutput, out) }
                            if (!copied) return@withContext false
                            triggerMediaScan(outUri, mime)
                            true
                        } catch (e: Exception) { false }
                    }
                    runCatching { tempOutput.delete() }

                    trimProgress = 100
                    val totalSec = PerfLab.elapsedMs(startedAt) / 1000.0
                    val mb = finalSizeBytes / (1024f * 1024f)
                    resultMessage = if (copyOk) {
                        if (isMultiCut) {
                            String.format(
                                Locale.getDefault(),
                                "Çoklu kesim tamamlandı: %d parça (%.1f MB · %.1f sn).",
                                multiParts, mb, totalSec
                            )
                        } else {
                            String.format(Locale.getDefault(), "Kırpma tamamlandı (%.1f MB · %.1f sn).", mb, totalSec)
                        }
                    } else {
                        "Dosya kaydedilemedi."
                    }
                    isSuccess = copyOk
                }
            } catch (c: CancellationException) {
                resultMessage = "İptal edildi."; isSuccess = false
                throw c
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    tempOutputRef?.let { if (it.exists()) runCatching { it.delete() } }
                }
                isTrimming = false
                MuxCancelBus.onCancelRequested = null
                MuxForegroundService.stop(app, resultMessage, isSuccess)
            }
        }
    }

    // ── BOYUTA GÖRE BÖLME ───────────────────────────────────────────────────

    /**
     * Videoyu kullanıcının yazdığı parça boyutuna göre böler (örn. her parça 1.5 GB).
     *
     * Akış: TEK ffmpeg geçişi (segment muxer + stream copy, yeniden kodlama yok) ->
     * parçalar önbelleğe yazılır -> her parça çıktı klasörüne hızlı kopyalamayla
     * taşınır -> gerçek süreler ölçülüp raporlanır.
     *
     * Parça sayısı dosya boyundan hesaplanır (boyu / hedef); her parçanın süresi
     * toplam sürenin 1/parçaSayısı kadardır, böylece boyutlar hedefe yakın çıkar.
     */
    fun startSplit() {
        val video = videoFile
        val outFolder = outputFolderUri
        if (video == null) { resultMessage = "Önce bir video seç."; isSuccess = false; return }
        if (outFolder == null) { resultMessage = "Önce çıktı klasörü seç."; isSuccess = false; return }
        if (isTrimming) return
        if (isMultiCut) {
            resultMessage = "Çoklu kesim listesi dolu; bölmek için önce listeyi temizle."
            isSuccess = false
            return
        }

        val inputBytes = sourceBytes
        val target = splitTargetBytes
        if (inputBytes <= 0L) { resultMessage = "Dosya boyu okunamadı."; isSuccess = false; return }
        if (target <= 0L) {
            resultMessage = "Geçerli bir parça boyutu yaz (örn. 1.5 GB veya 700 MB)."
            isSuccess = false
            return
        }
        if (target < MIN_SPLIT_BYTES) {
            resultMessage = "Parça boyutu en az 20 MB olmalı."
            isSuccess = false
            return
        }
        if (target >= inputBytes) {
            resultMessage = "Hedef boyut dosyadan büyük; bölmeye gerek yok."
            isSuccess = false
            return
        }
        if (video.durationMs <= 0L) {
            resultMessage = "Video süresi okunamadı."
            isSuccess = false
            return
        }
        val partCount = splitPartCount
        if (partCount < 2) {
            resultMessage = "Hedef boyut dosyadan büyük; bölmeye gerek yok."
            isSuccess = false
            return
        }

        trimJob = viewModelScope.launch {
            MuxForegroundService.start(app)
            MuxCancelBus.onCancelRequested = { cancelTrim() }
            val startedAt = PerfLab.start()
            var copyMs = 0L
            var copyGain: PerfLab.CopyGain? = null
            val dir = workDir()
            val stamp = System.currentTimeMillis()
            var produced: List<File> = emptyList()
            try {
                isTrimming = true; resultMessage = null; isSuccess = false; trimProgress = 0
                MuxForegroundService.update(app, 0, "Bölünüyor…")

                var ext = extensionFromName(outputFileName).ifBlank { "mkv" }
                if (!SPLIT_EXTS.contains(ext)) ext = "mkv"
                val segmentSec = (video.durationMs / 1000.0) / partCount

                produced = splitSegments(video, dir, stamp, ext, segmentSec)
                if (produced.isEmpty() && ext != "mkv") {
                    // Hedef konteyner akış kopyalamayı kabul etmediyse (örn. mp4 + uyumsuz
                    // ses kodeği) aynı iş MKV ile tekrarlanır: kalite kaybı olmadan bölünür.
                    MuxForegroundService.update(app, 0, "Konteyner uygun değil, MKV ile bölünüyor…")
                    trimProgress = 0
                    resultMessage = null
                    ext = "mkv"
                    produced = splitSegments(video, dir, stamp, "mkv", segmentSec)
                }
                if (produced.isEmpty()) {
                    if (resultMessage.isNullOrBlank()) resultMessage = "Bölme başarısız oldu."
                    isSuccess = false
                    return@launch
                }

                val base = outputFileName.substringBeforeLast('.', outputFileName).ifBlank { "video" }
                val mime = mimeTypeFor("part.$ext")
                val copyStart = System.nanoTime()
                var saved = 0
                var savedBytes = 0L
                for ((index, part) in produced.withIndex()) {
                    val name = String.format(Locale.US, "%s_%02d.%s", base, index + 1, ext)
                    val ok = withContext(Dispatchers.IO) { saveToOutputFolder(outFolder, part, name, mime) }
                    if (!ok) {
                        resultMessage = "Parça ${index + 1}/${produced.size} kaydedilemedi."
                        isSuccess = false
                        return@launch
                    }
                    saved++
                    savedBytes += part.length()
                    trimProgress = 94 + ((index + 1) * 5 / produced.size)
                    MuxForegroundService.update(app, trimProgress, "Parça ${index + 1}/${produced.size} kaydediliyor…")
                }
                trimProgress = 100
                val totalSec = PerfLab.elapsedMs(startedAt) / 1000.0
                resultMessage = String.format(
                    Locale.getDefault(),
                    "✅ %d parça kaydedildi (toplam %.0f MB · %.1f sn).",
                    saved, savedBytes / (1024.0 * 1024.0), totalSec
                )
                isSuccess = true
            } catch (c: CancellationException) {
                resultMessage = "İptal edildi."; isSuccess = false
                throw c
            } finally {
                produced.forEach { runCatching { it.delete() } }
                isTrimming = false
                MuxCancelBus.onCancelRequested = null
                MuxForegroundService.stop(app, resultMessage, isSuccess)
            }
        }
    }

    /**
     * Bölmeyi TEK ffmpeg geçişiyle yapar: segment muxer dosyayı bir kez okur ve
     * parçaları anahtar kare sınırlarından yazar. Başarısızsa yarım kalan parçalar
     * silinir ve boş liste döner (çağıran MKV ile tekrar dener).
     */
    private suspend fun splitSegments(
        video: VideoFile,
        dir: File,
        stamp: Long,
        ext: String,
        segmentSec: Double
    ): List<File> {
        val prefix = "split_${stamp}_"
        dir.listFiles()?.filter { it.name.startsWith(prefix) }?.forEach { runCatching { it.delete() } }
        val pattern = File(dir, prefix + "%03d." + ext).absolutePath
        val args = arrayOf(
            "-y",
            "-i", video.cachePath,
            "-map", "0:v?",
            "-map", "0:a?",
            "-map", "0:s?",
            "-map", "0:t?",
            "-c", "copy",
            "-map_chapters", "-1",
            "-f", "segment",
            "-segment_time", fmt3(segmentSec.coerceAtLeast(1.0)),
            "-reset_timestamps", "1",
            "-avoid_negative_ts", "make_zero",
            pattern
        )
        val rc = runFfmpegAsync(args, video.durationMs) { pct ->
            trimProgress = pct.coerceIn(0, 93)
            MuxForegroundService.update(app, trimProgress, "Bölünüyor… %$trimProgress")
        }
        if (rc != 0) {
            dir.listFiles()?.filter { it.name.startsWith(prefix) }?.forEach { runCatching { it.delete() } }
            return emptyList()
        }
        return dir.listFiles()
            ?.filter { it.name.startsWith(prefix) && it.length() > 0L }
            ?.sortedBy { it.name }
            ?: emptyList()
    }

    /** Tek bir parçayı doğrudan çıktı klasörüne veya SAF üzerinden hızlı kopyalamayla yazar. */
    private fun saveToOutputFolder(folder: Uri, src: File, name: String, mime: String): Boolean {
        val directDir = InputAccess.realTreeDir(app, folder)
        if (directDir != null) {
            try {
                val dest = InputAccess.createUniqueDestFile(directDir, name)
                val copied = dest.outputStream().use { out -> FastCopy.copyTo(src, out) }
                if (copied) {
                    android.media.MediaScannerConnection.scanFile(
                        app, arrayOf(dest.absolutePath), arrayOf(mime), null
                    )
                    return true
                }
            } catch (_: Throwable) { }
        }
        return try {
            val doc = DocumentFile.fromTreeUri(app, folder)?.createFile(mime, name) ?: return false
            val stream = app.contentResolver.openOutputStream(doc.uri) ?: return false
            val copied = stream.use { out -> FastCopy.copyTo(src, out) }
            if (copied) triggerMediaScan(doc.uri, mime)
            copied
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Paketteki ffmpeg'de libx264 encoder'ı var mı?
     *
     * HIZ: eskiden her uygulama açılışında ilk hassas kesimde `ffmpeg -encoders`
     * ayrı bir süreç olarak çalıştırılıyordu (200-500 ms bekleme). Sonuç cihaza
     * özgü ve değişmediği için bir kez ölçülüp SharedPreferences'a yazılır; sonraki
     * açılışlarda süreç hiç başlatılmaz.
     */
    private fun hasLibx264(): Boolean {
        if (!x264Checked) {
            val perf = app.getSharedPreferences("muxmaster_perf", android.content.Context.MODE_PRIVATE)
            x264Available = when (perf.getInt(KEY_X264, -1)) {
                1 -> true
                0 -> false
                else -> try {
                    val out = FFmpegKit.execute("-hide_banner -encoders").output ?: ""
                    val has = out.contains(" libx264 ")
                    perf.edit().putInt(KEY_X264, if (has) 1 else 0).apply()
                    has
                } catch (_: Throwable) { false }
            }
            x264Checked = true
        }
        return x264Available
    }

    private fun fmt3(v: Double): String = String.format(Locale.US, "%.3f", v)

    /**
     * ÇOKLU KESİM.
     *
     * [keep] listesindeki her parçayı ayrı ayrı, yeniden kodlamadan (-c copy) keser;
     * sonra parçaları "concat" demuxer'ı ile tek dosyada birleştirir. Parçalar Matroska
     * (.mkv) olarak yazılır çünkü mkv her tür kodeği kabul eder; son birleştirme adımı
     * çıktı uzantısına (mp4/mkv/...) remux eder. Kalite kaybı yoktur.
     *
     * Video parçalarının başlangıcı, "-c copy" gereği bir keyframe'e oturmak zorundadır;
     * bu yüzden her parça başlangıcı ffprobe ile İLERİYE doğru en yakın keyframe'e
     * hizalanır (kullanıcının istediğinden önce başlamaz).
     */
    private suspend fun buildMultiCut(
        video: VideoFile,
        keep: List<TimeRange>,
        tempOutput: File
    ): Boolean {
        if (keep.isEmpty()) return false
        if (preciseCut) {
            val hasAudio = withContext(Dispatchers.IO) {
                (probeCache[video.uri.toString()] ?: TrackProber.probe(video.cachePath))
                    .audioStreams.isNotEmpty()
            }
            if (buildMultiCutFrameAccurate(video, keep, hasAudio, tempOutput)) {
                return true
            }
            runCatching { tempOutput.delete() }
        }
        val dir = workDir()
        val stamp = System.currentTimeMillis()
        val parts = mutableListOf<File>()
        val totalMs = keep.sumOf { it.durationMs }.coerceAtLeast(1L)
        var doneMs = 0L
        try {
            val singleDirectExt = if (keep.size == 1) tempOutput.extension.ifBlank { "mkv" } else "mkv"
            keep.forEachIndexed { index, range ->
                val partExt = if (keep.size == 1) singleDirectExt else "mkv"
                val part = File(dir, "part_${stamp}_$index.$partExt")
                part.delete()

                var startSec = range.startMs / 1000.0
                val endSec = range.endMs / 1000.0
                if (!video.isAudioOnly) {
                    val key = withContext(Dispatchers.IO) {
                        runCatching {
                            TrackProber.findForwardKeyframeSec(
                                video.cachePath, video.videoStreamIndex, startSec, endSec
                            )
                        }.getOrNull()
                    }
                    if (key != null && key > startSec && key < endSec - 0.05) startSec = key
                }
                val durationSec = (endSec - startSec).coerceAtLeast(0.05)

                val args = arrayOf(
                    "-y",
                    "-ss", fmt3(startSec),
                    "-i", video.cachePath,
                    "-t", fmt3(durationSec),
                    // Sadece video/ses/altyazı/ek dosya: "0" ile gelen data/zmcd gibi
                    // akışlar bazı kaynaklarda mkv'ye kopyalanamıyor ve parça
                    // oluşturmayı başarısız ediyordu.
                    "-map", "0:v?",
                    "-map", "0:a?",
                    "-map", "0:s?",
                    "-map", "0:t?",
                    "-c", "copy",
                    "-map_chapters", "-1",
                    "-avoid_negative_ts", "make_zero",
                    part.absolutePath
                )
                val baseMs = doneMs
                val rc = runFfmpegAsync(args, (durationSec * 1000).toLong()) { pct ->
                    val overall = ((baseMs + range.durationMs * pct / 100.0) / totalMs.toDouble() * 100.0).toInt()
                    trimProgress = overall.coerceIn(0, 96)
                    MuxForegroundService.update(
                        app, trimProgress,
                        "Parça ${index + 1}/${keep.size} kesiliyor… %$trimProgress"
                    )
                }
                doneMs += range.durationMs
                if (rc == 0 && part.exists() && part.length() > 0L) {
                    parts += part
                } else {
                    runCatching { part.delete() }
                    // Sessizce eksik parça bırakmak yerine net hata ver.
                    resultMessage = "Parça ${index + 1}/${keep.size} kesilemedi (kod: $rc)."
                    isSuccess = false
                    return false
                }
            }

            if (parts.isEmpty()) return false

            // TEK PARÇA: gereksiz tam okuma/yazma yapılmaz. Aynı uzantıdaysa (mp4->mp4, mkv->mkv)
            // dosya doğrudan taşınır veya hızlı kopyalanır (birleştirme adımı tamamen atlanır).
            if (parts.size == 1 && parts[0].extension.equals(tempOutput.extension, ignoreCase = true)) {
                trimProgress = 97
                MuxForegroundService.update(app, 97, "Parça hazırlanıyor…")
                val moved = runCatching { parts[0].renameTo(tempOutput) }.getOrDefault(false) ||
                    runCatching {
                        tempOutput.outputStream().use { out -> FastCopy.copyTo(parts[0], out) }
                    }.getOrDefault(false)
                if (moved) {
                    runCatching { parts[0].delete() }
                    parts.clear()
                    return true
                }
            }

            val listFile = File(dir, "concat_$stamp.txt")
            val builder = StringBuilder("ffconcat version 1.0\n")
            parts.forEach { builder.append("file '").append(it.absolutePath).append("'\n") }
            listFile.writeText(builder.toString())

            MuxForegroundService.update(app, 97, "Parçalar birleştiriliyor…")
            trimProgress = 97

            var rcConcat = concatParts(listFile, tempOutput, totalMs, withSubtitles = true)
            if (rcConcat != 0) {
                // Ör. ASS altyazı + mp4 hedefi: altyazıyı düşürüp yeniden dene.
                MuxForegroundService.update(app, 97, "Altyazı eklenemedi, altyazısız birleştiriliyor…")
                runCatching { tempOutput.delete() }
                rcConcat = concatParts(listFile, tempOutput, totalMs, withSubtitles = false)
            }
            runCatching { listFile.delete() }
            return rcConcat == 0 && tempOutput.exists() && tempOutput.length() > 0L
        } finally {
            parts.forEach { runCatching { it.delete() } }
        }
    }

    /** Parçaları ffmpeg "concat" demuxer'ı ile tek dosyada birleştirir (-c copy). */
    private suspend fun concatParts(
        listFile: File,
        tempOutput: File,
        totalMs: Long,
        withSubtitles: Boolean
    ): Int? {
        val maps = mutableListOf("-map", "0:V?", "-map", "0:a?")
        if (withSubtitles) {
            maps += "-map"; maps += "0:s?"
            maps += "-map"; maps += "0:t?"
        }
        val tailFlags = mutableListOf("-c", "copy", "-avoid_negative_ts", "make_zero")
        if (tempOutput.extension.equals("mp4", ignoreCase = true) || tempOutput.extension.equals("m4v", ignoreCase = true)) {
            tailFlags += listOf("-movflags", "+faststart")
        }
        tailFlags += tempOutput.absolutePath
        val concatArgs = arrayOf(
            "-y",
            "-f", "concat",
            "-safe", "0",
            "-i", listFile.absolutePath
        ) + maps.toTypedArray() + tailFlags.toTypedArray()
        return runFfmpegAsync(concatArgs, totalMs) { }
    }

    /**
     * Tek aralık için kare/milisaniye hassasiyetinde kesim (trim/atrim + setpts=PTS-STARTPTS).
     */
    private suspend fun singleCutFrameAccurate(
        video: VideoFile,
        startSec: Double,
        endSec: Double,
        hasAudio: Boolean,
        tempOutput: File,
        onProgress: (Int) -> Unit
    ): Boolean {
        val durSec = (endSec - startSec).coerceAtLeast(0.001)
        val totalMs = (durSec * 1000.0).toLong().coerceAtLeast(1L)
        val canX264 = if (video.isAudioOnly) false else withContext(Dispatchers.IO) { hasLibx264() }

        val filter = buildString {
            if (!video.isAudioOnly) {
                append("[0:v:0]trim=start=").append(fmt3(startSec))
                append(":end=").append(fmt3(endSec))
                append(",setpts=PTS-STARTPTS[outv]")
            }
            if (hasAudio) {
                if (!video.isAudioOnly) append(";")
                append("[0:a:0]atrim=start=").append(fmt3(startSec))
                append(":end=").append(fmt3(endSec))
                append(",asetpts=PTS-STARTPTS[outa]")
            }
        }

        val argList = mutableListOf("-y", "-i", video.cachePath, "-filter_complex", filter)
        if (!video.isAudioOnly) {
            argList += listOf("-map", "[outv]")
            if (canX264) {
                argList += listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "18", "-pix_fmt", "yuv420p")
            } else {
                argList += listOf("-c:v", "mpeg4", "-q:v", "3")
            }
        }
        if (hasAudio) {
            argList += listOf("-map", "[outa]", "-c:a", "aac", "-b:a", "192k")
        }
        argList += listOf("-avoid_negative_ts", "make_zero")
        if (tempOutput.extension.equals("mp4", ignoreCase = true) || tempOutput.extension.equals("m4v", ignoreCase = true)) {
            argList += listOf("-movflags", "+faststart")
        }
        argList += tempOutput.absolutePath

        val rc = runFfmpegAsync(argList.toTypedArray(), totalMs, onProgress)
        return rc == 0 && tempOutput.exists() && tempOutput.length() > 0L
    }

    /**
     * Çoklu kesim için kare/milisaniye hassasiyetinde kesim ve birleştirme:
     * Her korunacak parça `trim`/`atrim` + `setpts=PTS-STARTPTS`/`asetpts=PTS-STARTPTS`
     * ile tam milisaniye sınırından kesilir ve `concat` filtresiyle tek geçişte birleştirilir.
     */
    private suspend fun buildMultiCutFrameAccurate(
        video: VideoFile,
        keep: List<TimeRange>,
        hasAudio: Boolean,
        tempOutput: File
    ): Boolean {
        if (keep.isEmpty()) return false
        if (video.isAudioOnly && !hasAudio) return false
        val totalMs = keep.sumOf { it.durationMs }.coerceAtLeast(1L)
        val canX264 = if (video.isAudioOnly) false else withContext(Dispatchers.IO) { hasLibx264() }

        val filter = buildString {
            val concatInputs = StringBuilder()
            keep.forEachIndexed { idx, r ->
                val s = fmt3(r.startMs / 1000.0)
                val e = fmt3(r.endMs / 1000.0)
                if (!video.isAudioOnly) {
                    append("[0:v:0]trim=start=").append(s).append(":end=").append(e)
                    append(",setpts=PTS-STARTPTS[v").append(idx).append("];")
                    concatInputs.append("[v").append(idx).append("]")
                }
                if (hasAudio) {
                    append("[0:a:0]atrim=start=").append(s).append(":end=").append(e)
                    append(",asetpts=PTS-STARTPTS[a").append(idx).append("];")
                    concatInputs.append("[a").append(idx).append("]")
                }
            }
            val vCount = if (video.isAudioOnly) 0 else 1
            val aCount = if (hasAudio) 1 else 0
            append(concatInputs)
            append("concat=n=").append(keep.size)
            append(":v=").append(vCount)
            append(":a=").append(aCount)
            if (vCount == 1) append("[outv]")
            if (aCount == 1) append("[outa]")
        }

        val argList = mutableListOf("-y", "-i", video.cachePath, "-filter_complex", filter)
        if (!video.isAudioOnly) {
            argList += listOf("-map", "[outv]")
            if (canX264) {
                argList += listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "18", "-pix_fmt", "yuv420p")
            } else {
                argList += listOf("-c:v", "mpeg4", "-q:v", "3")
            }
        }
        if (hasAudio) {
            argList += listOf("-map", "[outa]", "-c:a", "aac", "-b:a", "192k")
        }
        argList += listOf("-avoid_negative_ts", "make_zero")
        if (tempOutput.extension.equals("mp4", ignoreCase = true) || tempOutput.extension.equals("m4v", ignoreCase = true)) {
            argList += listOf("-movflags", "+faststart")
        }
        argList += tempOutput.absolutePath

        val rc = runFfmpegAsync(argList.toTypedArray(), totalMs) { pct ->
            trimProgress = pct.coerceIn(0, 98)
            MuxForegroundService.update(app, trimProgress, "Kare hassas kesim… %$trimProgress")
        }
        return rc == 0 && tempOutput.exists() && tempOutput.length() > 0L
    }

    /**
     * Hassas kesim: [startSec, keySec) arası videoyu libx264 ile yeniden kodlar, [keySec, endSec]
     * arasını kayıpsız kopyalar, ikisini MPEG-TS üzerinden (SPS/PPS satır içi) birleştirir, sonra
     * ses/altyazı/ek dosya/bölümleri kaynaktan kopyalayarak son dosyayı yazar.
     * Herhangi bir adım başarısız olursa false döner (çağıran klasik keyframe kesimine düşer).
     */
    private suspend fun smartCut(
        video: VideoFile,
        startSec: Double,
        keySec: Double,
        endSec: Double,
        tempOutput: File,
        onProgress: (Int) -> Unit
    ): Boolean {
        val dir = workDir()
        val stamp = System.currentTimeMillis()
        val head = File(dir, "head_$stamp.ts")
        val tail = File(dir, "tail_$stamp.ts")
        try {
            val keyFloor = Math.floor(keySec * 1000.0) / 1000.0
            val keyCeil = Math.ceil(keySec * 1000.0) / 1000.0
            val hasTail = keySec < endSec - 0.05
            val headEnd = if (hasTail) keyFloor else endSec
            val headDur = headEnd - startSec
            if (headDur < 0.02) return false
            val vMap = "0:${video.videoStreamIndex}"

            // 1) Baş parça: yeniden kodla (kısa, en fazla bir GOP)
            val headArgs = arrayOf(
                "-y", "-ss", fmt3(startSec), "-i", video.cachePath, "-t", fmt3(headDur),
                "-map", vMap, "-an", "-sn", "-dn",
                "-c:v", "libx264", "-preset", "veryfast", "-crf", "14", "-pix_fmt", "yuv420p",
                "-threads", "4", "-fps_mode", "passthrough",
                "-f", "mpegts", head.absolutePath
            )
            val rc1 = runFfmpegAsync(headArgs, (headDur * 1000).toLong()) { p -> onProgress(p * 40 / 100) }
            if (rc1 != 0 || !head.exists() || head.length() <= 0L) return false

            // 2) Kuyruk: keyframe'den itibaren kayıpsız kopya (zaman damgası baş parçanın devamına oturtulur)
            if (hasTail) {
                val tailDur = endSec - keyCeil
                val tailArgs = arrayOf(
                    "-y", "-ss", fmt3(keyCeil), "-i", video.cachePath, "-t", fmt3(tailDur),
                    "-map", vMap, "-an", "-sn", "-dn",
                    "-c:v", "copy", "-bsf:v", "h264_mp4toannexb",
                    "-output_ts_offset", fmt3(keyCeil - startSec),
                    "-f", "mpegts", tail.absolutePath
                )
                val rc2 = runFfmpegAsync(tailArgs, (tailDur * 1000).toLong()) { p -> onProgress(40 + p * 20 / 100) }
                if (rc2 != 0 || !tail.exists() || tail.length() <= 0L) return false
            }

            // 3) Birleştir + ses/altyazı/ekler/bölümler kaynaktan
            val videoInput = if (hasTail) "concat:${head.absolutePath}|${tail.absolutePath}" else head.absolutePath
            val total = endSec - startSec
            val finalArgList = mutableListOf(
                "-y",
                "-i", videoInput,
                "-ss", fmt3(startSec), "-i", video.cachePath,
                "-t", fmt3(total),
                "-map", "0:v:0", "-map", "1", "-map", "-1:v",
                "-map_metadata", "1", "-map_chapters", "1",
                "-c", "copy", "-disposition:v:0", "default",
                "-avoid_negative_ts", "make_zero"
            )
            if (tempOutput.extension.equals("mp4", ignoreCase = true) || tempOutput.extension.equals("m4v", ignoreCase = true)) {
                finalArgList += listOf("-movflags", "+faststart")
            }
            finalArgList += tempOutput.absolutePath
            val finalArgs = finalArgList.toTypedArray()
            val rc3 = runFfmpegAsync(finalArgs, (total * 1000).toLong()) { p -> onProgress(60 + p * 40 / 100) }
            return rc3 == 0 && tempOutput.exists() && tempOutput.length() > 0L
        } finally {
            runCatching { head.delete() }
            runCatching { tail.delete() }
        }
    }

    private suspend fun runFfmpegAsync(args: Array<String>, durationMs: Long, onProgress: (Int) -> Unit): Int? =
        suspendCancellableCoroutine { cont ->
            var lastPct = -1
            var lastReportMs = 0L
            val session = FFmpegKit.executeWithArgumentsAsync(
                args,
                { completedSession -> val rc = completedSession.returnCode?.value; if (cont.isActive) cont.resume(rc) },
                null
            ) { stats ->
                if (durationMs > 0) {
                    val pct = ((stats.time.toFloat() / durationMs) * 100f).toInt().coerceIn(0, 100)
                    val now = SystemClock.elapsedRealtime()
                    if (pct != lastPct && (now - lastReportMs >= 500L || pct >= 100)) {
                        lastPct = pct
                        lastReportMs = now
                        viewModelScope.launch { onProgress(pct) }
                    }
                }
            }
            cont.invokeOnCancellation { runCatching { session.cancel() } }
        }

    private fun copyUriToCache(uri: Uri, fileName: String): String? =
        InputAccess.acquire(app, uri, workDir(), fileName, needChildRead = false)

    private fun extensionFromName(n: String): String {
        val d = n.lastIndexOf('.')
        return if (d < 0 || d == n.length - 1) "" else n.substring(d + 1).lowercase().filter { it.isLetterOrDigit() }
    }

    private fun mimeTypeFor(fileName: String): String = when (extensionFromName(fileName)) {
        "mkv" -> "video/x-matroska"
        "mp4", "m4v" -> "video/mp4"
        "mov" -> "video/quicktime"
        "avi" -> "video/x-msvideo"
        "webm" -> "video/webm"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "aac" -> "audio/aac"
        "opus", "ogg", "oga" -> "audio/ogg"
        "flac" -> "audio/flac"
        "wav" -> "audio/x-wav"
        "mka" -> "audio/x-matroska"
        else -> "video/*"
    }

    private fun triggerMediaScan(docUri: Uri, mimeType: String) {
        try {
            val docId = android.provider.DocumentsContract.getDocumentId(docUri)
            val parts = docId.split(":", limit = 2)
            if (parts.size == 2 && parts[0].equals("primary", ignoreCase = true)) {
                val realPath = "${android.os.Environment.getExternalStorageDirectory().absolutePath}/${parts[1]}"
                if (File(realPath).exists()) {
                    android.media.MediaScannerConnection.scanFile(app, arrayOf(realPath), arrayOf(mimeType), null)
                }
            }
        } catch (_: Exception) { }
    }

    companion object {
        private const val MIN_GAP_MS = 100L
        /** Çoklu kesimde bir kesim aralığının en kısa süresi. */
        private const val MIN_CUT_MS = 200L
        /** Çoklu kesimde korunacak bir parçanın en kısa süresi (daha kısalar atlanır). */
        private const val MIN_SEGMENT_MS = 120L
        /** Makas ile eklenen yeni kesim aralığının varsayılan uzunluğu (10 sn). */
        private const val DEFAULT_CUT_LENGTH_MS = 10_000L
        /** Makas, seçili aralığı kesim olarak eklemek için en az bu süreyi ister. */
        private const val MIN_SELECTION_MS = 500L
        /** Boyuta göre bölmede kabul edilen en küçük parça boyu (20 MB). */
        private const val MIN_SPLIT_BYTES = 20L * 1024L * 1024L
        /** Tek işlemde üretilebilecek en fazla parça sayısı (yanlış yazım koruması). */
        private const val MAX_SPLIT_PARTS = 60
        /** Segment muxer'ın güvenle böldüğü konteynerler. */
        private val SPLIT_EXTS = setOf("mkv", "mp4", "mov", "ts")
        /** libx264 varlığının cihazda bir kez ölçülüp saklandığı anahtar. */
        private const val KEY_X264 = "has_libx264"
        private val MEDIA_EXTS = setOf(
            "mkv", "mp4", "m4v", "mov", "avi", "webm", "ts", "m2ts", "mts", "flv", "wmv", "3gp", "mpg", "mpeg",
            "mp3", "m4a", "aac", "opus", "ogg", "oga", "flac", "wav", "wma", "mka", "ac3", "eac3", "dts"
        )
    }
}
