package uk.deprec.drsmobile

import android.app.Application
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

@UnstableApi
class DrsApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var settings: Settings; private set
    lateinit var http: Http; private set
    lateinit var index: IndexRepo; private set
    lateinit var positions: Positions; private set
    lateinit var downloads: Downloads; private set
    /** Lazy: [ArtProvider] may be asked before [onCreate] has run. */
    val artwork by lazy { Artwork(this) }

    /** Streaming cache: the prefetcher fills it ahead of playback so dead spots don't stop audio. */
    val cache: SimpleCache by lazy {
        SimpleCache(File(cacheDir, "media"), LeastRecentlyUsedCacheEvictor(CACHE_BYTES), StandaloneDatabaseProvider(this)).also { c ->
            // Entries without a stored total length (written before v1.3) would play with an unknown duration: refetch them.
            c.keys.toList().filter { ContentMetadata.getContentLength(c.getContentMetadata(it)) <= 0 }.forEach(c::removeResource)
        }
    }

    /** Writes in committed 2 MB fragments, so prefetched data is readable while the rest still downloads. */
    val cacheSink: CacheDataSink.Factory by lazy { CacheDataSink.Factory().setCache(cache).setFragmentSize(2L * 1024 * 1024) }

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        http = Http(settings)
        index = IndexRepo(this, http)
        positions = Positions(this)
        downloads = Downloads(this)
        scope.launch {
            index.loadFromDisk()
            if (settings.credentials.value.complete) {
                index.scanLatest() // new recordings first, the wider update takes longer
                index.refresh()
            }
        }
        scope.launch(Dispatchers.IO) { runCatching { downloads.cleanup() } }
    }

    /** Looks for new recordings; called whenever the app is opened or Android Auto connects. */
    fun scanLatest() {
        if (settings.credentials.value.complete) scope.launch { index.scanLatest() }
    }

    /** [Tree.children] plus the position-dependent "Continue listening" folder. */
    fun browse(tree: Tree, id: String): List<Node> =
        if (id == Ids.CONTINUE) positions.unfinished().asSequence().mapNotNull(tree::track).take(CONTINUE_MAX).toList()
        else tree.children(id)

    companion object {
        const val CONTINUE_MAX = 20
        const val CACHE_BYTES = 2L * 1024 * 1024 * 1024
    }
}
