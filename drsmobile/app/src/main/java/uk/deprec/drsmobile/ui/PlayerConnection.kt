package uk.deprec.drsmobile.ui

import android.content.ComponentName
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import uk.deprec.drsmobile.DrsApp
import uk.deprec.drsmobile.Ids
import uk.deprec.drsmobile.PlaybackService
import uk.deprec.drsmobile.bufferedTo

data class QueueEntry(val path: String, val title: String, val subtitle: String)

data class PlayerUi(
    val connected: Boolean = false,
    val title: String = "",
    val subtitle: String = "",
    val currentPath: String? = null,
    val isPlaying: Boolean = false,
    val buffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    /** End of the gap-free buffered range (RAM + disk cache), or the full duration for a downloaded track. */
    val bufferedMs: Long = 0,
    val hasPrev: Boolean = false,
    val hasNext: Boolean = false,
    val queue: List<QueueEntry> = emptyList(),
    val index: Int = -1,
    val error: String? = null,
)

/** Thin wrapper around a MediaController bound to [PlaybackService]. */
@UnstableApi
class PlayerConnection(private val app: DrsApp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var controller: MediaController? = null
    private val _ui = MutableStateFlow(PlayerUi())
    val ui: StateFlow<PlayerUi> = _ui

    init {
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val future = MediaController.Builder(app, token).buildAsync()
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = refresh()
            })
            refresh()
        }, MoreExecutors.directExecutor())
        scope.launch {
            while (isActive) {
                val u = _ui.value
                val active = u.isPlaying || u.buffering
                delay(if (active) 500 else 2_000)
                // While paused the prefetcher keeps loading: follow it until the track is complete.
                if (active || (u.currentPath != null && u.bufferedMs < u.durationMs)) refresh()
            }
        }
    }

    private fun refresh() {
        val c = controller ?: return
        val md = c.mediaMetadata
        val path = c.currentMediaItem?.mediaId?.let(Ids::trackPath)
        val dur = c.duration.takeIf { it != C.TIME_UNSET } ?: 0
        _ui.value = PlayerUi(
            connected = true,
            title = md.title?.toString().orEmpty(),
            subtitle = md.subtitle?.toString() ?: md.artist?.toString().orEmpty(),
            currentPath = path,
            isPlaying = c.isPlaying,
            buffering = c.playbackState == Player.STATE_BUFFERING,
            positionMs = c.currentPosition,
            durationMs = dur,
            bufferedMs = if (path == null) 0 else app.bufferedTo(path, c.currentPosition, dur, c.bufferedPosition),
            hasPrev = c.hasPreviousMediaItem(),
            hasNext = c.hasNextMediaItem(),
            queue = (0 until c.mediaItemCount).map { i ->
                val it = c.getMediaItemAt(i)
                QueueEntry(Ids.trackPath(it.mediaId).orEmpty(), it.mediaMetadata.title?.toString().orEmpty(), it.mediaMetadata.subtitle?.toString().orEmpty())
            },
            index = c.currentMediaItemIndex,
            error = c.playerError?.let { it.errorCodeName },
        )
    }

    private fun items(paths: List<String>) = paths.map { MediaItem.Builder().setMediaId(Ids.track(it)).build() }

    /** Replace the queue with [paths] and start at [start] (resume position chosen by the service). */
    fun play(paths: List<String>, start: Int = 0) {
        val c = controller ?: return
        if (paths.isEmpty()) return
        c.setMediaItems(items(paths), start, C.TIME_UNSET)
        c.prepare()
        c.play()
    }

    fun enqueue(paths: List<String>) {
        val c = controller ?: return
        val wasEmpty = c.mediaItemCount == 0
        c.addMediaItems(items(paths))
        if (wasEmpty) { c.prepare(); c.play() }
    }

    fun toggle() { controller?.let { if (it.isPlaying) it.pause() else { if (it.playbackState == Player.STATE_IDLE) it.prepare(); it.play() } } }
    fun next() { controller?.seekToNextMediaItem() }
    fun prev() { controller?.seekToPreviousMediaItem() }
    fun seekTo(ms: Long) { controller?.seekTo(ms) }
    fun skip(deltaMs: Long) { controller?.let { it.seekTo((it.currentPosition + deltaMs).coerceAtLeast(0)) } }
    fun jumpTo(index: Int) { controller?.let { it.seekTo(index, C.TIME_UNSET); it.play() } }
    fun removeAt(index: Int) { controller?.removeMediaItem(index) }

    fun release() { scope.cancel(); controller?.release() }
}
