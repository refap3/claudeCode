package uk.deprec.drsmobile

import java.time.YearMonth

/** The folders new recordings are added to: the latest month of the years and of CLONE. */
object Latest {
    private val MONTH = Regex("""^(/|/CLONE/)((?:19|20)\d\d)/(\d\d)/$""")

    /** Latest indexed month per area, plus the current month if the index doesn't have it yet (it may not exist on the server). */
    fun folders(entries: List<Entry>, now: YearMonth): List<String> {
        val newest = HashMap<String, String>()
        for (e in entries) if (e.isDir) {
            val base = MONTH.find(e.path)?.groupValues?.get(1) ?: continue
            if (e.path > (newest[base] ?: "")) newest[base] = e.path
        }
        return newest.toSortedMap().flatMap { (base, last) ->
            val current = "%s%04d/%02d/".format(java.util.Locale.ROOT, base, now.year, now.monthValue)
            if (current > last) listOf(last, current) else listOf(last)
        }
    }

    /** [entries] with the contents of [folder] replaced by [fresh]; adds the folder itself (and its year) if missing. */
    fun merge(entries: List<Entry>, folder: String, fresh: List<Entry>): List<Entry> {
        val dirs = listOf(Paths.parent(folder), folder).filter { d -> entries.none { it.isDir && it.path == d } }
        return entries.filter { !it.path.startsWith(folder) || it.path == folder } + dirs.map { Entry(it, true, 0) } + fresh
    }
}
