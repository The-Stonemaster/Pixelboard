package app.pixelboard

import java.io.ByteArrayOutputStream

/**
 * Writes 16x16 animations the way the panel likes them: one color table for all frames, full frames, no extras.
 * The panel repeats every animation, so there is no loop block.
 */
object GifEncoder {
    fun encode(frames: List<IntArray>, frameMs: Int): ByteArray {
        val (table, indexed) = index(frames)
        val bits = maxOf(2, 32 - Integer.numberOfLeadingZeros(table.size - 1))
        val out = ByteArrayOutputStream()
        out.write("GIF89a".toByteArray())
        out.write16(Protocol.SIZE)
        out.write16(Protocol.SIZE)
        out.write(0xF0 or (bits - 1)) // global table with 2^bits colors
        out.write(0)
        out.write(0)
        for (i in 0 until (1 shl bits)) out.write(Protocol.rgb(intArrayOf(table.getOrElse(i) { 0 })))
        for (frame in indexed) {
            out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 4)) // keep the frame until the next one
            out.write16(frameMs / 10)
            out.write16(0)
            out.write(0x2C)
            out.write16(0)
            out.write16(0)
            out.write16(Protocol.SIZE)
            out.write16(Protocol.SIZE)
            out.write(0)
            out.write(bits)
            compress(frame, bits).asIterable().chunked(255).forEach {
                out.write(it.size)
                out.write(it.toByteArray())
            }
            out.write(0)
        }
        out.write(0x3B)
        return out.toByteArray()
    }

    /** Replaces colors by their place in a common table. Drops the lowest color bits if there are more than 256. */
    private fun index(frames: List<IntArray>): Pair<List<Int>, List<IntArray>> {
        var mask = 0xFFFFFF
        while (true) {
            val table = frames.flatMap { f -> f.map { it and mask } }.distinct()
            if (table.size <= 256) {
                val places = table.withIndex().associate { it.value to it.index }
                return table to frames.map { f -> IntArray(f.size) { places.getValue(f[it] and mask) } }
            }
            mask = mask and (mask shl 1) and 0xFEFEFE
        }
    }

    /** The LZW variant of GIF. */
    private fun compress(pixels: IntArray, bits: Int): ByteArray {
        val out = ByteArrayOutputStream()
        var buffer = 0
        var filled = 0
        fun emit(code: Int, width: Int) {
            buffer = buffer or (code shl filled)
            filled += width
            while (filled >= 8) {
                out.write(buffer)
                buffer = buffer ushr 8
                filled -= 8
            }
        }

        // 256 pixels never fill the table of 4096 codes, so it needs no reset
        val clear = 1 shl bits
        val codes = HashMap<Int, Int>()
        var next = clear + 2
        var width = bits + 1
        emit(clear, width)
        var prefix = pixels[0]
        for (i in 1 until pixels.size) {
            val key = (prefix shl 8) or pixels[i]
            val known = codes[key]
            if (known != null) {
                prefix = known
                continue
            }
            emit(prefix, width)
            codes[key] = next
            if (next == 1 shl width) width++
            next++
            prefix = pixels[i]
        }
        emit(prefix, width)
        // the reader adds one more entry before it reads the end code
        if (next == 1 shl width) width++
        emit(clear + 1, width)
        if (filled > 0) out.write(buffer)
        return out.toByteArray()
    }

    private fun ByteArrayOutputStream.write16(v: Int) {
        write(v)
        write(v shr 8)
    }
}
