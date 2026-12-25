package uk.deprec.drsmobile

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** [playedAt]: wall-clock ms of the last save; 0 for entries written before v1.2. */
data class Progress(val positionMs: Long, val durationMs: Long, val finished: Boolean, val playedAt: Long = 0) {
    val fraction get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    /** Where to continue, or 0 if finished / within the last 10 s. */
    val resumeMs get() = if (finished || (durationMs > 0 && positionMs > durationMs - 10_000)) 0 else positionMs

    override fun toString() = "$positionMs,$durationMs,${if (finished) 1 else 0},$playedAt"

    companion object {
        fun parse(v: String): Progress {
            val p = v.split(',')
            return Progress(p[0].toLong(), p.getOrNull(1)?.toLong() ?: 0, p.getOrNull(2) == "1", p.getOrNull(3)?.toLong() ?: 0)
        }

        /** Started but unfinished paths, last played first. Under 30 s counts as just sampling. */
        fun unfinished(all: Map<String, Progress>): List<String> =
            all.filterValues { it.resumeMs >= 30_000 }.entries.sortedByDescending { it.value.playedAt }.map { it.key }
    }
}

/** Per-track resume positions ("remember where I stopped"), keyed by decoded server path. */
class Positions(context: Context) {
    private val prefs = context.getSharedPreferences("positions", Context.MODE_PRIVATE)
    private val _version = MutableStateFlow(0)
    /** Bumped on every change so lists can redraw progress markers. */
    val version: StateFlow<Int> = _version

    fun get(path: String): Progress? = prefs.getString(path, null)?.let(Progress::parse)

    /** Resume position, or 0 if never played / finished / within the last 10 s. */
    fun resumeAt(path: String): Long = get(path)?.resumeMs ?: 0

    fun save(path: String, positionMs: Long, durationMs: Long) {
        if (positionMs < 5_000) return // ignore accidental starts
        prefs.edit().putString(path, Progress(positionMs, durationMs.coerceAtLeast(0), false, System.currentTimeMillis()).toString()).apply()
        _version.value++
    }

    fun markFinished(path: String) {
        val d = get(path)?.durationMs ?: 0
        prefs.edit().putString(path, Progress(0, d, true, System.currentTimeMillis()).toString()).apply()
        _version.value++
    }

    fun clear(path: String) { prefs.edit().remove(path).apply(); _version.value++ }

    fun unfinished(): List<String> =
        Progress.unfinished(prefs.all.mapNotNull { (k, v) -> (v as? String)?.let { k to Progress.parse(it) } }.toMap())
}
