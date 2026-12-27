package uk.deprec.drsmobile

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.common.ParserException
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.time.YearMonth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

@UnstableApi
class PlaybackService : MediaLibraryService() {
    private val app get() = application as DrsApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var player: ExoPlayer
    private lateinit var session: MediaLibrarySession
    private lateinit var prefetcher: Prefetcher
    private val searchResults = HashMap<String, List<MediaItem>>()

    // What was playing a moment ago, for saving positions across transitions.
    private var lastPath: String? = null
    private var lastPos = 0L
    private var lastDur = 0L
    private var bufferLevel = -1
    private var retry: Job? = null

    override fun onCreate() {
        super.onCreate()
        val upstream = OkHttpDataSource.Factory(app.http.client)
        val cached = CacheDataSource.Factory()
            .setCache(app.cache)
            .setUpstreamDataSourceFactory(upstream)
            // Read-only: the Prefetcher is the only cache writer, so player and prefetcher never contend for span locks.
            .setCacheWriteDataSinkFactory(null)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val dataSource = DefaultDataSource.Factory(this, cached) // file:// for downloads, cache+http otherwise
        val extractors = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)
        val sources = DefaultMediaSourceFactory(dataSource, extractors).setLoadErrorHandlingPolicy(PatientRetryPolicy())

        val loadControl = DefaultLoadControl.Builder()
            // Keep up to 10 minutes in RAM; start fast. Disk prefetch (Prefetcher) does the heavy lifting.
            .setBufferDurationsMs(120_000, 600_000, 2_000, 4_000)
            .setTargetBufferBytes(48 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(sources)
            .setLoadControl(loadControl)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(15_000)
            .setSeekForwardIncrementMs(30_000)
            .build()
        player.addListener(listener)

        prefetcher = Prefetcher(app, scope)

        val open = PendingIntent.getActivity(
            this, 0, Intent(this, uk.deprec.drsmobile.ui.MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        session = MediaLibrarySession.Builder(this, player, callback).setSessionActivity(open).build()

        scope.launch {
            while (isActive) {
                delay(2_000)
                trackProgress(persist = true)
                showBuffer()
            }
        }
        // Positions are saved every 2 s; tell Android Auto only when the "Continue listening" list itself changes.
        scope.launch {
            app.positions.version.map { app.browse(app.index.awaitLoaded(), Ids.CONTINUE).map { it.id } }
                .distinctUntilChanged()
                .collect { session.notifyChildrenChanged(Ids.CONTINUE, it.size, null) }
        }
        // New recordings found: refresh the lists Android Auto may be showing.
        scope.launch {
            app.index.awaitLoaded()
            app.index.state.map { it.version }.distinctUntilChanged().drop(1).collect {
                val tree = app.index.current
                val months = Latest.folders(tree.entries, YearMonth.now())
                val ids = listOf(Ids.ROOT, Ids.YEARS, Ids.CLONE) + months.flatMap { m ->
                    listOf(Ids.dir(Paths.parent(m)), Ids.dir(m)) + tree.children(Ids.dir(m)).filterIsInstance<Node.Folder>().map { it.id }
                }
                for (id in ids.distinct()) session.notifyChildrenChanged(id, tree.children(id).size, null)
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        trackProgress(persist = true)
        saveQueue()
        scope.cancel()
        session.release()
        player.release()
        super.onDestroy()
    }

    // ---- positions, auto-delete, prefetch ----

    private fun trackProgress(persist: Boolean) {
        val path = player.currentMediaItem?.mediaId?.let(Ids::trackPath) ?: return
        if (player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED) return
        lastPath = path
        lastPos = player.currentPosition
        lastDur = player.duration.takeIf { it != C.TIME_UNSET } ?: 0
        if (persist && player.isPlaying) app.positions.save(path, lastPos, lastDur)
    }

    /** Android Auto has no buffer bar, so show the level as a custom action icon that fills up (also in the media notification). */
    private fun showBuffer() {
        val path = player.currentMediaItem?.mediaId?.let(Ids::trackPath)
        val dur = player.duration
        val level = if (path == null || dur == C.TIME_UNSET) 0
        else Buffered.level(app.bufferedTo(path, player.currentPosition, dur, player.bufferedPosition), dur)
        if (level == bufferLevel) return
        bufferLevel = level
        session.setCustomLayout(
            listOf(
                CommandButton.Builder(CommandButton.ICON_UNDEFINED)
                    .setCustomIconResId(BUFFER_ICONS[level])
                    .setDisplayName(if (level == Buffered.LEVELS) "Fully buffered" else "Buffered ${level * 100 / Buffered.LEVELS} %")
                    .setSessionCommand(BUFFER_COMMAND)
                    .build()
            )
        )
    }

    private fun finished(path: String) {
        app.positions.markFinished(path)
        if (app.downloads.isDownloaded(path)) app.downloads.delete(path) // "delete after complete playback, no questions asked"
    }

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val prev = lastPath
            if (prev != null && prev != mediaItem?.mediaId?.let(Ids::trackPath)) {
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) finished(prev)
                else app.positions.save(prev, lastPos, lastDur)
            }
            lastPath = mediaItem?.mediaId?.let(Ids::trackPath)
            lastPos = 0
            val path = lastPath
            if (path != null && (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)) {
                val at = app.positions.resumeAt(path)
                if (at > 0 && player.currentPosition < at - 5_000) player.seekTo(at)
            }
            saveQueue()
            prefetcher.update(player)
            fetchArt()
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED) {
                player.currentMediaItem?.mediaId?.let(Ids::trackPath)?.let(::finished)
                lastPath = null
            }
            if (state == Player.STATE_READY) prefetcher.update(player)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying && player.playbackState != Player.STATE_ENDED) {
                trackProgress(persist = false)
                lastPath?.let { app.positions.save(it, lastPos, lastDur) }
            }
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) prefetcher.update(player)
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.w(TAG, "player error", error)
            val idx = player.currentMediaItemIndex
            val item = player.currentMediaItem ?: return
            val path = Ids.trackPath(item.mediaId) ?: return
            val pos = player.currentPosition
            retry?.cancel()
            // The server doesn't have (or won't serve) this file: retrying is pointless, go on with the queue.
            if (error.isGone) {
                if (player.hasNextMediaItem()) { player.seekToNextMediaItem(); player.prepare() }
                return
            }
            // A deleted download, or a network failure the retry policy gave up on: rebuild the item and carry on.
            retry = scope.launch {
                delay(if (error.cause is FileNotFoundException) 0 else 3_000)
                // Something else was picked meanwhile (or this item already restarted): hands off the queue.
                if (player.playerError == null || player.currentMediaItemIndex != idx || player.currentMediaItem?.mediaId != item.mediaId) return@launch
                player.replaceMediaItem(idx, playable(path) ?: return@launch)
                player.seekTo(idx, pos)
                player.prepare()
            }
        }
    }

    /** Find cover art for the current and next track; attach it to the item's metadata only (same URI → no rebuffering). */
    private fun fetchArt() {
        val idx = player.currentMediaItemIndex
        if (idx == C.INDEX_UNSET) return
        for (i in listOf(idx, idx + 1)) {
            if (i >= player.mediaItemCount) continue
            val item = player.getMediaItemAt(i)
            if (item.mediaMetadata.artworkUri != null) continue
            val title = Ids.trackPath(item.mediaId)?.let { TrackInfo.of(it).title } ?: continue
            scope.launch {
                val url = app.artwork.lookup(title) ?: return@launch
                val at = (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).mediaId == item.mediaId } ?: return@launch
                val cur = player.getMediaItemAt(at)
                if (cur.mediaMetadata.artworkUri != null) return@launch
                player.replaceMediaItem(at, cur.buildUpon()
                    .setMediaMetadata(cur.mediaMetadata.buildUpon().setArtworkUri(app.artwork.uri(url)).build()).build())
            }
        }
    }

    private fun saveQueue() {
        val paths = (0 until player.mediaItemCount).mapNotNull { Ids.trackPath(player.getMediaItemAt(it).mediaId) }
        getSharedPreferences("queue", MODE_PRIVATE).edit()
            .putString("paths", paths.joinToString("\n"))
            .putInt("index", player.currentMediaItemIndex)
            .apply()
    }

    // ---- media items ----

    private fun Node.toMediaItem(): MediaItem = when (this) {
        is Node.Folder -> MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder().setTitle(title).setSubtitle(subtitle)
                    .setIsBrowsable(true).setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build()
            ).build()
        is Node.Track -> trackItem(this)
    }

    private fun trackItem(t: Node.Track): MediaItem {
        val local = app.downloads.file(t.path)
        val p = app.positions.get(t.path)
        val extras = Bundle().apply {
            if (p != null && !p.finished && p.positionMs > 0) {
                putInt(MediaConstants.EXTRAS_KEY_COMPLETION_STATUS, MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_PARTIALLY_PLAYED)
                putDouble(MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE, p.fraction.toDouble())
            } else if (p?.finished == true) {
                putInt(MediaConstants.EXTRAS_KEY_COMPLETION_STATUS, MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_FULLY_PLAYED)
            }
        }
        return MediaItem.Builder()
            .setMediaId(t.id)
            .setUri(if (local.exists()) android.net.Uri.fromFile(local) else android.net.Uri.parse(app.http.url(t.path)))
            .setCustomCacheKey(t.path)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(t.title)
                    .setArtist(listOf(t.info.date, t.info.time).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { Paths.name(Paths.parent(t.path)) })
                    .setSubtitle(t.subtitle)
                    .setAlbumTitle(Paths.parent(t.path).trim('/'))
                    .setIsBrowsable(false).setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
                    .setArtworkUri(app.artwork.cached(t.title)?.let(app.artwork::uri))
                    .setExtras(extras)
                    .build()
            ).build()
    }

    private fun playable(path: String): MediaItem? = app.index.current.track(path)?.let(::trackItem)

    private suspend fun resolve(items: List<MediaItem>): MutableList<MediaItem> {
        val tree = app.index.awaitLoaded()
        val out = ArrayList<MediaItem>()
        for (it in items) {
            val q = it.requestMetadata.searchQuery
            if (q != null && Ids.trackPath(it.mediaId) == null) { // voice: "play <x> on drsMOBILE"
                out += searchAll(tree, q).take(50).map(::trackItem)
                continue
            }
            Ids.trackPath(it.mediaId)?.let { p -> tree.track(p)?.let { t -> out += trackItem(t) } }
        }
        return out
    }

    private fun searchAll(tree: Tree, q: String) = tree.search(q, years = false) + tree.search(q, years = true)

    private val callback = object : MediaLibrarySession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
            MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(
                    MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon().add(BUFFER_COMMAND).build()
                ).build()

        /** Tapping the buffer indicator restarts the prefetch if it isn't running. */
        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand != BUFFER_COMMAND) return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
            prefetcher.update(player)
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            app.scanLatest()
            val extras = Bundle().apply {
                putBoolean("android.media.browse.SEARCH_SUPPORTED", true)
                putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
                putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
            }
            val root = MediaItem.Builder().setMediaId(Ids.ROOT)
                .setMediaMetadata(MediaMetadata.Builder().setTitle("drsMOBILE").setIsBrowsable(true).setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build()).build()
            return Futures.immediateFuture(LibraryResult.ofItem(root, LibraryParams.Builder().setExtras(extras).build()))
        }

        override fun onGetChildren(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String,
            page: Int, pageSize: Int, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            val all = app.browse(app.index.awaitLoaded(), parentId).map { it.toMediaItem() }
            LibraryResult.ofItemList(page(all, page, pageSize), params)
        }

        override fun onGetItem(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = scope.future {
            val tree = app.index.awaitLoaded()
            val item = Ids.trackPath(mediaId)?.let { tree.track(it) }?.let(::trackItem)
                ?: Node.Folder(mediaId, tree.title(mediaId), "").toMediaItem()
            LibraryResult.ofItem(item, null)
        }

        override fun onSearch(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> = scope.future {
            val items = searchAll(app.index.awaitLoaded(), query).take(200).map(::trackItem)
            searchResults[query] = items
            session.notifySearchResultChanged(browser, query, items.size, params)
            LibraryResult.ofVoid()
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String,
            page: Int, pageSize: Int, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            val items = searchResults[query] ?: searchAll(app.index.awaitLoaded(), query).take(200).map(::trackItem)
            LibraryResult.ofItemList(page(items, page, pageSize), params)
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = scope.future { resolve(mediaItems) }

        override fun onSetMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>,
            startIndex: Int, startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            val tree = app.index.awaitLoaded()
            var items = mediaItems.toList()
            var start = if (startIndex == C.INDEX_UNSET) 0 else startIndex
            // Android Auto picks one track: queue up the rest of its folder so next/previous work in the car.
            val single = items.singleOrNull()?.mediaId?.let(Ids::trackPath)
            if (single != null && controller.packageName != packageName) {
                val siblings = tree.children(tree.parentId(single)).filterIsInstance<Node.Track>()
                val i = siblings.indexOfFirst { it.path == single }
                if (i >= 0) { items = siblings.map { MediaItem.Builder().setMediaId(it.id).build() }; start = i }
            }
            val resolved = resolve(items)
            start = start.coerceIn(0, (resolved.size - 1).coerceAtLeast(0))
            val pos = if (startPositionMs != C.TIME_UNSET) startPositionMs
            else resolved.getOrNull(start)?.mediaId?.let(Ids::trackPath)?.let { app.positions.resumeAt(it) } ?: 0
            MediaSession.MediaItemsWithStartPosition(resolved, start, pos)
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            val prefs = getSharedPreferences("queue", MODE_PRIVATE)
            val paths = prefs.getString("paths", "").orEmpty().split('\n').filter { it.isNotEmpty() }
            val items = resolve(paths.map { MediaItem.Builder().setMediaId(Ids.track(it)).build() })
            if (items.isEmpty()) throw UnsupportedOperationException("nothing to resume")
            val start = prefs.getInt("index", 0).coerceIn(0, (items.size - 1).coerceAtLeast(0))
            val pos = items.getOrNull(start)?.mediaId?.let(Ids::trackPath)?.let { app.positions.resumeAt(it) } ?: 0
            MediaSession.MediaItemsWithStartPosition(items, start, pos)
        }
    }

    private fun page(all: List<MediaItem>, page: Int, pageSize: Int): ImmutableList<MediaItem> {
        val from = page.toLong() * pageSize
        if (from >= all.size || pageSize <= 0) return if (page == 0) ImmutableList.copyOf(all) else ImmutableList.of()
        val to = minOf(all.size.toLong(), from + pageSize).toInt()
        return ImmutableList.copyOf(all.subList(from.toInt(), to))
    }

    companion object {
        private const val TAG = "PlaybackService"
        private val BUFFER_COMMAND = SessionCommand("uk.deprec.drsmobile.BUFFER", Bundle.EMPTY)
        private val BUFFER_ICONS = intArrayOf(
            R.drawable.ic_buffer_0, R.drawable.ic_buffer_1, R.drawable.ic_buffer_2, R.drawable.ic_buffer_3, R.drawable.ic_buffer_4,
            R.drawable.ic_buffer_5, R.drawable.ic_buffer_6, R.drawable.ic_buffer_7, R.drawable.ic_buffer_8,
        )
    }
}

/** HTTP 404/410 anywhere in the cause chain: the file is not there, as opposed to a network or login problem. */
@get:UnstableApi
val Throwable.isGone: Boolean
    get() = generateSequence(this) { it.cause }.any { it is HttpDataSource.InvalidResponseCodeException && it.responseCode in GONE }
val GONE = setOf(404, 410)

/** Retry network failures forever (with back-off) so a tunnel or dead spot just means "buffering", never an error. */
@UnstableApi
class PatientRetryPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getMinimumLoadableRetryCount(dataType: Int) = Int.MAX_VALUE

    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val e = info.exception
        if (e is ParserException || e is FileNotFoundException) return C.TIME_UNSET
        if (e is HttpDataSource.InvalidResponseCodeException && e.responseCode in 400..499) return C.TIME_UNSET
        return minOf(1_000L * info.errorCount, 5_000L)
    }
}
