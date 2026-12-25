package uk.deprec.drsmobile

import java.time.Month
import java.time.format.TextStyle
import java.util.Locale

sealed class Node {
    abstract val id: String
    abstract val title: String

    data class Folder(override val id: String, override val title: String, val subtitle: String) : Node()
    data class Track(val path: String, val size: Long) : Node() {
        override val id get() = Ids.track(path)
        val info: TrackInfo by lazy { TrackInfo.of(path) }
        override val title get() = info.title
        val subtitle: String
            get() = listOf(listOf(info.date, info.time).filter { it.isNotEmpty() }.joinToString(" "), mb(size))
                .filter { it.isNotEmpty() }.joinToString(" · ")
    }
}

/**
 * Browse ids, shared by the phone UI and Android Auto:
 *  root → continue | years | d:/CLONE/ | special   (Android Auto shows at most 4 root entries)
 *  continue              unfinished recordings, filled by DrsApp.browse() because it depends on playback positions
 *  d:<dir path>          real folder
 *  day:<DD>:<month path> one day of a (big) CLONE month
 *  t:<file path>         a track
 */
object Ids {
    const val ROOT = "root"
    const val CONTINUE = "continue"
    const val YEARS = "years"
    const val SPECIAL = "special"
    const val CLONE = "d:/CLONE/"
    fun dir(path: String) = "d:$path"
    fun day(month: String, dd: String) = "day:$dd:$month"
    fun track(path: String) = "t:$path"
    fun trackPath(id: String): String? = if (id.startsWith("t:")) id.substring(2) else null
}

private val CLONE_MONTH = Regex("""^/CLONE/\d{4}/\d\d/$""")
private val YEAR_MONTH = Regex("""/((?:19|20)\d\d)/(\d\d)/$""")
private val DAY_PREFIX = Regex("""^(\d\d)-""")

fun mb(size: Long) = if (size <= 0) "" else "${(size + 512 * 1024) / (1024 * 1024)} MB"

/** Immutable snapshot of the index with browse/search helpers. Only playable audio is exposed; WMA etc. are hidden. */
class Tree(val entries: List<Entry>) {
    private val children: Map<String, List<Entry>>
    private val audioCount = HashMap<String, Int>()
    private val byPath: Map<String, Entry>
    val trackCount: Int

    init {
        children = entries.groupBy { Paths.parent(it.path) }
        byPath = entries.associateBy { it.path }
        var n = 0
        for (e in entries) if (!e.isDir && Paths.isAudio(e.path)) {
            n++
            var p = Paths.parent(e.path)
            while (true) {
                audioCount[p] = (audioCount[p] ?: 0) + 1
                if (p == "/") break
                p = Paths.parent(p)
            }
        }
        trackCount = n
    }

    fun track(path: String): Node.Track? = byPath[path]?.takeIf { !it.isDir && Paths.isAudio(it.path) }?.let { Node.Track(it.path, it.size) }

    private fun count(dir: String) = audioCount[dir] ?: 0
    private fun folder(dir: String, title: String = Paths.name(dir)) = Node.Folder(Ids.dir(dir), title, tracks(count(dir)))

    private fun subDirs(dir: String) = children[dir].orEmpty().filter { it.isDir && count(it.path) > 0 }
    private fun tracksIn(dir: String) = children[dir].orEmpty().filter { !it.isDir && Paths.isAudio(it.path) }.map { Node.Track(it.path, it.size) }

    private fun isDated(dir: String) = Paths.isYearTop(Paths.top(dir)) || Paths.top(dir) == "CLONE"

    fun children(id: String): List<Node> = when {
        id == Ids.ROOT -> listOf(
            Node.Folder(Ids.CONTINUE, "Continue listening", "Unfinished recordings"),
            Node.Folder(Ids.YEARS, "Years", tracks(subDirs("/").filter { Paths.isYearTop(Paths.top(it.path)) }.sumOf { count(it.path) })),
            Node.Folder(Ids.CLONE, "CLONE", tracks(count("/CLONE/"))),
            Node.Folder(Ids.SPECIAL, "Special", tracks(specialDirs().sumOf { count(it.path) } + tracksIn("/").size)),
        )
        id == Ids.YEARS -> subDirs("/").filter { Paths.isYearTop(Paths.top(it.path)) }
            .sortedByDescending { it.path }.map { folder(it.path) }
        id == Ids.SPECIAL -> specialDirs().sortedBy { it.path.lowercase() }.map { folder(it.path) } + tracksIn("/")
        id.startsWith("day:") -> {
            val dd = id.substring(4, 6)
            val month = id.substring(7)
            tracksIn(month).filter { Paths.name(it.path).startsWith("$dd-") }.sortedByDescending { Paths.name(it.path) }
        }
        id.startsWith("d:") -> dirChildren(id.substring(2))
        else -> emptyList()
    }

    private fun specialDirs() = subDirs("/").filter { !Paths.isYearTop(Paths.top(it.path)) && Paths.top(it.path) != "CLONE" }

    private fun dirChildren(dir: String): List<Node> {
        if (CLONE_MONTH.matches(dir)) {
            val ym = YEAR_MONTH.find(dir)!!.groupValues
            return tracksIn(dir).groupBy { DAY_PREFIX.find(Paths.name(it.path))?.groupValues?.get(1) ?: "??" }
                .toSortedMap(reverseOrder())
                .map { (dd, list) -> Node.Folder(Ids.day(dir, dd), "${ym[1]}-${ym[2]}-$dd", tracks(list.size)) }
        }
        val dirs = subDirs(dir).map { folder(it.path, dirTitle(it.path)) }
        val files = tracksIn(dir)
        return if (isDated(dir)) dirs.sortedByDescending { it.id } + files.sortedByDescending { Paths.name(it.path) }
        else dirs.sortedBy { it.id.lowercase() } + files.sortedBy { Paths.name(it.path).lowercase() }
    }

    fun title(id: String): String = when {
        id == Ids.ROOT -> "drsMOBILE"
        id == Ids.CONTINUE -> "Continue listening"
        id == Ids.YEARS -> "Years"
        id == Ids.SPECIAL -> "Special"
        id.startsWith("day:") -> { val m = YEAR_MONTH.find(id.substring(7))?.groupValues; if (m != null) "${m[1]}-${m[2]}-${id.substring(4, 6)}" else id }
        id.startsWith("d:") -> id.substring(2).let { if (Paths.top(it) == "CLONE" && it != "/CLONE/") "CLONE " + dirTitle(it) else dirTitle(it) }
        else -> id
    }

    private fun dirTitle(dir: String): String {
        val m = YEAR_MONTH.find(dir) ?: return Paths.name(dir)
        val mm = m.groupValues[2].toInt()
        val name = if (mm in 1..12) Month.of(mm).getDisplayName(TextStyle.FULL, Locale.ENGLISH) else m.groupValues[2]
        return "$name ${m.groupValues[1]}"
    }

    /** The browse node a track sits in (used to expand a single Android Auto pick into a playlist). */
    fun parentId(trackPath: String): String {
        val dir = Paths.parent(trackPath)
        if (CLONE_MONTH.matches(dir)) DAY_PREFIX.find(Paths.name(trackPath))?.let { return Ids.day(dir, it.groupValues[1]) }
        if (dir == "/") return Ids.SPECIAL
        return Ids.dir(dir)
    }

    /** [years]=true: 2006…2026 folders. false: CLONE + Ilias/special/1601 (everything that is not a year folder). Newest first. */
    fun search(query: String, years: Boolean, limit: Int = 1000): List<Node.Track> {
        val match = Search.matcher(query)
        return entries.asSequence()
            .filter { !it.isDir && Paths.isAudio(it.path) && Paths.isYearsScope(it.path) == years && match(Paths.name(it.path)) }
            .map { Node.Track(it.path, it.size) }
            .sortedWith(compareByDescending<Node.Track> { it.info.date }.thenByDescending { it.info.time }.thenBy { it.path })
            .take(limit)
            .toList()
    }
}

private fun tracks(n: Int) = if (n == 1) "1 track" else "$n tracks"
