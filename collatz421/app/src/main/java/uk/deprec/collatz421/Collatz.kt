package uk.deprec.collatz421

import java.math.BigInteger
import kotlin.math.ln

/** Longest accepted start number. Bigger ones would take too much time and memory on a phone. */
const val MAX_DIGITS = 10_000

sealed interface Parsed {
    data class Ok(val n: BigInteger) : Parsed
    data class Bad(val why: String) : Parsed
}

private val PLAIN = Regex("[0-9]+")
private val GROUPED = Regex("[0-9]{1,3}(?:([.,'’_])[0-9]{3})(?:\\1[0-9]{3})*")

/** Accepts plain digits, spaces anywhere, and thousands separators (1.000.000 or 1,000,000). */
fun parseStart(text: String): Parsed {
    val s = text.filterNot { it.isWhitespace() || it == '\u00A0' || it == '\u202F' }
    if (s.isEmpty()) return Parsed.Bad("Enter a number")
    val digits = when {
        PLAIN.matches(s) -> s
        GROUPED.matches(s) -> s.filter { it in '0'..'9' }
        else -> return Parsed.Bad("Whole numbers above 0 only")
    }.trimStart('0')
    if (digits.isEmpty()) return Parsed.Bad("0 stays 0 forever. Pick 1 or more")
    if (digits.length > MAX_DIGITS) return Parsed.Bad("Limit is ${group(MAX_DIGITS.toString())} digits")
    return Parsed.Ok(BigInteger(digits))
}

fun next(n: BigInteger): BigInteger =
    if (n.testBit(0)) n.shiftLeft(1).add(n).add(BigInteger.ONE) else n.shiftRight(1)

fun log2(n: BigInteger): Float {
    val shift = (n.bitLength() - 53).coerceAtLeast(0)
    return (shift + ln(n.shiftRight(shift).toDouble()) / ln(2.0)).toFloat()
}

/**
 * A finished sequence. Huge starts have hundreds of thousands of steps, so only every
 * [STRIDE]th value is stored and the ones between are recomputed on demand.
 */
class Run private constructor(
    val start: BigInteger,
    private val checkpoints: List<BigInteger>,
    /** log2 of the value at each step, for the graph. */
    val logs: FloatArray,
    private val odds: IntArray,
    private val peaks: IntArray,
) {
    /** Number of steps until 1. */
    val steps: Int get() = logs.size - 1

    fun valueAt(step: Int): BigInteger {
        var v = checkpoints[step / STRIDE]
        repeat(step % STRIDE) { v = next(v) }
        return v
    }

    /** ×3+1 steps among the first [step] steps. */
    fun oddSteps(step: Int): Int = odds[step]

    /** Step at which the highest value so far was first reached. */
    fun peakStep(step: Int): Int = peaks[step]

    /** Whether [step] was produced by ×3+1 (otherwise by ÷2). */
    fun cameFromOdd(step: Int): Boolean = step > 0 && odds[step] > odds[step - 1]

    companion object {
        private const val STRIDE = 64

        /** [check] is called regularly and may throw to cancel. */
        fun compute(start: BigInteger, check: () -> Unit = {}): Run {
            require(start.signum() > 0)
            val checkpoints = ArrayList<BigInteger>()
            var logs = FloatArray(1024)
            var odds = IntArray(1024)
            var peaks = IntArray(1024)
            var v = start
            var peak = start
            var peakAt = 0
            var odd = 0
            var i = 0
            while (true) {
                if (i == logs.size) {
                    logs = logs.copyOf(i * 2)
                    odds = odds.copyOf(i * 2)
                    peaks = peaks.copyOf(i * 2)
                }
                if (i % STRIDE == 0) {
                    checkpoints += v
                    check()
                }
                if (v > peak) {
                    peak = v
                    peakAt = i
                }
                logs[i] = log2(v)
                odds[i] = odd
                peaks[i] = peakAt
                if (v == BigInteger.ONE) break
                if (v.testBit(0)) odd++
                v = next(v)
                i++
            }
            return Run(start, checkpoints, logs.copyOf(i + 1), odds.copyOf(i + 1), peaks.copyOf(i + 1))
        }
    }
}

/** 1234567 -> "1 234 567" */
fun group(digits: String): String = buildString {
    digits.forEachIndexed { i, c ->
        if (i > 0 && (digits.length - i) % 3 == 0) append(' ')
        append(c)
    }
}

/** Grouped digits; numbers longer than [maxDigits] become "123456…654321 (98 digits)". */
fun pretty(n: BigInteger, maxDigits: Int = 18): String {
    val s = n.toString()
    if (s.length <= maxDigits) return group(s)
    return "${s.take(6)}…${s.takeLast(6)} (${group(s.length.toString())} digits)"
}
