package app.pixelboard

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.IOException
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.concurrent.Executors

/** The panel as the user interface sees it. Call it from the main thread, the work runs in the background. */
class Panel(private val context: Context) {
    sealed interface State {
        data object Disconnected : State
        data object Connecting : State
        data class Connected(val name: String, val info: Protocol.DeviceInfo?) : State
    }

    enum class Event { SENT, SENT_PIXELS, CONNECT_FAILED, LOST, SEND_FAILED, STORED, STORED_UNCLEARED, CLEARED }

    var state: State = State.Disconnected
        private set
    var onState: ((State) -> Unit)? = null
    var onEvent: ((Event) -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val lines = ArrayDeque<String>()
    private val pendingPixels = LinkedHashMap<Int, Int>()

    /** Counts connections, so that late results of an old one are ignored. */
    @Volatile private var session = 0
    @Volatile private var transport: GattTransport? = null
    private var client: PanelClient? = null // worker thread only

    fun connect(device: BluetoothDevice, name: String) {
        disconnect()
        val id = session
        setState(State.Connecting)
        worker.execute {
            for (attempt in 1..3) {
                if (id != session) return@execute
                log("Verbinde mit $name, Versuch $attempt")
                val link = GattTransport(context, device, ::log) { main.post { lost(id) } }
                transport = link
                try {
                    if (id != session) throw IOException("abgebrochen")
                    link.connect()
                    val panel = PanelClient(link, log = ::log)
                    val info = panel.readDeviceInfo()
                    log("Geräteinfo: ${info ?: "keine Antwort"}")
                    client = panel
                    main.post { if (id == session) setState(State.Connected(name, info)) }
                    return@execute
                } catch (e: IOException) {
                    log("Fehler: ${e.message}")
                    link.close()
                    Thread.sleep(700)
                }
            }
            main.post {
                if (id != session) return@post
                setState(State.Disconnected)
                onEvent?.invoke(Event.CONNECT_FAILED)
            }
        }
    }

    fun disconnect() {
        session++
        transport?.close()
        transport = null
        synchronized(pendingPixels) { pendingPixels.clear() }
        worker.execute { client = null }
        setState(State.Disconnected)
    }

    fun show(pixels: IntArray, live: Boolean, silent: Boolean = false) {
        val copy = pixels.copyOf()
        // the whole picture replaces single pixels that still wait
        synchronized(pendingPixels) { pendingPixels.clear() }
        run {
            val result = it.show(copy, live)
            if (!silent) event(if (result == PanelClient.SendResult.UPLOADED) Event.SENT else Event.SENT_PIXELS)
        }
    }

    fun play(frames: List<IntArray>, frameMs: Int) {
        synchronized(pendingPixels) { pendingPixels.clear() }
        run {
            it.play(GifEncoder.encode(frames, frameMs))
            event(Event.SENT)
        }
    }

    /** Replaces the designs that the panel keeps. [progress] gets the number of the design that is sent, from 1. */
    fun store(designs: List<Motif>, seconds: Int, progress: (Int) -> Unit) {
        synchronized(pendingPixels) { pendingPixels.clear() }
        run {
            val cleared = it.store(designs, seconds) { number -> main.post { progress(number) } }
            event(if (cleared) Event.STORED else Event.STORED_UNCLEARED)
        }
    }

    fun clearStored() {
        synchronized(pendingPixels) { pendingPixels.clear() }
        run {
            if (!it.clearStored()) throw IOException("Löschen nicht bestätigt")
            event(Event.CLEARED)
        }
    }

    /** Paints pixels while drawing. Pixels that pile up during a transfer go out together. */
    fun setPixels(pixels: Map<Int, Int>) {
        val idle = synchronized(pendingPixels) {
            pendingPixels.isEmpty().also { pendingPixels.putAll(pixels) }
        }
        if (idle) run { client ->
            val batch = synchronized(pendingPixels) { LinkedHashMap(pendingPixels).also { pendingPixels.clear() } }
            if (batch.isNotEmpty()) client.setPixels(batch)
        }
    }

    fun setBrightness(percent: Int) = run { it.setBrightness(percent) }

    fun setScreen(on: Boolean) = run { it.setScreen(on) }

    fun logText(): String = synchronized(lines) { lines.joinToString("\n") }

    fun log(line: String) {
        val time = LocalTime.now().truncatedTo(ChronoUnit.MILLIS)
        synchronized(lines) {
            lines.addLast("$time $line")
            while (lines.size > 400) lines.removeFirst()
        }
    }

    private fun run(action: (PanelClient) -> Unit) {
        val id = session
        worker.execute {
            val panel = client
            if (panel == null || id != session) return@execute
            try {
                action(panel)
            } catch (e: IOException) {
                log("Fehler: ${e.message}")
                if (id == session) event(Event.SEND_FAILED)
            }
        }
    }

    private fun lost(id: Int) {
        if (id != session) return
        disconnect()
        onEvent?.invoke(Event.LOST)
    }

    private fun event(event: Event) {
        main.post { onEvent?.invoke(event) }
    }

    private fun setState(new: State) {
        state = new
        onState?.invoke(new)
    }
}
