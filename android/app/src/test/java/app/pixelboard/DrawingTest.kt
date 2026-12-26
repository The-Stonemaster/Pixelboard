package app.pixelboard

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class DrawingTest {
    private val opaque = 0xFF000000.toInt()

    @Test fun pixelArtStaysExact() {
        val art = IntArray(256) { (it * 77_777) and 0xFFFFFF }
        assertArrayEquals(art, Drawing.scale(IntArray(256) { art[it] or opaque }, 16, 16, true))
        val big = IntArray(48 * 48) { art[it / 48 / 3 * 16 + it % 48 / 3] or opaque }
        assertArrayEquals(art, Drawing.scale(big, 48, 48, true))
    }

    @Test fun cropAndFit() {
        val wide = IntArray(64 * 32) { opaque or 0xFFFFFF }
        assertEquals(256, Drawing.scale(wide, 64, 32, true).count { it == 0xFFFFFF })
        val fit = Drawing.scale(wide, 64, 32, false)
        assertEquals(128, fit.count { it == 0xFFFFFF })
        assertEquals(0, fit[0])
    }

    @Test fun transparentIsBlack() = assertEquals(0, Drawing.scale(IntArray(256) { 0xFFFFFF }, 16, 16, true).max())

    @Test fun lineHasNoGaps() {
        val line = Drawing.line(0, 16 * 5 + 15)
        assertEquals(16, line.size)
        assertEquals(0, line.first())
        assertEquals(95, line.last())
    }

    @Test fun fillStopsAtBorders() {
        val d = Drawing()
        for (y in 0..15) d.pixels[y * 16 + 8] = 1
        d.remember()
        d.fill(0, 5)
        assertEquals(128, d.pixels.count { it == 5 })
        assertEquals(0, d.pixels[9])
        d.undo()
        assertEquals(0, d.pixels[0])
    }

    @Test fun saveAndRestore() {
        val d = Drawing().apply { pixels[3] = 0x00FF01 }
        assertArrayEquals(d.pixels, Drawing().apply { restore(d.serialize()) }.pixels)
    }
}
