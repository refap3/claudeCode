package uk.deprec.drsmobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtMatchTest {
    @Test fun acceptsRealHits() {
        assertTrue(ArtMatch.matches("Karl-Markus Gauss_ Schriftsteller und Essayist", "Karl-Markus Gauß"))
        assertTrue(ArtMatch.matches("Crans-Montana Ein Jahr nach dem grossen Brand", "Brandkatastrophe von Crans-Montana"))
        assertTrue(ArtMatch.matches("Hector Berlioz L_Enfance du Christ", "Berlioz: L'enfance du Christ"))
        assertTrue(ArtMatch.matches("Guenter Tolar", "Günter Tolar"))
        assertTrue(ArtMatch.matches("Radiokolleg", "Radiokolleg (Ö1)"))
    }

    @Test fun rejectsJunkHits() {
        assertFalse(ArtMatch.matches("Amy Winehouse Revisited", "Leon Russell"))
        assertFalse(ArtMatch.matches("Radiokolleg", "Marina Abramović"))
        assertFalse(ArtMatch.matches("Disk Writer - 22 Dez 15_54", "Commodore 128"))
        assertFalse(ArtMatch.matches("Die Erfindung des Geldes", "Erfindung"))
        assertFalse(ArtMatch.matches("Oe1 Nachtmusik", "Lounge Klaviermusik - Sexy Nachtmusik"))
    }

    @Test fun squareWindow() {
        assertEquals(200, SquareArt.window(1000, 400, 400f, 0.5f)) // centred on the face
        assertEquals(0, SquareArt.window(1000, 400, 50f, 0.4f))    // face near the edge
        assertEquals(600, SquareArt.window(1000, 400, 990f, 0.4f))
    }

    @Test fun queryHelpers() {
        assertEquals("Hector Berlioz L Enfance du Christ", ArtMatch.query("Hector Berlioz L_Enfance du Christ"))
        assertEquals("Günter Tolar", ArtMatch.umlautVariant("Guenter Tolar"))
        assertEquals(listOf("guenter", "tolar"), ArtMatch.significant("Günter Tolar"))
    }
}
