package app.pixelboard

import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.util.zip.CRC32

/** Byte formats of the iDotMatrix panels. All numbers are little endian. */
object Protocol {
    const val SIZE = 16
    const val PIXELS = SIZE * SIZE
    const val NAME_PREFIX = "IDM-"

    /** Places for designs that the panel keeps without power. It shows them in turns, in the order of the places. */
    const val SLOTS = 12

    /** Biggest piece of an upload, each piece gets its own header and its own acknowledgement. */
    private const val UPLOAD_CHUNK = 4096

    /** Keeps a pixel command below 256 bytes. */
    private const val MAX_PIXELS_PER_COMMAND = 100

    private const val TYPE_DRAWING = 0
    private const val TYPE_ANIMATION = 1
    private const val TYPE_PICTURE = 2
    private const val INDEX_SHOW_NOW = 13
    private const val DISPLAY_SECONDS = 5

    data class DeviceInfo(val firmware: String, val screenType: Int, val locked: Boolean) {
        val is16x16 get() = screenType == 1
    }

    enum class UploadStatus { NEXT, FINISHED, REJECTED }

    fun brightness(percent: Int) = bytes(5, 0, 4, 0x80, percent.coerceIn(5, 100))

    fun screen(on: Boolean) = bytes(5, 0, 7, 1, if (on) 1 else 0)

    /** The drawing mode is needed for single pixels. The panel shows nothing else until it is left again. */
    fun drawingMode(on: Boolean) = bytes(5, 0, 4, 1, if (on) 1 else 0)

    /** Sets the clock of the panel, which answers with its [DeviceInfo]. */
    fun setTime(t: LocalDateTime) = bytes(
        11, 0, 1, 0x80, t.year % 100, t.monthValue, t.dayOfMonth, t.dayOfWeek.value, t.hour, t.minute, t.second,
    )

    /** Commands that paint [pixels] (index to 0xRRGGBB), one or more for each color. */
    fun setPixels(pixels: Map<Int, Int>): List<ByteArray> =
        pixels.entries.groupBy({ it.value and 0xFFFFFF }, { it.key }).flatMap { (color, indices) ->
            indices.chunked(MAX_PIXELS_PER_COMMAND).map { part ->
                val length = 8 + 2 * part.size
                bytes(length and 0xFF, length shr 8, 5, 1, 0, color shr 16, color shr 8, color) +
                    part.flatMap { listOf((it % SIZE).toByte(), (it / SIZE).toByte()) }.toByteArray()
            }
        }

    /** Deletes everything that is stored on the panel. */
    fun deleteStored() = bytes(5 + SLOTS, 0, 2, 1, SLOTS) + ByteArray(SLOTS) { it.toByte() }

    /** A picture, needs no drawing mode. It is shown right away, or stored if [slot] is one of the [SLOTS]. */
    fun picture(data: ByteArray, slot: Int = INDEX_SHOW_NOW, seconds: Int = DISPLAY_SECONDS) =
        design(TYPE_PICTURE, data, slot, seconds)

    /** A GIF file that the panel repeats until something else is shown, or stores like a [picture]. */
    fun animation(gif: ByteArray, slot: Int = INDEX_SHOW_NOW, seconds: Int = DISPLAY_SECONDS) =
        design(TYPE_ANIMATION, gif, slot, seconds)

    private fun design(type: Int, data: ByteArray, slot: Int, seconds: Int): List<ByteArray> {
        require(slot in 0 until SLOTS || slot == INDEX_SHOW_NOW)
        require(seconds in 1..0xFFFF)
        val crc = CRC32().apply { update(data) }.value.toInt()
        return chunks(data) { chunk, marker ->
            int16(chunk.size + 16) + bytes(type, 0, marker) + int32(data.size) + int32(crc) +
                int16(seconds) + bytes(slot)
        }
    }

    /** A picture for the drawing mode. */
    fun drawing(data: ByteArray): List<ByteArray> = chunks(data) { chunk, marker ->
        int16(chunk.size + 9) + bytes(TYPE_DRAWING, 0, marker) + int32(data.size)
    }

    fun rgb(pixels: IntArray): ByteArray {
        val out = ByteArrayOutputStream(pixels.size * 3)
        for (p in pixels) {
            out.write(p shr 16)
            out.write(p shr 8)
            out.write(p)
        }
        return out.toByteArray()
    }

    fun parseDeviceInfo(n: ByteArray): DeviceInfo? {
        if (n.size < 8 || n.u(2) != 1 || n.u(3) != 0x80) return null
        return DeviceInfo("${n.u(4)}.%02d".format(n.u(5)), n.u(7), n.size > 8 && n.u(8) == 1)
    }

    /** Reads the answer to an upload of the type that [upload] has, null if [n] is something else. */
    fun parseUploadStatus(upload: ByteArray, n: ByteArray): UploadStatus? {
        if (n.size < 5 || n.u(0) != 5 || n.u(2) != upload.u(2) || n.u(3) != 0) return null
        return if (upload.u(2) == TYPE_DRAWING) when (n.u(4)) {
            2 -> UploadStatus.NEXT
            0, 1 -> UploadStatus.FINISHED
            else -> null
        } else when (n.u(4)) {
            1 -> UploadStatus.NEXT
            3 -> UploadStatus.FINISHED
            0, 2 -> UploadStatus.REJECTED
            else -> null
        }
    }

    private fun chunks(data: ByteArray, header: (ByteArray, Int) -> ByteArray): List<ByteArray> =
        (data.indices step UPLOAD_CHUNK).map { start ->
            val chunk = data.copyOfRange(start, minOf(start + UPLOAD_CHUNK, data.size))
            header(chunk, if (start == 0) 0 else 2) + chunk
        }

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun int16(v: Int) = bytes(v, v shr 8)
    private fun int32(v: Int) = bytes(v, v shr 8, v shr 16, v shr 24)
}

fun ByteArray.u(i: Int) = this[i].toInt() and 0xFF

fun ByteArray.hex(limit: Int = 32) =
    take(limit).joinToString(" ") { "%02x".format(it) } + if (size > limit) " … ($size Bytes)" else ""
