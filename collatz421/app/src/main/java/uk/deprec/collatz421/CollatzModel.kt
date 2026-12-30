package uk.deprec.collatz421

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.math.BigInteger
import kotlin.math.pow
import kotlin.random.Random

const val MAX_RATE = 500f

/** Slider position 0..1 -> steps per second, 1..[MAX_RATE], logarithmic. */
fun rate(slider: Float): Float = MAX_RATE.pow(slider)

class CollatzModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("ui", Context.MODE_PRIVATE)
    private val store = History(File(app.filesDir, "history.txt"))
    private val io = Dispatchers.IO.limitedParallelism(1) // keeps saves in order
    private var job: Job? = null
    private var carry = 0f

    var input by mutableStateOf("")
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var computing by mutableStateOf(false)
        private set
    var run by mutableStateOf<Run?>(null)
        private set
    var step by mutableIntStateOf(0)
        private set
    var playing by mutableStateOf(false)
        private set
    var speed by mutableFloatStateOf(prefs.getFloat("speed", 0.35f))
        private set
    var logScale by mutableStateOf(prefs.getBoolean("log", true))
        private set
    var history by mutableStateOf(store.load())
        private set

    val finished: Boolean get() = run?.let { step == it.steps } ?: false

    fun type(text: String) {
        if (text.length > MAX_DIGITS * 2) { // a giant paste would freeze the text field
            error = "Limit is ${group(MAX_DIGITS.toString())} digits"
            return
        }
        input = text
        error = null
    }

    /** Returns whether a run was started. */
    fun go(): Boolean = when (val p = parseStart(input)) {
        is Parsed.Bad -> { error = p.why; false }
        is Parsed.Ok -> { begin(p.n); true }
    }

    fun random() = pick(BigInteger.valueOf(Random.nextLong(2, 1_000_000)))

    fun pick(n: BigInteger) {
        input = n.toString()
        begin(n)
    }

    private fun begin(n: BigInteger) {
        error = null
        job?.cancel()
        playing = false
        run = null
        computing = true
        job = viewModelScope.launch {
            val r = withContext(Dispatchers.Default) { Run.compute(n) { ensureActive() } }
            run = r
            computing = false
            replay()
        }
    }

    fun replay() {
        step = 0
        carry = 0f
        playing = true
        if (finished) finish()
    }

    fun togglePlay() {
        if (finished) replay() else playing = !playing
    }

    fun skipToEnd() {
        step = run?.steps ?: return
        finish()
    }

    /** Moves the animation on by [seconds]. */
    fun advance(seconds: Float) {
        val r = run ?: return
        if (!playing) return
        carry += seconds * rate(speed)
        val whole = carry.toInt()
        carry -= whole
        if (whole == 0) return
        step = (step + whole).coerceAtMost(r.steps)
        if (finished) finish()
    }

    private fun finish() {
        val r = run ?: return
        playing = false
        saveHistory(History.add(history, Past(r.start, r.steps, pretty(r.valueAt(r.peakStep(r.steps))))))
    }

    fun clearHistory() = saveHistory(emptyList())

    private fun saveHistory(items: List<Past>) {
        history = items
        viewModelScope.launch(io) {
            try {
                store.save(items)
            } catch (e: IOException) {
                Log.w("421", "history not saved", e)
            }
        }
    }

    fun changeSpeed(v: Float) {
        speed = v
        prefs.edit().putFloat("speed", v).apply()
    }

    fun changeScale(log: Boolean) {
        logScale = log
        prefs.edit().putBoolean("log", log).apply()
    }
}
