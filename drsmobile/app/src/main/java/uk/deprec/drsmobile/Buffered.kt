package uk.deprec.drsmobile

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.ContentMetadata

/** How far a track can play on without the network: the player's RAM buffer plus the prefetched disk cache. */
object Buffered {
    /** Number of filled segments of the Android Auto indicator; only a track buffered to its end gets all of them. */
    const val LEVELS = 8

    /**
     * End of the gap-free buffered range that contains [posMs], in ms. The archive is constant bitrate, so bytes map linearly to time.
     * [cachedFrom] returns the gap-free cached byte count from an offset on (≤ 0 if that byte is not cached).
     */
    fun endMs(posMs: Long, durMs: Long, playerMs: Long, size: Long, cachedFrom: (Long) -> Long): Long {
        if (durMs <= 0) return playerMs
        var end = playerMs.coerceIn(0, durMs)
        if (size <= 0) return end
        // From the playhead, or from where RAM ends if the disk doesn't cover the playhead.
        for (ms in listOf(posMs.coerceIn(0, durMs), end)) {
            val from = (size * (ms.toDouble() / durMs)).toLong().coerceIn(0, size - 1)
            val n = cachedFrom(from)
            if (n > 0) end = maxOf(end, if (from + n >= size) durMs else ((from + n).toDouble() / size * durMs).toLong())
        }
        return end
    }

    /** 0..[LEVELS] for the indicator icon. */
    fun level(endMs: Long, durMs: Long): Int = when {
        durMs <= 0 -> 0
        endMs >= durMs - 1_000 -> LEVELS
        else -> (endMs * LEVELS / durMs).toInt().coerceIn(0, LEVELS - 1)
    }
}

/** [Buffered.endMs] for a track of this app; a finished download counts as completely buffered. */
@UnstableApi
fun DrsApp.bufferedTo(path: String, posMs: Long, durMs: Long, playerMs: Long): Long {
    if (durMs > 0 && downloads.isDownloaded(path)) return durMs
    val known = ContentMetadata.getContentLength(cache.getContentMetadata(path))
    val size = if (known > 0) known else index.current.track(path)?.size ?: 0
    return Buffered.endMs(posMs, durMs, playerMs, size) { from -> cache.getCachedLength(path, from, size - from) }
}
