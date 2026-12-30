package uk.deprec.collatz421

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.math.BigInteger

class CollatzTest {
    private fun run(n: Long) = Run.compute(BigInteger.valueOf(n))
    private fun ok(s: String) = (parseStart(s) as Parsed.Ok).n.toString()
    private fun bad(s: String) = assertTrue(s, parseStart(s) is Parsed.Bad)

    @Test fun seven() {
        val r = run(7)
        val values = (0..r.steps).map { r.valueAt(it).toInt() }
        assertEquals(listOf(7, 22, 11, 34, 17, 52, 26, 13, 40, 20, 10, 5, 16, 8, 4, 2, 1), values)
        assertEquals(5, r.oddSteps(r.steps))
        assertTrue(r.cameFromOdd(1))
        assertFalse(r.cameFromOdd(2))
        assertEquals(0, r.peakStep(0))
        assertEquals(5, r.peakStep(r.steps))
    }

    @Test fun one() {
        assertEquals(0, run(1).steps)
        assertEquals(BigInteger.ONE, run(1).valueAt(0))
    }

    @Test fun famousStepCounts() = FAMOUS.forEach { (n, steps) -> assertEquals("$n", steps, run(n).steps) }

    @Test fun peakOf27() = run(27).let { assertEquals("9232", it.valueAt(it.peakStep(111)).toString()) }

    @Test fun hugeNumber() {
        val r = Run.compute(BigInteger("7".repeat(MAX_DIGITS)))
        assertEquals(BigInteger.ONE, r.valueAt(r.steps))
        for (i in listOf(0, 63, 64, 5000, r.steps - 1)) assertEquals(next(r.valueAt(i)), r.valueAt(i + 1))
    }

    @Test fun parsing() {
        assertEquals("27", ok(" 27 "))
        assertEquals("27", ok("0027"))
        assertEquals("1000000", ok("1.000.000"))
        assertEquals("1000000", ok("1,000,000"))
        assertEquals("1000000", ok("1 000 000"))
        listOf("", "0", "-5", "3.5", "1,000.000", "1e5", "abc", "9".repeat(MAX_DIGITS + 1)).forEach(::bad)
    }

    @Test fun formatting() {
        assertEquals("1 234 567", pretty(BigInteger("1234567")))
        assertEquals("111111…111111 (30 digits)", pretty(BigInteger("1".repeat(30))))
    }

    @Test fun historyRoundTrip() {
        val f = File.createTempFile("history", ".txt")
        val a = Past(BigInteger("27"), 111, "9 232")
        val b = Past(BigInteger("7"), 16, "52")
        val items = History.add(History.add(History.add(emptyList(), a), b), a)
        assertEquals(listOf(a, b), items)
        History(f).save(items)
        assertEquals(items, History(f).load())
        f.delete()
        assertEquals(emptyList<Past>(), History(f).load())
    }
}
