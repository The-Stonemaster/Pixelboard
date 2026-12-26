package app.pixelboard

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.CRC32

/** A simulated 16x16 panel that behaves as the protocol descriptions say. */
private class FakePanel(val takesUploads: Boolean = true) : Transport {
    val screen = IntArray(256)
    var drawing = true // left over from an earlier connection
    var uploads = 0
    var gif = ByteArray(0)
    var rejections = 0
    private val answers = ArrayDeque<ByteArray>()

    /** What stays without power: type, seconds and data of each slot. */
    class Stored(val type: Int, val seconds: Int, val data: ByteArray)
    val slots = arrayOfNulls<Stored>(12)
    var confirmsDelete = true
    var brokenSlot = -1

    override fun write(data: ByteArray) {
        assertEquals(data.size, data.u(0) + 256 * data.u(1))
        when (data.u(2) to data.u(3)) {
            4 to 1 -> drawing = data.u(4) == 1
            5 to 1 -> if (drawing) for (i in 8 until data.size step 2) {
                screen[data.u(i + 1) * 16 + data.u(i)] = color(data, 5)
            }
            2 to 1 -> {
                assertEquals(data.u(4), data.size - 5)
                if (confirmsDelete) {
                    for (i in 5 until data.size) slots[data.u(i)] = null
                    answer(5, 0, 2, 1, 1)
                }
            }
            2 to 0 -> if (data.u(15) != 13) store(data) else upload(data, 16, !drawing, 3) {
                assertEquals(CRC32().apply { update(it) }.value, (0..3).sumOf { i -> data.u(9 + i).toLong() shl (8 * i) })
            }
            1 to 0 -> {
                if (rejections-- > 0) return answer(5, 0, 1, 0, 0)
                assertEquals(false, drawing)
                if (data.u(15) != 13) return store(data)
                if (data.u(4) == 0) gif = ByteArray(0)
                gif += data.copyOfRange(16, data.size)
                val total = data.u(5) + 256 * data.u(6)
                answer(5, 0, 1, 0, if (gif.size == total) 3 else 1)
            }
            0 to 0 -> upload(data, 9, drawing, 1) {}
            1 to 0x80 -> answer(9, 0, 1, 0x80, 5, 9, 1, 1, 0)
            else -> answer(5, 0, data.u(2), data.u(3), 1)
        }
    }

    private fun store(data: ByteArray) {
        assertEquals(false, drawing)
        val slot = data.u(15)
        if (slot == brokenSlot) return answer(5, 0, data.u(2), 0, 2)
        val old = if (data.u(4) == 0) ByteArray(0) else slots[slot]!!.data
        val all = old + data.copyOfRange(16, data.size)
        slots[slot] = Stored(data.u(2), data.u(13) + 256 * data.u(14), all)
        val done = all.size == data.u(5) + 256 * data.u(6)
        if (done) assertEquals(CRC32().apply { update(all) }.value, (0..3).sumOf { i -> data.u(9 + i).toLong() shl (8 * i) })
        answer(5, 0, data.u(2), 0, if (done) 3 else 1)
    }

    private fun upload(data: ByteArray, header: Int, visible: Boolean, finished: Int, check: (ByteArray) -> Unit) {
        if (!takesUploads) return
        uploads++
        val rgb = data.copyOfRange(header, data.size)
        assertEquals(768, rgb.size)
        assertEquals(768, data.u(5) + 256 * data.u(6))
        check(rgb)
        if (visible) for (i in screen.indices) screen[i] = color(rgb, 3 * i)
        answer(5, 0, data.u(2), 0, finished)
    }

    private fun color(d: ByteArray, i: Int) = (d.u(i) shl 16) or (d.u(i + 1) shl 8) or d.u(i + 2)
    private fun answer(vararg v: Int) { answers.addLast(ByteArray(v.size) { v[it].toByte() }) }
    override fun receive(timeoutMs: Long) = answers.removeFirstOrNull()
    override fun clearReceived() = answers.clear()
}

class PanelClientTest {
    private val picture = IntArray(256) { (it * 65_537 + 1234) and 0xFFFFFF }

    @Test fun deviceInfo() = assertTrue(PanelClient(FakePanel()).readDeviceInfo()!!.is16x16)

    @Test fun pictureLeavesDrawingMode() {
        val panel = FakePanel()
        assertEquals(PanelClient.SendResult.UPLOADED, PanelClient(panel).show(picture, live = false))
        assertArrayEquals(picture, panel.screen)
    }

    @Test fun liveDrawing() {
        val panel = FakePanel()
        val client = PanelClient(panel)
        client.show(picture, live = false)
        client.show(picture, live = true)
        client.setPixels(mapOf(17 to 0xFF0000, 255 to 0x00FF00))
        assertEquals(0xFF0000, panel.screen[17])
        assertEquals(0x00FF00, panel.screen[255])
        assertEquals(picture[18], panel.screen[18])
        client.show(picture, live = false)
        assertArrayEquals(picture, panel.screen)
    }

    @Test fun animationInSeveralParts() {
        val panel = FakePanel().apply { rejections = 1 }
        val gif = ByteArray(9000) { it.toByte() }
        PanelClient(panel, retryDelayMs = 0).play(gif)
        assertArrayEquals(gif, panel.gif)
    }

    @Test(expected = java.io.IOException::class) fun rejectedAnimationIsAnError() =
        PanelClient(FakePanel().apply { rejections = 9 }, retryDelayMs = 0).play(ByteArray(10))

    private val still = Motif("still", "", 0) { listOf(picture) }
    private val moving = Motif("moving", "", 100) { List(40) { i -> IntArray(256) { (it * 7 + i) % 50 * 3 } } }

    @Test fun storesDesignsInOrderAndRemovesTheOldOnes() {
        val panel = FakePanel()
        val client = PanelClient(panel, retryDelayMs = 0)
        assertTrue(client.store(List(12) { still }, 5))
        assertTrue(panel.slots.all { it != null })

        client.show(picture, live = true) // storing has to leave the drawing mode
        val progress = mutableListOf<Int>()
        assertTrue(client.store(listOf(moving, still), 300, progress::add))
        assertEquals(listOf(1, 2), progress)
        assertEquals(listOf(1, 2), panel.slots.filterNotNull().map { it.type })
        assertEquals(listOf(300, 300), panel.slots.filterNotNull().map { it.seconds })
        val gif = GifEncoder.encode(moving.frames, 100)
        assertTrue(gif.size > 4096)
        assertArrayEquals(gif, panel.slots[0]!!.data)
        assertArrayEquals(Protocol.rgb(picture), panel.slots[1]!!.data)

        assertTrue(client.clearStored())
        assertTrue(panel.slots.all { it == null })
    }

    @Test fun missingConfirmationOfDeletingIsReported() {
        val panel = FakePanel().apply { confirmsDelete = false }
        val client = PanelClient(panel, uploadTimeoutMs = 50, retryDelayMs = 0)
        assertEquals(false, client.store(listOf(still), 5))
        assertArrayEquals(Protocol.rgb(picture), panel.slots[0]!!.data)
        assertEquals(false, client.clearStored())
    }

    @Test(expected = java.io.IOException::class) fun rejectedSlotIsAnError() {
        PanelClient(FakePanel().apply { brokenSlot = 1 }, retryDelayMs = 0).store(listOf(still, moving), 5)
    }

    @Test(expected = IllegalArgumentException::class) fun moreDesignsThanSlots() {
        PanelClient(FakePanel()).store(List(13) { still }, 5)
    }

    @Test fun fallsBackToPixels() {
        val panel = FakePanel(takesUploads = false)
        assertEquals(PanelClient.SendResult.PIXEL_BY_PIXEL, PanelClient(panel).show(picture, live = false))
        assertArrayEquals(picture, panel.screen)
    }
}
