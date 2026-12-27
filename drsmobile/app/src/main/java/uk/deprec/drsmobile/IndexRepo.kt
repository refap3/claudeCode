package uk.deprec.drsmobile

import android.content.Context
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.time.YearMonth
import java.util.concurrent.atomic.AtomicLong

data class IndexState(
    val busy: Boolean = false,
    val tracks: Int = 0,
    val lastFull: Long = 0,
    val lastRefresh: Long = 0,
    val error: String? = null,
    val version: Int = 0,
)

/** Cached copy of the server's directory tree. Browse, search and Android Auto all read from it. */
class IndexRepo(context: Context, private val http: Http) {
    private val file = File(context.filesDir, "index.tsv")
    private val mutex = Mutex()

    @Volatile private var tree = Tree(emptyList())
    private val _state = MutableStateFlow(IndexState())
    val state: StateFlow<IndexState> = _state

    val current: Tree get() = tree

    private val loaded = CompletableDeferred<Unit>()
    /** Suspends until the on-disk index has been read (Android Auto may ask for folders right after a cold start). */
    suspend fun awaitLoaded(): Tree { loaded.await(); return tree }

    suspend fun loadFromDisk() = withContext(Dispatchers.IO) {
        try { readDisk() } finally { loaded.complete(Unit) }
    }

    private fun readDisk() {
        if (!file.exists()) return
        var lastFull = 0L
        val list = ArrayList<Entry>(8000)
        file.forEachLine { line ->
            when {
                line.startsWith("#full=") -> lastFull = line.substring(6).toLongOrNull() ?: 0
                line.startsWith("D\t") -> list += Entry(line.substring(2), true, 0)
                line.startsWith("F\t") -> {
                    val p = line.split('\t')
                    if (p.size >= 3) list += Entry(p[1], false, p[2].toLongOrNull() ?: 0)
                }
            }
        }
        publish(list, lastFull, file.lastModified(), null)
    }

    /** Full crawl if [forceFull] or the last full crawl is older than a week; else only CLONE, the newest year and the special folders. */
    suspend fun refresh(forceFull: Boolean = false) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val old = tree
            val full = forceFull || old.entries.isEmpty() || System.currentTimeMillis() - _state.value.lastFull > WEEK
            _state.value = _state.value.copy(busy = true, error = null)
            try {
                val result: List<Entry>
                val lastFull: Long
                if (full) {
                    result = crawl(listOf("/"))
                    if (result.none { !it.isDir && Paths.isAudio(it.path) }) throw IOException("Server returned no recordings")
                    lastFull = System.currentTimeMillis()
                } else {
                    val top = list("/")
                    val oldTops = old.entries.filter { it.isDir && it.path.count { c -> c == '/' } == 2 }.map { it.path }.toSet()
                    val newestYear = top.filter { it.isDir && Paths.isYearTop(Paths.top(it.path)) }.maxOfOrNull { it.path }
                    val roots = top.filter { e ->
                        e.isDir && (!Paths.isYearTop(Paths.top(e.path)) || e.path == newestYear || e.path !in oldTops)
                    }.map { it.path }
                    val fresh = crawl(roots)
                    val kept = old.entries.filter { e ->
                        e.path.count { it == '/' } > (if (e.isDir) 2 else 1) &&       // not a top-level entry
                            roots.none { r -> e.path.startsWith(r) } &&                 // not inside a re-crawled root
                            top.any { t -> t.isDir && e.path.startsWith(t.path) }       // its top folder still exists
                    }
                    result = top + kept + fresh
                    lastFull = _state.value.lastFull
                }
                save(result, lastFull)
                publish(result, lastFull, System.currentTimeMillis(), null)
            } catch (e: CancellationException) {
                _state.value = _state.value.copy(busy = false)
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "refresh failed", e)
                _state.value = _state.value.copy(busy = false, error = e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private val lastScan = AtomicLong(-SCAN_PAUSE)

    /**
     * Lists only the latest month of the years and of CLONE, where new recordings arrive (2 requests). Called whenever the
     * app is opened or Android Auto connects, at most once a minute. Fails silently: the cached index stays as it is.
     */
    suspend fun scanLatest() {
        loaded.await()
        val now = SystemClock.elapsedRealtime()
        val last = lastScan.get()
        if (now - last < SCAN_PAUSE || !lastScan.compareAndSet(last, now)) return
        mutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    val old = tree.entries
                    var list = old
                    for (dir in Latest.folders(old, YearMonth.now())) {
                        val known = old.any { it.path == dir }
                        val fresh = try { crawl(listOf(dir)) } catch (e: IOException) { if (known) throw e else continue }
                        if (fresh.isNotEmpty()) list = Latest.merge(list, dir, fresh)
                    }
                    Log.i(TAG, "latest month scanned: ${list.size - old.size} new entries")
                    if (list.toSet() != old.toSet()) {
                        save(list, _state.value.lastFull)
                        publish(list, _state.value.lastFull, System.currentTimeMillis(), null)
                    } else if (old.isNotEmpty()) {
                        _state.value = _state.value.copy(lastRefresh = System.currentTimeMillis(), error = null)
                    }
                } catch (e: IOException) {
                    Log.w(TAG, "scan of the latest month failed", e)
                    lastScan.set(-SCAN_PAUSE) // offline: try again next time
                }
            }
        }
    }

    private fun publish(list: List<Entry>, lastFull: Long, lastRefresh: Long, error: String?) {
        tree = Tree(list)
        _state.value = IndexState(false, tree.trackCount, lastFull, lastRefresh, error, _state.value.version + 1)
    }

    private fun save(list: List<Entry>, lastFull: Long) {
        val tmp = File(file.path + ".tmp")
        tmp.bufferedWriter().use { w ->
            w.write("#full=$lastFull\n")
            for (e in list) {
                if (e.isDir) w.write("D\t${e.path}\n") else w.write("F\t${e.path}\t${e.size}\n")
            }
        }
        tmp.renameTo(file)
    }

    /** Recursive crawl of [roots] (their contents, not the roots themselves), 8 requests in parallel. Any failure aborts. */
    private suspend fun crawl(roots: List<String>): List<Entry> = coroutineScope {
        val sem = Semaphore(8)
        val out = ArrayList<Entry>()
        var level = roots
        while (level.isNotEmpty()) {
            val lists = level.map { d -> async { sem.withPermit { list(d) } } }.awaitAll()
            val next = ArrayList<String>()
            for (l in lists) for (e in l) { out += e; if (e.isDir) next += e.path }
            level = next
        }
        out
    }

    private fun list(dir: String): List<Entry> {
        val req = Request.Builder().url(http.url(dir)).build()
        http.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code} for $dir")
            val ct = r.header("Content-Type") ?: ""
            if (!ct.contains("html")) throw IOException("Not a listing ($ct) – check Cloudflare token")
            return Listing.parse(r.body!!.string()).filter { it.path.startsWith(dir) && it.path != dir }
        }
    }

    companion object {
        private const val TAG = "IndexRepo"
        private const val SCAN_PAUSE = 60_000L
        private const val WEEK = 7L * 24 * 3600 * 1000
    }
}
