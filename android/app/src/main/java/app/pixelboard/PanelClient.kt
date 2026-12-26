package app.pixelboard

import java.io.IOException
import java.time.LocalDateTime

/** A connected link to a panel. All calls block. */
interface Transport {
    /** Writes [data], split into packets if needed. */
    @Throws(IOException::class)
    fun write(data: ByteArray)

    /** Next message of the panel, or null after [timeoutMs]. */
    @Throws(IOException::class)
    fun receive(timeoutMs: Long): ByteArray?

    fun clearReceived()
}

/** Talks to the panel over a [Transport]. Not thread safe, use it from one thread. */
class PanelClient(
    private val transport: Transport,
    private val uploadTimeoutMs: Long = 5000,
    private val retryDelayMs: Long = 700,
    private val log: (String) -> Unit = {},
) {
    enum class SendResult { UPLOADED, PIXEL_BY_PIXEL }

    /** Unknown at first, an earlier connection may have left the panel in it. */
    private var drawingMode: Boolean? = null
    private var uploadsWork = true

    fun readDeviceInfo(now: LocalDateTime = LocalDateTime.now()): Protocol.DeviceInfo? {
        transport.clearReceived()
        transport.write(Protocol.setTime(now))
        return await(1500) { Protocol.parseDeviceInfo(it) }
    }

    fun setBrightness(percent: Int) { command(Protocol.brightness(percent)) }

    fun setScreen(on: Boolean) { command(Protocol.screen(on)) }

    /**
     * Shows a whole picture. With [live] the panel stays in the drawing mode, so that [setPixels] can follow.
     * Panels that do not take uploads get every pixel as a command instead.
     */
    fun show(pixels: IntArray, live: Boolean): SendResult {
        require(pixels.size == Protocol.PIXELS)
        if (uploadsWork) {
            setDrawingMode(live)
            val rgb = Protocol.rgb(pixels)
            if (upload(if (live) Protocol.drawing(rgb) else Protocol.picture(rgb))) return SendResult.UPLOADED
            log("Upload nicht bestätigt, sende ab jetzt Pixel für Pixel")
            uploadsWork = false
        }
        setPixels(pixels.withIndex().associate { it.index to it.value })
        return SendResult.PIXEL_BY_PIXEL
    }

    /** Plays a GIF file. */
    fun play(gif: ByteArray) {
        setDrawingMode(false)
        if (!retry("Animation") { upload(Protocol.animation(gif)) }) throw IOException("Animation abgelehnt")
    }

    /**
     * Replaces everything that is stored on the panel by [designs], which it then shows in turns for [seconds] each.
     * [progress] gets the number of the design that is sent next, from 1.
     * Returns false if the panel did not confirm that the old designs are gone.
     */
    fun store(designs: List<Motif>, seconds: Int, progress: (Int) -> Unit = {}): Boolean {
        require(designs.size in 1..Protocol.SLOTS)
        val cleared = clearStored()
        designs.forEachIndexed { slot, design ->
            progress(slot + 1)
            val chunks = if (design.frames.size == 1) {
                Protocol.picture(Protocol.rgb(design.frames[0]), slot, seconds)
            } else {
                Protocol.animation(GifEncoder.encode(design.frames, design.frameMs), slot, seconds)
            }
            if (!retry("Speicherplatz $slot") { upload(chunks) }) throw IOException("Speicherplatz $slot abgelehnt")
        }
        log("${designs.size} Designs gespeichert, je $seconds s")
        return cleared
    }

    /** Deletes everything that is stored on the panel. Returns false if the panel did not confirm it. */
    fun clearStored(): Boolean {
        setDrawingMode(false)
        return retry("Löschen") { command(Protocol.deleteStored(), uploadTimeoutMs) }
    }

    /** The panel may need a moment after another mode or a transfer. */
    private fun retry(what: String, action: () -> Boolean): Boolean {
        repeat(3) { attempt ->
            if (attempt > 0) Thread.sleep(retryDelayMs)
            if (action()) return true
            log("$what nicht angenommen, Versuch ${attempt + 1}")
        }
        return false
    }

    /** Paints some pixels, index to 0xRRGGBB. */
    fun setPixels(pixels: Map<Int, Int>) {
        setDrawingMode(true)
        Protocol.setPixels(pixels).forEach(transport::write)
    }

    private fun setDrawingMode(on: Boolean) {
        if (drawingMode == on) return
        transport.write(Protocol.drawingMode(on))
        drawingMode = on
    }

    private fun upload(chunks: List<ByteArray>): Boolean {
        for (chunk in chunks) {
            transport.clearReceived()
            transport.write(chunk)
            when (await(uploadTimeoutMs) { Protocol.parseUploadStatus(chunk, it) }) {
                Protocol.UploadStatus.NEXT -> continue
                Protocol.UploadStatus.FINISHED -> return true
                Protocol.UploadStatus.REJECTED, null -> return false
            }
        }
        return true
    }

    /** Sends a command and tells if the panel confirmed it. For most commands that only matters for the log. */
    private fun command(data: ByteArray, timeoutMs: Long = 1000): Boolean {
        transport.clearReceived()
        transport.write(data)
        val status = await(timeoutMs) { if (it.size >= 5 && it.u(2) == data.u(2) && it.u(3) == data.u(3)) it.u(4) else null }
        if (status != 1) log("Befehl ${data.hex()}: ${if (status == null) "keine Antwort" else "Status $status"}")
        return status == 1
    }

    private fun <T : Any> await(timeoutMs: Long, parse: (ByteArray) -> T?): T? {
        val end = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            val left = (end - System.nanoTime()) / 1_000_000
            if (left <= 0) return null
            val message = transport.receive(left) ?: return null
            parse(message)?.let { return it }
        }
    }
}
