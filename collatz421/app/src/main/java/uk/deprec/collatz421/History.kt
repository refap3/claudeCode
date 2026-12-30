package uk.deprec.collatz421

import java.io.File
import java.io.IOException
import java.math.BigInteger

data class Past(val start: BigInteger, val steps: Int, val peak: String)

/** Past runs, newest first, one per line: start;steps;peak. */
class History(private val file: File) {
    fun load(): List<Past> = try {
        file.readLines().mapNotNull { line ->
            val p = line.split(';')
            val start = p[0].toBigIntegerOrNull()
            val steps = p.getOrNull(1)?.toIntOrNull()
            if (p.size == 3 && start != null && steps != null) Past(start, steps, p[2]) else null
        }
    } catch (_: IOException) {
        emptyList()
    }

    fun save(items: List<Past>) {
        val tmp = File(file.path + ".tmp")
        tmp.writeText(items.joinToString("\n") { "${it.start};${it.steps};${it.peak}" })
        if (!tmp.renameTo(file)) throw IOException("cannot replace $file")
    }

    companion object {
        const val MAX = 100

        /** Puts [item] on top; a repeated start number replaces its older entry. */
        fun add(items: List<Past>, item: Past): List<Past> =
            (listOf(item) + items.filter { it.start != item.start }).take(MAX)
    }
}
