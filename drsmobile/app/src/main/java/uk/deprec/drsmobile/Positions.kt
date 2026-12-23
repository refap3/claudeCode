package uk.deprec.drsmobile

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class Progress(val positionMs: Long, val durationMs: Long, val finished: Boolean) {
    val fraction get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

/** Per-track resume positions ("remember where I stopped"), keyed by decoded server path. */
class Positions(context: Context) {
    private val prefs = context.getSharedPreferences("positions", Context.MODE_PRIVATE)
    private val _version = MutableStateFlow(0)
    /** Bumped on every change so lists can redraw progress markers. */
    val version: StateFlow<Int> = _version

    fun get(path: String): Progress? {
        val v = prefs.getString(path, null) ?: return null
        val p = v.split(',')
        return Progress(p[0].toLong(), p.getOrNull(1)?.toLong() ?: 0, p.getOrNull(2) == "1")
    }

    /** Resume position, or 0 if never played / finished / within the last 10 s. */
    fun resumeAt(path: String): Long {
        val p = get(path) ?: return 0
        if (p.finished) return 0
        if (p.durationMs > 0 && p.positionMs > p.durationMs - 10_000) return 0
        return p.positionMs
    }

    fun save(path: String, positionMs: Long, durationMs: Long) {
        if (positionMs < 5_000) return // ignore accidental starts
        prefs.edit().putString(path, "$positionMs,${durationMs.coerceAtLeast(0)},0").apply()
        _version.value++
    }

    fun markFinished(path: String) {
        val d = get(path)?.durationMs ?: 0
        prefs.edit().putString(path, "0,$d,1").apply()
        _version.value++
    }

    fun clear(path: String) { prefs.edit().remove(path).apply(); _version.value++ }

    fun inProgress(): List<Pair<String, Progress>> =
        prefs.all.mapNotNull { (k, _) -> get(k)?.takeIf { !it.finished && it.positionMs > 0 }?.let { k to it } }
}
