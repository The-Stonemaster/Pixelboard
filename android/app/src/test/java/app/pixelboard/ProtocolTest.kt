package app.pixelboard

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** Expected bytes are written down from the published protocol descriptions, not produced by the app code. */
class ProtocolTest {
    private fun b(hex: String) = hex.split(" ").map { it.toInt(16).toByte() }.toByteArray()

    @Test fun commands() {
        assertArrayEquals(b("05 00 04 80 32"), Protocol.brightness(50))
        assertArrayEquals(b("05 00 04 80 05"), Protocol.brightness(0))
        assertArrayEquals(b("05 00 07 01 01"), Protocol.screen(true))
        assertArrayEquals(b("05 00 04 01 01"), Protocol.drawingMode(true))
        // Thursday is day 4
        assertArrayEquals(b("0b 00 01 80 1a 0c 18 04 15 1e 05"), Protocol.setTime(LocalDateTime.of(2026, 12, 24, 21, 30, 5)))
    }

    @Test fun pixelsAreGroupedByColor() {
        val commands = Protocol.setPixels(linkedMapOf(1 to 0xFF6A00, 0 to 0x0000FF, 255 to 0xFF6A00))
        assertEquals(2, commands.size)
        assertArrayEquals(b("0c 00 05 01 00 ff 6a 00 01 00 0f 0f"), commands[0])
        assertArrayEquals(b("0a 00 05 01 00 00 00 ff 00 00"), commands[1])
    }

    @Test fun manyPixelsAreSplit() {
        val commands = Protocol.setPixels((0..255).associateWith { 0 })
        assertEquals(listOf(208, 208, 120), commands.map { it.size })
        commands.forEach { assertEquals(it.size, it.u(0) + 256 * it.u(1)) }
    }

    @Test fun uploadHeaders() {
        // 0xCBF43926 is the published CRC32 of "123456789"
        val data = "123456789".toByteArray()
        assertArrayEquals(b("19 00 02 00 00 09 00 00 00 26 39 f4 cb 05 00 0d") + data, Protocol.picture(data).single())
        assertArrayEquals(b("12 00 00 00 00 09 00 00 00") + data, Protocol.drawing(data).single())
    }

    @Test fun storedDesigns() {
        val data = "123456789".toByteArray()
        assertArrayEquals(b("19 00 02 00 00 09 00 00 00 26 39 f4 cb 2c 01 0b") + data, Protocol.picture(data, 11, 300).single())
        assertArrayEquals(b("19 00 01 00 00 09 00 00 00 26 39 f4 cb 0a 00 00") + data, Protocol.animation(data, 0, 10).single())
        assertArrayEquals(b("11 00 02 01 0c 00 01 02 03 04 05 06 07 08 09 0a 0b"), Protocol.deleteStored())
    }

    @Test fun longUploadsAreSplit() {
        val parts = Protocol.picture(ByteArray(5000))
        assertEquals(listOf(4112, 920), parts.map { it.size })
        assertEquals(listOf(0, 2), parts.map { it.u(4) })
    }

    @Test fun answers() {
        val picture = Protocol.picture(ByteArray(768))[0]
        val drawing = Protocol.drawing(ByteArray(768))[0]
        assertEquals(Protocol.UploadStatus.FINISHED, Protocol.parseUploadStatus(picture, b("05 00 02 00 03")))
        assertEquals(Protocol.UploadStatus.REJECTED, Protocol.parseUploadStatus(picture, b("05 00 02 00 00")))
        assertEquals(Protocol.UploadStatus.FINISHED, Protocol.parseUploadStatus(drawing, b("05 00 00 00 01")))
        assertNull(Protocol.parseUploadStatus(picture, b("05 00 04 80 01")))
        // the example of a 64x64 panel, and the same with the type of a 16x16
        assertEquals(Protocol.DeviceInfo("5.09", 4, false), Protocol.parseDeviceInfo(b("09 00 01 80 05 09 01 04 00")))
        assertTrue(Protocol.parseDeviceInfo(b("09 00 01 80 05 09 01 01 00"))!!.is16x16)
    }
}
