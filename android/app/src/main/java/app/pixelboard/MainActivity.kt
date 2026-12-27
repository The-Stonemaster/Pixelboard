package app.pixelboard

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.drawable.GradientDrawable
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.IOException
import kotlin.math.max

class MainActivity : Activity() {
    private enum class Tool(val button: Int) { PEN(R.id.pen), ERASER(R.id.eraser), FILL(R.id.fill) }

    private val panel by lazy { (application as PixelboardApp).panel }
    private val settings: SharedPreferences by lazy { getSharedPreferences("pixelboard", MODE_PRIVATE) }
    private val drawing = Drawing()
    private var tool = Tool.PEN
    private var color = PALETTE.first()
    private var customColor = 0x7FD1FF
    private var live = false
    private var screenOn = true
    private var scanner: Scanner? = null
    private var picker: AnimationPicker? = null
    private var storing: AlertDialog? = null
    private val updates by lazy { UpdatePrompt(this, (application as PixelboardApp).updater, panel::log) }
    private val textures by lazy { TextureStore(File(filesDir, "textures")) }

    private val grid by lazy { findViewById<PixelGridView>(R.id.grid) }
    private val swatches = LinkedHashMap<View, Int>()
    private lateinit var customSwatch: TextView

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(R.layout.main)
        val root = findViewById<View>(R.id.root)
        if (Build.VERSION.SDK_INT >= 30) root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        drawing.restore(settings.getString("drawing", null))
        customColor = settings.getInt("custom", customColor)
        grid.pixels = drawing.pixels
        grid.onStart = ::startStroke
        grid.onMove = { from, to -> if (tool != Tool.FILL) paint(Drawing.line(from, to)) }

        Tool.entries.forEach { t -> click(t.button) { tool = t; showTool() } }
        click(R.id.undo) { drawing.undo(); drawingReplaced() }
        click(R.id.clear) { drawing.remember(); drawing.pixels.fill(0); drawingReplaced() }
        click(R.id.load) {
            val pick = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
            startActivityForResult(pick, REQUEST_IMAGE)
        }
        click(R.id.animate) {
            picker = AnimationPicker(this, settings, textures, ::chooseTextureFiles, ::play).also { it.show() }
        }
        click(R.id.live) { setLive(!live) }
        click(R.id.send) { panel.show(drawing.pixels, live) }
        click(R.id.store) {
            StoragePicker(this, settings, textures, drawing.pixels.copyOf(), ::askStore, ::askClear).show()
        }
        click(R.id.connect) { if (panel.state == Panel.State.Disconnected) startScan() else panel.disconnect() }
        click(R.id.screen) { setScreen(!screenOn) }
        click(R.id.log) { showLog() }
        findViewById<SeekBar>(R.id.brightness).onRelease { panel.setBrightness(it + 5) }

        buildPalette()
        showTool()
        showUndo()
        panel.onState = ::showState
        panel.onEvent = ::showEvent
        showState(panel.state)
        if (state == null) updates.check()
        else if (state.getBoolean("key")) updates.changeKey() // Android closed the app while the browser was open
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putBoolean("key", updates.asksForKey)
    }

    override fun onPause() {
        super.onPause()
        settings.edit().putString("drawing", drawing.serialize()).putInt("custom", customColor).apply()
    }

    override fun onDestroy() {
        super.onDestroy()
        scanner?.dismiss()
        storing?.dismiss()
        updates.dismiss()
        panel.onState = null
        panel.onEvent = null
        if (isFinishing) panel.disconnect()
    }

    // Drawing

    private fun startStroke(index: Int) {
        drawing.remember()
        if (tool == Tool.FILL) {
            val before = drawing.pixels.copyOf()
            drawing.fill(index, color)
            val changed = drawing.pixels.indices.filter { drawing.pixels[it] != before[it] }
            if (live) panel.setPixels(changed.associateWith { drawing.pixels[it] })
            drawingChanged()
        } else paint(listOf(index))
    }

    private fun paint(indices: List<Int>) {
        val c = if (tool == Tool.ERASER) 0 else color
        val changed = indices.filter { drawing.pixels[it] != c }
        if (changed.isEmpty()) return
        changed.forEach { drawing.pixels[it] = c }
        if (live) panel.setPixels(changed.associateWith { c })
        drawingChanged()
    }

    private fun drawingReplaced() {
        if (live) panel.show(drawing.pixels, live = true, silent = true)
        drawingChanged()
    }

    private fun drawingChanged() {
        grid.invalidate()
        showUndo()
    }

    private fun showUndo() {
        findViewById<View>(R.id.undo).isEnabled = drawing.canUndo
    }

    private fun showTool() = Tool.entries.forEach { findViewById<View>(it.button).isSelected = it == tool }

    // Colors

    private fun buildPalette() {
        val rows = listOf(R.id.palette1, R.id.palette2).map { findViewById<LinearLayout>(it) }
        PALETTE.forEachIndexed { i, c ->
            val swatch = addSwatch(rows[i / 8])
            swatch.contentDescription = "#%06X".format(c)
            swatches[swatch] = c
            swatch.setOnClickListener { pickColor(c) }
        }
        customSwatch = addSwatch(rows[1])
        customSwatch.text = "+"
        customSwatch.contentDescription = getString(R.string.custom_color)
        customSwatch.setOnClickListener { editCustomColor() }
        showColors()
    }

    private fun addSwatch(row: LinearLayout): TextView {
        val swatch = TextView(this)
        swatch.gravity = android.view.Gravity.CENTER
        swatch.textSize = 20f
        val params = LinearLayout.LayoutParams(0, dp(38), 1f)
        params.setMargins(dp(3), dp(3), dp(3), dp(3))
        row.addView(swatch, params)
        return swatch
    }

    private fun pickColor(c: Int) {
        color = c
        if (tool == Tool.ERASER) tool = Tool.PEN
        showTool()
        showColors()
    }

    private fun showColors() {
        val custom = color !in PALETTE
        swatches.forEach { (view, c) -> view.background = swatch(c, c == color) }
        customSwatch.background = swatch(customColor, custom)
        customSwatch.setTextColor(if (Color.luminance(customColor or OPAQUE) > 0.35f) Color.BLACK else Color.WHITE)
    }

    private fun swatch(c: Int, selected: Boolean) = GradientDrawable().apply {
        setColor(c or OPAQUE)
        cornerRadius = dp(8).toFloat()
        setStroke(dp(if (selected) 4 else 0), getColor(R.color.text))
    }

    private fun editCustomColor() {
        val view = layoutInflater.inflate(R.layout.color, null)
        val preview = view.findViewById<View>(R.id.preview)
        val bars = listOf(R.id.hue, R.id.saturation, R.id.value).map { view.findViewById<SeekBar>(it) }
        val hsv = FloatArray(3).also { Color.colorToHSV(customColor or OPAQUE, it) }
        fun current() = Color.HSVToColor(
            floatArrayOf(bars[0].progress.toFloat(), bars[1].progress / 100f, bars[2].progress / 100f)) and 0xFFFFFF
        fun update() { preview.background = swatch(current(), false) }
        bars[0].progress = hsv[0].toInt()
        bars[1].progress = (hsv[1] * 100).toInt()
        bars[2].progress = (hsv[2] * 100).toInt()
        bars.forEach { it.onChange { update() } }
        update()
        AlertDialog.Builder(this)
            .setTitle(R.string.custom_color)
            .setView(view)
            .setPositiveButton(R.string.ok) { _, _ -> customColor = current(); pickColor(customColor) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // Pictures

    private fun loadImage(uri: Uri) {
        Thread {
            val bitmap = try {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val longest = max(info.size.width, info.size.height)
                    if (longest > 1024) decoder.setTargetSampleSize(longest / 512)
                }.copy(Bitmap.Config.ARGB_8888, false)
            } catch (e: Exception) { // broken files end in several kinds of exceptions
                panel.log("Bild nicht lesbar: $e")
                null
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (bitmap == null) toast(R.string.image_failed) else askCrop(bitmap)
            }
        }.start()
    }

    private fun askCrop(bitmap: Bitmap) {
        if (bitmap.width == bitmap.height) return useImage(bitmap, true)
        AlertDialog.Builder(this)
            .setTitle(R.string.crop_title)
            .setPositiveButton(R.string.crop_fill) { _, _ -> useImage(bitmap, true) }
            .setNegativeButton(R.string.crop_fit) { _, _ -> useImage(bitmap, false) }
            .show()
    }

    private fun useImage(bitmap: Bitmap, crop: Boolean) {
        val source = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(source, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        drawing.remember()
        drawing.replace(Drawing.scale(source, bitmap.width, bitmap.height, crop))
        drawingReplaced()
    }

    // Textures

    private fun chooseTextureFiles() {
        // game files and resource packs have no common type, TextureReader looks at the content
        val pick = Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        startActivityForResult(pick, REQUEST_TEXTURES)
    }

    private fun readTextures(uris: List<Uri>) {
        val progress = AlertDialog.Builder(this).setMessage(R.string.textures_reading).setCancelable(false).show()
        Thread {
            var failed = false
            val results = uris.mapNotNull { uri ->
                try {
                    contentResolver.openInputStream(uri)?.use { TextureReader.read(it, fileName(uri)) }
                } catch (e: Exception) { // file providers and broken files end in several kinds of exceptions
                    panel.log("Texturen nicht lesbar: $e")
                    failed = true
                    null
                }
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                progress.dismiss()
                val (archives, pictures) = results.partition { it.fromArchive }
                saveTextures(pictures.flatMap { it.textures })
                val offered = archives.flatMap { it.textures }.distinctBy { it.name }
                if (offered.isNotEmpty()) TexturePicker(this, offered, ::saveTextures).show()
                else if (failed) toast(R.string.textures_failed)
                else if (results.all { it.textures.isEmpty() }) toast(R.string.textures_missing)
            }
        }.start()
    }

    private fun saveTextures(new: List<Texture>) {
        if (new.isEmpty()) return
        Thread {
            val saved = try {
                new.forEach(textures::save)
                true
            } catch (e: IOException) {
                panel.log("Texturen nicht gespeichert: $e")
                false
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (!saved) toast(R.string.textures_failed)
                picker?.showTextures()
            }
        }.start()
    }

    private fun fileName(uri: Uri): String =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "textur"

    // Panel

    private fun setLive(on: Boolean) {
        live = on
        findViewById<View>(R.id.live).isSelected = on
        // without live the panel leaves its drawing mode, sending the picture again keeps it visible
        panel.show(drawing.pixels, on, silent = true)
    }

    private fun play(motif: Motif) {
        if (panel.state !is Panel.State.Connected) return toast(R.string.connect_first)
        stopLive()
        if (motif.frames.size == 1) panel.show(motif.frames[0], live = false) else panel.play(motif.frames, motif.frameMs)
    }

    /** Strokes would bring the panel back to the drawing. */
    private fun stopLive() {
        live = false
        findViewById<View>(R.id.live).isSelected = false
    }

    private fun askStore(designs: List<Motif>, seconds: Int) {
        if (panel.state !is Panel.State.Connected) return toast(R.string.storage_connect_first)
        AlertDialog.Builder(this)
            .setTitle(R.string.storage_question_title)
            .setMessage(resources.getQuantityString(R.plurals.storage_question, designs.size, designs.size))
            .setPositiveButton(R.string.save) { _, _ ->
                // the connection may have ended while the question was open
                if (panel.state !is Panel.State.Connected) return@setPositiveButton toast(R.string.storage_connect_first)
                stopLive()
                val dialog = showStoring(R.string.storage_preparing)
                panel.store(designs, seconds) { dialog.setMessage(getString(R.string.storage_progress, it, designs.size)) }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun askClear() {
        if (panel.state !is Panel.State.Connected) return toast(R.string.connect_first)
        AlertDialog.Builder(this)
            .setTitle(R.string.storage_clear)
            .setMessage(R.string.storage_clear_question)
            .setPositiveButton(R.string.delete) { _, _ ->
                if (panel.state !is Panel.State.Connected) return@setPositiveButton toast(R.string.connect_first)
                stopLive()
                showStoring(R.string.storage_clearing)
                panel.clearStored()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Stays until the panel reports the end, see [showEvent]. */
    private fun showStoring(message: Int): AlertDialog =
        AlertDialog.Builder(this).setMessage(message).setCancelable(false).show().also { storing = it }

    private fun setScreen(on: Boolean) {
        screenOn = on
        showScreen()
        panel.setScreen(on)
    }

    private fun showScreen() =
        findViewById<Button>(R.id.screen).setText(if (screenOn) R.string.screen_off else R.string.screen_on)

    private fun showState(state: Panel.State) {
        val connected = state is Panel.State.Connected
        findViewById<TextView>(R.id.status).text = when (state) {
            Panel.State.Disconnected -> getString(R.string.state_disconnected)
            Panel.State.Connecting -> getString(R.string.state_connecting)
            is Panel.State.Connected -> when {
                state.info?.locked == true -> getString(R.string.state_password)
                state.info?.is16x16 == false -> getString(R.string.state_wrong_size)
                else -> getString(R.string.state_connected, state.name)
            }
        }
        val button = findViewById<Button>(R.id.connect)
        button.setText(when (state) {
            Panel.State.Disconnected -> R.string.connect
            Panel.State.Connecting -> R.string.cancel
            is Panel.State.Connected -> R.string.disconnect
        })
        button.isSelected = state == Panel.State.Disconnected
        findViewById<View>(R.id.send).isSelected = connected
        listOf(R.id.send, R.id.live, R.id.screen, R.id.brightness).forEach { findViewById<View>(it).isEnabled = connected }
        if (!connected) {
            stopLive()
            screenOn = true
            showScreen()
        }
    }

    private fun showEvent(event: Panel.Event) {
        storing?.dismiss()
        storing = null
        toast(messageOf(event))
    }

    private fun messageOf(event: Panel.Event) = when (event) {
        Panel.Event.SENT -> R.string.sent
        Panel.Event.SENT_PIXELS -> R.string.sent_pixels
        Panel.Event.CONNECT_FAILED -> R.string.connect_failed
        Panel.Event.LOST -> R.string.connection_lost
        Panel.Event.SEND_FAILED -> R.string.send_failed
        Panel.Event.STORED -> R.string.storage_done
        Panel.Event.STORED_UNCLEARED -> R.string.storage_done_uncleared
        Panel.Event.CLEARED -> R.string.storage_cleared
    }

    @SuppressLint("MissingPermission") // checked first
    private fun startScan() {
        if (PERMISSIONS.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) {
            return requestPermissions(PERMISSIONS, REQUEST_PERMISSION)
        }
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter ?: return toast(R.string.no_bluetooth)
        if (!adapter.isEnabled) {
            return startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQUEST_BLUETOOTH)
        }
        if (Build.VERSION.SDK_INT <= 30 && !getSystemService(LocationManager::class.java).isLocationEnabled) {
            return askForSettings(R.string.location_off, Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        }
        scanner = Scanner(this, adapter, settings.getString("panel", null), panel::log) { device, name ->
            settings.edit().putString("panel", device.address).apply()
            panel.connect(device, name)
        }.also { it.show() }
    }

    override fun onRequestPermissionsResult(request: Int, permissions: Array<String>, results: IntArray) {
        if (request != REQUEST_PERMISSION || results.isEmpty()) return
        if (results.all { it == PackageManager.PERMISSION_GRANTED }) startScan() else askForSettings(
            R.string.permission_needed,
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        if (result != RESULT_OK) return
        when (request) {
            REQUEST_BLUETOOTH -> startScan()
            REQUEST_IMAGE -> data?.data?.let(::loadImage)
            REQUEST_TEXTURES -> {
                val several = data?.clipData?.let { clip -> List(clip.itemCount) { clip.getItemAt(it).uri } }
                val uris = several ?: listOfNotNull(data?.data)
                if (uris.isNotEmpty()) readTextures(uris)
            }
        }
    }

    private fun askForSettings(message: Int, intent: Intent) {
        AlertDialog.Builder(this)
            .setMessage(message)
            .setPositiveButton(R.string.settings) { _, _ -> startActivity(intent) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showLog() {
        val text = panel.logText()
        AlertDialog.Builder(this)
            .setTitle(R.string.log)
            .setMessage(text.ifEmpty { getString(R.string.log_empty) })
            .setPositiveButton(R.string.log_share) { _, _ ->
                val header = "Pixelboard ${packageManager.getPackageInfo(packageName, 0).versionName}, " +
                    "Android ${Build.VERSION.RELEASE}, ${Build.MODEL}\n"
                val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, header + text)
                startActivity(Intent.createChooser(share, getString(R.string.log)))
            }
            .setNeutralButton(R.string.key_button) { _, _ -> updates.changeKey() }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    // Helpers

    private fun click(id: Int, action: () -> Unit) = findViewById<View>(id).setOnClickListener { action() }
    private fun toast(text: Int) =
        Toast.makeText(this, text, if (getString(text).length > 40) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun SeekBar.onChange(action: (Int) -> Unit) = listen({ action(it) }, {})
    private fun SeekBar.onRelease(action: (Int) -> Unit) = listen({}, { action(it) })
    private fun SeekBar.listen(change: (Int) -> Unit, release: (Int) -> Unit) =
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) = change(progress)
            override fun onStartTrackingTouch(bar: SeekBar) {}
            override fun onStopTrackingTouch(bar: SeekBar) = release(bar.progress)
        })

    private companion object {
        const val REQUEST_PERMISSION = 1
        const val REQUEST_BLUETOOTH = 2
        const val REQUEST_IMAGE = 3
        const val REQUEST_TEXTURES = 4
        const val OPAQUE = 0xFF000000.toInt()

        val PERMISSIONS = if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

        val PALETTE = listOf(
            0xFF0000, 0xFF6A00, 0xFFD000, 0x7CFF00, 0x00C832, 0x00E5C8, 0x00A2FF, 0x0032FF,
            0x7A00FF, 0xFF00D4, 0xFF7AA8, 0x8A4B1F, 0xFFD9B0, 0xFFFFFF, 0x808080,
        )
    }
}
