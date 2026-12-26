package app.pixelboard

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.Toast

/**
 * Dialog to choose the designs that the panel keeps and shows without the app, in the order of the taps.
 * The panel cannot tell what it holds, so the app remembers the choice itself.
 */
class StoragePicker(
    activity: Activity,
    settings: SharedPreferences,
    store: TextureStore,
    private val drawing: IntArray,
    private val onStore: (designs: List<Motif>, seconds: Int) -> Unit,
    private val onClear: () -> Unit,
) : MotifBrowser(activity, settings, store, R.layout.storage, R.layout.texture, "storageCategory", 0.4) {
    private val chosen = MotifList(settings, MotifList.STORAGE)
    private var dialog: AlertDialog? = null

    val designs get() = find(chosen.all())
    var seconds = settings.getInt(SECONDS, 10)
        private set

    fun createView(): View {
        chosen.save(designs.map { it.id }) // without textures that were deleted in the meantime
        addCategory(CHOSEN, R.string.storage_chosen)
        view.findViewById<View>(R.id.add_drawing).setOnClickListener { addDrawing() }
        val times: ViewGroup = view.findViewById(R.id.times)
        for ((value, title) in TIMES) {
            val button = activity.layoutInflater.inflate(R.layout.category, times, false) as Button
            button.setText(title)
            button.tag = value
            button.setOnClickListener { seconds = value; settings.edit().putInt(SECONDS, value).apply(); showTime(times) }
            times.addView(button)
        }
        showTime(times)
        setUp()
        return view
    }

    fun show() {
        dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.storage)
            .setView(createView())
            .setPositiveButton(R.string.save) { _, _ -> onStore(designs, seconds) }
            .setNeutralButton(R.string.storage_clear_short) { _, _ -> onClear() }
            .setNegativeButton(R.string.close, null)
            .show()
        showCount()
    }

    override fun firstCategory() = CHOSEN

    override fun emptyHint() = when (category) {
        CHOSEN -> R.string.storage_empty
        MINECRAFT -> R.string.storage_no_textures
        else -> R.string.no_favorites
    }

    override fun itemsOf(category: String) = if (category == CHOSEN) designs else super.itemsOf(category)

    override fun find(ids: List<String>): List<Motif> {
        val known = super.find(ids).associateBy { it.id }
        return ids.mapNotNull { known[it] ?: readDrawing(it) }
    }

    override fun showItems() {
        super.showItems()
        view.findViewById<View>(R.id.add_drawing).visibility = if (category == CHOSEN) View.VISIBLE else View.GONE
        showCount()
    }

    override fun bind(tile: View, motif: Motif) {
        val position = chosen.all().indexOf(motif.id)
        tile.isActivated = position >= 0 // the grid itself uses isSelected
        tile.findViewById<TextView>(R.id.title).text =
            if (position < 0) motif.title else activity.getString(R.string.storage_position, position + 1, motif.title)
        tile.findViewById<PixelGridView>(R.id.preview).play(motif.frames, motif.frameMs)
        tile.setOnClickListener { toggle(motif.id) }
    }

    private fun toggle(id: String) {
        if (id !in chosen && chosen.all().size >= Protocol.SLOTS) return toast(R.string.storage_full)
        chosen.toggle(id)
        showItems()
    }

    /** The drawing becomes part of its id, so it stays as it is when the user goes on painting. */
    private fun addDrawing() {
        val id = DRAWING + Drawing().apply { replace(drawing) }.serialize()
        when {
            drawing.all { it == 0 } -> toast(R.string.storage_drawing_empty)
            id in chosen -> toast(R.string.storage_drawing_known)
            else -> toggle(id)
        }
    }

    private fun readDrawing(id: String): Motif? {
        if (!id.startsWith(DRAWING)) return null
        val pixels = Drawing().apply { restore(id.removePrefix(DRAWING)) }.pixels
        return Motif(id, activity.getString(R.string.storage_drawing), 0) { listOf(pixels) }
    }

    private fun showTime(times: ViewGroup) {
        for (i in 0 until times.childCount) times.getChildAt(i).let { it.isSelected = it.tag == seconds }
    }

    private fun showCount() {
        val count = chosen.all().size
        view.findViewById<TextView>(R.id.count).text = activity.getString(R.string.storage_count, count, Protocol.SLOTS)
        dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = count > 0
    }

    private fun toast(text: Int) = Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()

    private companion object {
        const val CHOSEN = "CHOSEN"
        const val SECONDS = "storageSeconds"
        const val DRAWING = "drawing:"
        val TIMES = listOf(
            5 to R.string.time_5, 10 to R.string.time_10, 30 to R.string.time_30, 60 to R.string.time_60, 300 to R.string.time_300,
        )
    }
}
