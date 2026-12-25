package uk.deprec.drsmobile

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class ArtNamesTest {
    private fun first(t: String) = ArtNames.fullNames(t).firstOrNull()

    @Test fun ignoresCredits() {
        assertEquals("Apropos Musik Prog Rock und die (Spaet)Folgen", ArtNames.subject("Apropos Musik Prog Rock und die (Spaet)Folgen. Gestaltung: Helmut Jasbar"))
        for ((title, name) in listOf(
            "Apropos Musik Prog Rock. Gestaltung: Helmut Jasbar" to "Jasbar",
            "Moment - Kulinarium Die Wiesn. Gestaltung: Hans Muster. Moderation und Redaktion: Eva Muster" to "Muster",
            "On stage mit Hans Muster. Kenny Werner Quintet live" to "Muster",
            "Im Gespraech Hans Muster spricht mit Bahman Nirumand, Islamwissenschafter" to "Muster",
            "Radiogeschichten Der Artist. Von Slawomir Mrozek. Aus dem Polnischen von Karl Dedecius" to "Dedecius",
            "Klartext: Bei Hans Muster diskutieren Zeithistoriker" to "Muster",
            "Im Gespraech Renata Schmidtkunz und Alexandra Foederl-Schmid" to "Schmidtkunz",
        )) assertFalse(title, name in ArtNames.subject(title))
    }

    @Test fun findsNames() {
        assertTrue("Bahman Nirumand" in ArtNames.fullNames("Im Gespraech Hans Muster spricht mit Bahman Nirumand, Islamwissenschafter"))
        assertTrue("Slawomir Mrozek" in ArtNames.fullNames("Radiogeschichten Der Artist. Von Slawomir Mrozek. Aus dem Polnischen von Karl Dedecius"))
        assertTrue("Baerbel Bohley" in ArtNames.fullNames("Peter Huemer im Gespraech mit Baerbel Bohley: Malerin"))
        assertTrue("Carl Djerassi" in ArtNames.fullNames("Carl Djerassi im Gespraech mit Renata Schmidtkunz")) // guest first, presenter second
        assertEquals("Johann Sebastian Bach", first("Johann Sebastian Bach und seine Soehne"))
        assertEquals("Ludwig van Beethoven", first("Ludwig van Beethoven: Klaviersonaten"))
        assertEquals(emptyList<String>(), ArtNames.fullNames("Tanz zwischen Hype und Limit"))
        assertEquals(listOf("Kafka", "Unchained"), ArtNames.surnames("Kafka Unchained"))
    }

    @Test fun spellings() {
        assertTrue("Michael Köhlmeier" in ArtNames.spellings("Michael Koehlmeier"))
        assertTrue("Günter Tolar" in ArtNames.spellings("Guenter Tolar"))
        assertTrue("Karl-Markus Gauß" in ArtNames.spellings("Karl-Markus Gauss"))
        assertTrue("Karlheinz Hackl" in ArtNames.spellings("KARLHEINZ HACKL"))
        assertTrue("Yaron Herman" in ArtNames.spellings("Yaron Hermans"))
        assertEquals(listOf("Wolf Bauer"), ArtNames.spellings("Wolf Bauer"))
    }

    /** Real lookups for the titles in file $ART_TITLES (one per line); prints the picture URLs. Skipped in normal test runs. */
    @Test fun live() {
        val file = System.getenv("ART_TITLES")
        assumeTrue(file != null)
        val client = OkHttpClient()
        var requests = 0
        val finder = ArtFinder { url ->
            requests++
            Thread.sleep(1000)
            client.newCall(Request.Builder().url(url).header("User-Agent", "drsMOBILE/1.4 (personal Android radio archive player)").build()).execute().use { r ->
                check(r.isSuccessful) { "HTTP ${r.code}" }
                JSONObject(r.body!!.string())
            }
        }
        val out = File("$file.out").apply { writeText("") }
        for (t in File(file!!).readLines().filter { it.isNotBlank() }) {
            val before = requests
            val hit = runCatching { finder.find(t) }.getOrElse { "ERROR $it" }
            out.appendText("${requests - before}\t${hit?.let { Paths.decode(it) } ?: "-"}\t$t\n")
        }
    }
}
