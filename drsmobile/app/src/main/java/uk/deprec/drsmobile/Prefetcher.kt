package uk.deprec.drsmobile

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.okhttp.OkHttpDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Dispatcher

/**
 * Downloads the whole current track into the disk cache, starting at the playback position,
 * then the beginning of the next track. With a fast link the cache runs minutes ahead of
 * playback, so spotty coverage in the car doesn't interrupt the audio.
 */
@UnstableApi
class Prefetcher(private val app: DrsApp, private val scope: CoroutineScope) {
    private var job: Job? = null
    private var key: String? = null

    /** Call on the main thread whenever the current item or position changes. */
    fun update(player: Player) {
        val cur = player.currentMediaItem ?: return
        val path = Ids.trackPath(cur.mediaId) ?: return
        val next = if (player.hasNextMediaItem()) player.getMediaItemAt(player.nextMediaItemIndex).mediaId.let(Ids::trackPath) else null
        val size = app.index.current.track(path)?.size ?: 0
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: app.positions.get(path)?.durationMs ?: 0
        val startByte = if (size > 0 && dur > 0) (size * (player.currentPosition.toDouble() / dur)).toLong() - 1_000_000 else 0
        val k = "$path|$next|${startByte / 20_000_000}" // restart only on a new track or a big seek
        if (k == key && job?.isActive == true) return
        key = k
        job?.cancel()
        job = scope.launch(Dispatchers.IO) {
            if (!app.downloads.isDownloaded(path)) {
                if (startByte in 1 until size) cache(path, startByte, C.LENGTH_UNSET.toLong())
                cache(path, 0, C.LENGTH_UNSET.toLong())
            }
            if (next != null && !app.downloads.isDownloaded(next)) cache(next, 0, NEXT_BYTES)
        }
    }

    private suspend fun cache(path: String, position: Long, length: Long) {
        var failures = 0
        while (currentCoroutineContext().isActive) {
            // Own dispatcher per attempt, so cancelling aborts the socket even mid-read on a slow link.
            val calls = Dispatcher()
            val client = app.http.client.newBuilder().dispatcher(calls).build()
            val ds = CacheDataSource.Factory()
                .setCache(app.cache)
                .setUpstreamDataSourceFactory(OkHttpDataSource.Factory(client))
                .setCacheWriteDataSinkFactory(app.cacheSink)
                .createDataSource()
            val spec = DataSpec.Builder().setUri(app.http.url(path)).setKey(path).setPosition(position).setLength(length).build()
            var lastLog = 0L
            val t0 = System.currentTimeMillis()
            val writer = CacheWriter(ds, spec, null) { len, cached, _ ->
                if (cached - lastLog >= 10_000_000) { lastLog = cached; Log.i(TAG, "prefetch ${Paths.name(path)} ${cached / 1_000_000}/${len / 1_000_000} MB") }
            }
            Log.i(TAG, "prefetch start ${Paths.name(path)} @$position")
            try {
                suspendCancellableCoroutine { cont ->
                    thread(name = "prefetch", isDaemon = true) {
                        try { writer.cache(); cont.resume(Unit) } catch (e: Throwable) { cont.resumeWithException(e) }
                    }
                    cont.invokeOnCancellation { writer.cancel(); calls.cancelAll() }
                }
                Log.i(TAG, "prefetch done ${Paths.name(path)} in ${(System.currentTimeMillis() - t0) / 1000}s")
                return
            } catch (e: IOException) {
                if (!currentCoroutineContext().isActive) return
                failures++
                Log.d(TAG, "prefetch $path retry $failures: ${e.message}")
                delay(minOf(2_000L * failures, 15_000L))
            }
        }
    }

    companion object {
        private const val TAG = "Prefetcher"
        private const val NEXT_BYTES = 16L * 1024 * 1024
    }
}
