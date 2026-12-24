package uk.deprec.drsmobile

import java.io.ByteArrayOutputStream

/** One entry of an IIS directory listing. [path] is fully decoded, e.g. "/2026/12/08-Amy Winehouse .mp3" or "/2026/12/". */
data class Entry(val path: String, val isDir: Boolean, val size: Long)

object Listing {
    // " 12/8/2026  5:10 PM     67733211 <A HREF="/2026/12/08-Amy%20Winehouse%20Revisited%20.mp3">…</A>"
    private val ROW = Regex("""(\S+)\s+(\S+\s+[AP]M)\s+(&lt;dir&gt;|\d+)\s+<A HREF="([^"]+)">""", RegexOption.IGNORE_CASE)

    fun parse(html: String): List<Entry> = ROW.findAll(html).map { m ->
        val isDir = m.groupValues[3].startsWith("&lt;")
        val path = Paths.decode(Paths.htmlUnescape(m.groupValues[4]))
        Entry(path, isDir, if (isDir) 0L else m.groupValues[3].toLong())
    }.toList()
}

object Paths {
    val AUDIO_EXT = setOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav")

    fun htmlUnescape(s: String): String =
        s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
            .replace("&#39;", "'").replace("&amp;", "&")

    /** Percent-decode as UTF-8. '+' stays '+' (it is a literal in IIS paths). */
    fun decode(s: String): String {
        if ('%' !in s) return s
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length) {
                val hex = s.substring(i + 1, i + 3).toIntOrNull(16)
                if (hex != null) { out.write(hex); i += 3; continue }
            }
            out.write(c.toString().toByteArray(Charsets.UTF_8))
            i++
        }
        return out.toString("UTF-8")
    }

    private const val UNRESERVED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
    private val HEX = "0123456789ABCDEF".toCharArray()

    /** Encode a decoded path for a URL, keeping '/' separators. */
    fun encode(path: String): String {
        val sb = StringBuilder()
        for (b in path.toByteArray(Charsets.UTF_8)) {
            val ch = (b.toInt() and 0xff).toChar()
            if (ch == '/' || ch in UNRESERVED) sb.append(ch)
            else sb.append('%').append(HEX[(b.toInt() shr 4) and 0xf]).append(HEX[b.toInt() and 0xf])
        }
        return sb.toString()
    }

    fun parent(path: String): String = path.trimEnd('/').substringBeforeLast('/') + "/"
    fun name(path: String): String = path.trimEnd('/').substringAfterLast('/')
    fun ext(path: String): String = name(path).substringAfterLast('.', "").lowercase()
    fun isAudio(path: String): Boolean = ext(path) in AUDIO_EXT

    /** Top-level folder name: "/2026/12/x.mp3" -> "2026", "/CLONE/..." -> "CLONE". */
    fun top(path: String): String = path.trimStart('/').substringBefore('/')
    private val YEAR = Regex("""(19|20)\d\d""")
    fun isYearTop(top: String) = YEAR.matches(top)
    /** Years scope = 2006…2026 folders; everything else (CLONE, Ilias, special, 1601) = CLONE+Special scope. */
    fun isYearsScope(path: String) = isYearTop(top(path))
}

/** Display info derived from a track's path. */
data class TrackInfo(val title: String, val date: String, val time: String) {
    companion object {
        // ".../YYYY/MM/DD-HHMM-Title.ext" or ".../YYYY/MM/DD-Title.ext"
        private val DATED = Regex("""^(\d{2})-(?:(\d{2})(\d{2})-)?(.*)$""")
        private val YM = Regex("""/((?:19|20)\d\d)/(\d\d)/[^/]*$""")

        /** The recorder wrote '_' for ':' and apostrophes: "Gauss_ Essayist" → "Gauss: Essayist", "L_Enfance" → "L'Enfance", "15_54" → "15:54". */
        fun clean(title: String): String = title
            .replace(Regex("_ "), ": ")
            .replace(Regex("(?<=\\d)_(?=\\d)"), ":")
            .replace(Regex("(?<=\\p{L})_(?=\\p{L})"), "'")
            .replace(Regex("\\s+"), " ").trim()

        fun of(path: String): TrackInfo {
            val base = Paths.name(path).substringBeforeLast('.').trim()
            val ym = YM.find(path)
            val m = DATED.find(base)
            if (ym != null && m != null) {
                val (dd, hh, mi, title) = m.destructured
                val time = if (hh.isNotEmpty() && hh.toInt() < 24 && mi.toInt() < 60) "$hh:$mi" else ""
                val t = if (time.isEmpty() && hh.isNotEmpty()) "$hh$mi-$title" else title
                return TrackInfo(clean(t).ifEmpty { base }, "${ym.groupValues[1]}-${ym.groupValues[2]}-$dd", time)
            }
            return TrackInfo(clean(base), "", "")
        }
    }
}

object Search {
    private val UMLAUT = mapOf('ä' to "ae", 'ö' to "oe", 'ü' to "ue", 'ß' to "ss", 'Ä' to "ae", 'Ö' to "oe", 'Ü' to "ue")

    fun fold(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) { val r = UMLAUT[c]; if (r != null) sb.append(r) else sb.append(c.lowercaseChar()) }
        return sb.toString()
    }

    /** Every whitespace-separated term must occur (case-insensitive, umlauts folded) in the file name. */
    fun matcher(query: String): (String) -> Boolean {
        val terms = fold(query).split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (terms.isEmpty()) return { false }
        return { name -> val f = fold(name); terms.all { it in f } }
    }
}
