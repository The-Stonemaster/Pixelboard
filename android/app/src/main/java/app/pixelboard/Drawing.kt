package app.pixelboard

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** The 16x16 picture with its undo history. Colors are 0xRRGGBB. */
class Drawing {
    val pixels = IntArray(Protocol.PIXELS)
    private val history = ArrayDeque<IntArray>()

    val canUndo get() = history.isNotEmpty()

    /** Call before a change that the user can undo as one step. */
    fun remember() {
        if (history.lastOrNull()?.contentEquals(pixels) == true) return
        history.addLast(pixels.copyOf())
        if (history.size > 50) history.removeFirst()
    }

    fun undo() {
        while (history.isNotEmpty()) {
            val previous = history.removeLast()
            if (!previous.contentEquals(pixels)) return replace(previous)
        }
    }

    fun replace(new: IntArray) {
        new.copyInto(pixels)
    }

    /** Colors the connected area of one color. */
    fun fill(index: Int, color: Int) {
        val old = pixels[index]
        if (old == color) return
        val open = ArrayDeque(listOf(index))
        while (open.isNotEmpty()) {
            val i = open.removeLast()
            if (pixels[i] != old) continue
            pixels[i] = color
            val x = i % Protocol.SIZE
            if (x > 0) open.addLast(i - 1)
            if (x < Protocol.SIZE - 1) open.addLast(i + 1)
            if (i >= Protocol.SIZE) open.addLast(i - Protocol.SIZE)
            if (i < Protocol.PIXELS - Protocol.SIZE) open.addLast(i + Protocol.SIZE)
        }
    }

    fun serialize() = pixels.joinToString("") { "%06x".format(it) }

    fun restore(text: String?) {
        if (text?.length != Protocol.PIXELS * 6) return
        val parsed = text.chunked(6).map { it.toIntOrNull(16) ?: return }
        replace(parsed.toIntArray())
    }

    companion object {
        /** All pixels on the line between two pixels, for fast finger movements. */
        fun line(from: Int, to: Int): List<Int> {
            val size = Protocol.SIZE
            val dx = to % size - from % size
            val dy = to / size - from / size
            val steps = max(kotlin.math.abs(dx), kotlin.math.abs(dy))
            if (steps == 0) return listOf(to)
            return (0..steps).map {
                val x = from % size + (dx * it / steps.toFloat()).roundToInt()
                val y = from / size + (dy * it / steps.toFloat()).roundToInt()
                y * size + x
            }
        }

        /**
         * Scales ARGB [source] to 16x16 by averaging the light of the area behind each pixel, on black.
         * With [crop] the middle square fills the panel, otherwise the whole picture gets black bars.
         */
        fun scale(source: IntArray, width: Int, height: Int, crop: Boolean): IntArray {
            val square = (if (crop) min(width, height) else max(width, height)).toDouble()
            val left = (width - square) / 2
            val top = (height - square) / 2
            val step = square / Protocol.SIZE
            return IntArray(Protocol.PIXELS) { i ->
                val x0 = left + i % Protocol.SIZE * step
                val y0 = top + i / Protocol.SIZE * step
                average(source, width, height, x0, y0, x0 + step, y0 + step)
            }
        }

        private fun average(
            source: IntArray, width: Int, height: Int, x0: Double, y0: Double, x1: Double, y1: Double,
        ): Int {
            val sum = DoubleArray(3)
            for (y in max(0, y0.toInt())..min(height - 1, y1.toInt())) {
                val h = min(y1, y + 1.0) - max(y0, y.toDouble())
                if (h <= 0) continue
                for (x in max(0, x0.toInt())..min(width - 1, x1.toInt())) {
                    val w = min(x1, x + 1.0) - max(x0, x.toDouble())
                    if (w <= 0) continue
                    val p = source[y * width + x]
                    val weight = w * h * (p ushr 24) / 255.0
                    for (c in 0..2) sum[c] += weight * LINEAR[p shr (16 - 8 * c) and 0xFF]
                }
            }
            val area = (x1 - x0) * (y1 - y0)
            return sum.fold(0) { color, light ->
                (color shl 8) or (255 * (light / area).pow(1 / 2.2)).roundToInt().coerceIn(0, 255)
            }
        }

        private val LINEAR = DoubleArray(256) { (it / 255.0).pow(2.2) }
    }
}
