package uk.deprec.drsmobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {
    private val html = """<html><body><pre> 12/1/2026 12:10 AM        &lt;dir&gt; <A HREF="/CLONE/2026/">2026</A><br> 12/8/2026  5:10 PM     67733211 <A HREF="/2026/12/08-Amy%20Winehouse%20Revisited%20.mp3">08-Amy Winehouse Revisited .mp3</A><br>10/2/2008  1:36 PM     25318736 <A HREF="/2007/09/15-Lieder%20&amp;%20Gedichte.wma">x</A><br></pre></body></html>"""

    @Test fun parsesIisListing() {
        val e = Listing.parse(html)
        assertEquals(3, e.size)
        assertEquals(Entry("/CLONE/2026/", true, 0), e[0])
        assertEquals(Entry("/2026/12/08-Amy Winehouse Revisited .mp3", false, 67733211), e[1])
        assertEquals("/2007/09/15-Lieder & Gedichte.wma", e[2].path)
    }

    @Test fun bufferedRange() {
        // 1000 s, 1000 bytes: 1 byte = 1 s. Disk holds bytes 100 until 600.
        val disk = { from: Long -> if (from in 100 until 600) 600 - from else -1L }
        assertEquals(600_000, Buffered.endMs(200_000, 1_000_000, 210_000, 1000, disk))
        assertEquals(600_000, Buffered.endMs(50_000, 1_000_000, 150_000, 1000, disk))  // RAM bridges to the disk range
        assertEquals(80_000, Buffered.endMs(50_000, 1_000_000, 80_000, 1000, disk))    // gap before the disk range
        assertEquals(700_000, Buffered.endMs(200_000, 1_000_000, 700_000, 1000, disk)) // RAM ahead of the disk
        assertEquals(1_000_000, Buffered.endMs(200_000, 1_000_000, 0, 1000) { 1000 - it })
        assertEquals(30_000, Buffered.endMs(0, 0, 30_000, 1000, disk))                 // duration unknown
        assertEquals(listOf(0, 0, 4, 7, 8), listOf(0L, 100_000, 500_000, 998_000, 1_000_000).map { Buffered.level(it, 1_000_000) })
        assertEquals(0, Buffered.level(5_000, 0))
    }

    @Test fun encodesPaths() {
        assertEquals("/2007/09/15-Lieder%20%26%20Gedichte.wma", Paths.encode("/2007/09/15-Lieder & Gedichte.wma"))
        assertEquals("/2006/12/03-Gr%C3%BCnbein%201%2B1.wma", Paths.encode("/2006/12/03-Grünbein 1+1.wma"))
        assertEquals("/2006/12/03-Grünbein 1+1.wma", Paths.decode("/2006/12/03-Gr%C3%BCnbein%201+1.wma"))
    }

    @Test fun trackInfo() {
        assertEquals(TrackInfo("Oe1 Nachtmusik", "2026-12-01", "01:03"), TrackInfo.of("/CLONE/2026/12/01-0103-Oe1 Nachtmusik .mp3"))
        assertEquals(TrackInfo("Amy Winehouse Revisited", "2026-12-08", ""), TrackInfo.of("/2026/12/08-Amy Winehouse Revisited .mp3"))
        assertEquals(TrackInfo("Amy Winehouse Die letzte Poplegende", "2023-09-29", "22:00"), TrackInfo.of("/2023/09/29-2200-Amy Winehouse Die letzte Poplegende .mp3"))
        assertEquals("01. Gesang Ilias", TrackInfo.of("/Ilias/01. Gesang Ilias.wma").title)
        assertEquals("Karl-Markus Gauss: Schriftsteller und Essayist", TrackInfo.of("/2026/12/04-Karl-Markus Gauss_ Schriftsteller und Essayist .mp3").title)
        assertEquals("Hector Berlioz L'Enfance du Christ", TrackInfo.of("/CLONE/2026/12/22-1930-Hector Berlioz L_Enfance du Christ .mp3").title)
        assertEquals("Disk Writer - 22 Dez 15:54", TrackInfo.of("/2026/12/22-Disk Writer - 22 Dez 15_54.mp3").title)
    }

    private val tree = Tree(listOf(
        Entry("/2026/", true, 0), Entry("/2026/12/", true, 0),
        Entry("/2026/12/08-Amy Winehouse .mp3", false, 1), Entry("/2026/12/02-Literatur .mp3", false, 1),
        Entry("/2007/", true, 0), Entry("/2007/09/", true, 0), Entry("/2007/09/15-Lieder.wma", false, 1),
        Entry("/CLONE/", true, 0), Entry("/CLONE/2026/", true, 0), Entry("/CLONE/2026/12/", true, 0),
        Entry("/CLONE/2026/12/08-1710-Amy Winehouse .mp3", false, 1), Entry("/CLONE/2026/12/08-0603-Nachtmusik .mp3", false, 1),
        Entry("/CLONE/2026/12/01-0005-Ambiente .mp3", false, 1), Entry("/CLONE/2026/12/01-0604-screen.png", false, 1),
        Entry("/special/", true, 0), Entry("/special/Im Gespraech Mann-Borghese.mp3", false, 1),
        Entry("/1601/", true, 0), Entry("/1601/01/", true, 0), Entry("/1601/01/05 - Audi Filia.mp3", false, 1),
    ))

    @Test fun browseTree() {
        assertEquals(listOf("Continue listening", "Years", "CLONE", "Special"), tree.children(Ids.ROOT).map { it.title })
        assertEquals(listOf("d:/2026/"), tree.children(Ids.YEARS).map { it.id }) // 2007 is WMA-only → hidden
        assertEquals(listOf("d:/1601/", "d:/special/"), tree.children(Ids.SPECIAL).map { it.id })
        assertEquals(listOf("08-Amy Winehouse .mp3", "02-Literatur .mp3"),
            tree.children("d:/2026/12/").filterIsInstance<Node.Track>().map { Paths.name(it.path) })
        val days = tree.children("d:/CLONE/2026/12/")
        assertEquals(listOf("2026-12-08", "2026-12-01"), days.map { it.title })
        assertEquals(listOf("08-1710-Amy Winehouse .mp3", "08-0603-Nachtmusik .mp3"),
            tree.children(days[0].id).filterIsInstance<Node.Track>().map { Paths.name(it.path) })
        assertEquals(days[0].id, tree.parentId("/CLONE/2026/12/08-1710-Amy Winehouse .mp3"))
        assertTrue(tree.children(Ids.ROOT).size <= 4) // Android Auto shows no more
    }

    @Test fun latestMonth() {
        fun at(y: Int, m: Int) = Latest.folders(tree.entries, java.time.YearMonth.of(y, m))
        assertEquals(listOf("/2026/12/", "/CLONE/2026/12/"), at(2026, 12))
        // new month / year: the old one may still have got a last recording
        assertEquals(listOf("/2026/12/", "/2027/01/", "/CLONE/2026/12/", "/CLONE/2027/01/"), at(2027, 1))
        assertEquals(listOf("/2026/12/", "/CLONE/2026/12/"), at(2026, 11)) // wrong phone clock
        assertEquals(emptyList<String>(), Latest.folders(emptyList(), java.time.YearMonth.of(2026, 12)))

        val dec = listOf(Entry("/2026/12/27-Neu .mp3", false, 1), Entry("/2026/12/08-Amy Winehouse .mp3", false, 1))
        val t = Tree(Latest.merge(tree.entries, "/2026/12/", dec))
        assertEquals(listOf("27-Neu .mp3", "08-Amy Winehouse .mp3"),
            t.children("d:/2026/12/").filterIsInstance<Node.Track>().map { Paths.name(it.path) })
        assertEquals(tree.trackCount, t.trackCount) // one added, one gone, everything else kept

        val jan = Tree(Latest.merge(tree.entries, "/2027/01/", listOf(Entry("/2027/01/01-Neujahr .mp3", false, 1))))
        assertEquals(listOf("d:/2027/", "d:/2026/"), jan.children(Ids.YEARS).map { it.id })
        assertEquals(1, jan.children("d:/2027/01/").size)
    }

    @Test fun continueListening() {
        val old = Progress.parse("600000,3600000,0") // written before v1.2: no timestamp
        assertEquals(Progress(600_000, 3_600_000, false, 0), old)
        assertEquals(Progress(1, 2, true, 3), Progress.parse(Progress(1, 2, true, 3).toString()))
        val all = mapOf(
            "old" to old,
            "yesterday" to Progress(60_000, 3_600_000, false, 1_000),
            "today" to Progress(60_000, 0, false, 2_000),
            "finished" to Progress(0, 3_600_000, true, 3_000),
            "sampled" to Progress(12_000, 3_600_000, false, 3_000),
            "at the end" to Progress(3_595_000, 3_600_000, false, 3_000),
        )
        assertEquals(listOf("today", "yesterday", "old"), Progress.unfinished(all))
    }

    @Test fun removedFromContinueListening() {
        val removed = Progress(60_000, 3_600_000, false, 1_000, hidden = true)
        assertEquals(removed, Progress.parse(removed.toString()))
        assertEquals(emptyList<String>(), Progress.unfinished(mapOf("a" to removed)))
        assertEquals(60_000, removed.resumeMs)
        assertEquals(removed, removed.moved(62_000, 3_600_000, 9))                                      // paused or skipped away: stays removed
        assertEquals(Progress(66_000, 3_600_000, false, 9), removed.moved(66_000, 3_600_000, 9))        // played on: back in the list
    }

    @Test fun searchScopes() {
        assertEquals(listOf("/2026/12/08-Amy Winehouse .mp3"), tree.search("WINEHOUSE", years = true).map { it.path })
        assertEquals(listOf("/CLONE/2026/12/08-1710-Amy Winehouse .mp3"), tree.search("amy wine", years = false).map { it.path })
        assertEquals(listOf("/special/Im Gespraech Mann-Borghese.mp3"), tree.search("gespräch", years = false).map { it.path })
        assertEquals(listOf("/1601/01/05 - Audi Filia.mp3"), tree.search("filia", years = false).map { it.path })
        assertTrue(tree.search("lieder", years = true).isEmpty()) // wma hidden
        assertFalse(Paths.isYearsScope("/1601/01/x.mp3"))
    }
}
