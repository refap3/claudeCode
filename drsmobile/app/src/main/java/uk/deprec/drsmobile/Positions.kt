package uk.deprec.drsmobile

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs

/**
 * [playedAt]: wall-clock ms of the last save; 0 for entries written before v1.2.
 * [hidden]: removed from "Continue listening" by the user; the position itself is kept.
 */
data class Progress(val positionMs: Long, val durationMs: Long, val finished: Boolean, val playedAt: Long = 0, val hidden: Boolean = false) {
    val fraction get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    /** Where to continue, or 0 if finished / within the last 10 s. */
    val resumeMs get() = if (finished || (durationMs > 0 && positionMs > durationMs - 10_000)) 0 else positionMs

    /** The entry after saving a new position. A removed one stays removed until it is really played on (not just paused or skipped). */
    fun moved(positionMs: Long, durationMs: Long, now: Long): Progress =
        if (hidden && !finished && abs(positionMs - this.positionMs) < 5_000) this
        else Progress(positionMs, durationMs, false, now)

    override fun toString() = "$positionMs,$durationMs,${if (finished) 1 else 0},$playedAt,${if (hidden) 1 else 0}"

    companion object {
        fun parse(v: String): Progress {
            val p = v.split(',')
            return Progress(p[0].toLong(), p.getOrNull(1)?.toLong() ?: 0, p.getOrNull(2) == "1", p.getOrNull(3)?.toLong() ?: 0, p.getOrNull(4) == "1")
        }

        /** Started but unfinished paths, last played first. Under 30 s counts as just sampling. */
        fun unfinished(all: Map<String, Progress>): List<String> =
            all.filterValues { !it.hidden && it.resumeMs >= 30_000 }.entries.sortedByDescending { it.value.playedAt }.map { it.key }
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
        val dur = durationMs.coerceAtLeast(0)
        val now = System.currentTimeMillis()
        prefs.edit().putString(path, (get(path)?.moved(positionMs, dur, now) ?: Progress(positionMs, dur, false, now)).toString()).apply()
        _version.value++
    }

    fun markFinished(path: String) {
        val d = get(path)?.durationMs ?: 0
        prefs.edit().putString(path, Progress(0, d, true, System.currentTimeMillis()).toString()).apply()
        _version.value++
    }

    fun clear(path: String) { prefs.edit().remove(path).apply(); _version.value++ }

    /** Take tracks off the "Continue listening" list; they come back when played again, at the saved position. */
    fun hide(paths: List<String>) {
        prefs.edit().apply { for (p in paths) get(p)?.let { putString(p, it.copy(hidden = true).toString()) } }.apply()
        _version.value++
    }

    fun unfinished(): List<String> =
        Progress.unfinished(prefs.all.mapNotNull { (k, v) -> (v as? String)?.let { k to Progress.parse(it) } }.toMap())
}
