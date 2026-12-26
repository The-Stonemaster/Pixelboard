package app.pixelboard

import android.app.Activity
import android.content.SharedPreferences
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.GridView
import android.widget.TextView

/** Moving previews by category, the common part of the dialogs that let the user choose motifs. */
abstract class MotifBrowser(
    protected val activity: Activity,
    protected val settings: SharedPreferences,
    protected val store: TextureStore,
    layout: Int,
    tileLayout: Int,
    /** Where the settings keep the category that was open last. */
    private val categoryKey: String,
    /** Part of the screen that the tiles get. */
    private val gridHeight: Double,
) {
    protected val favorites = MotifList(settings, MotifList.FAVORITES)
    protected val view: View = activity.layoutInflater.inflate(layout, null)
    protected var category = FAVORITES
        private set

    private val builtIn = Animation.entries.groupBy({ it.group.name }, { it.toMotif(activity.resources) })
    private val categories: ViewGroup = view.findViewById(R.id.categories)
    private val grid: GridView = view.findViewById(R.id.animations)
    private val hint: TextView = view.findViewById(R.id.hint)
    private val buttons = LinkedHashMap<String, Button>()
    private val adapter = MotifAdapter<Motif>({ activity.layoutInflater.inflate(tileLayout, it, false) }, ::bind)

    protected abstract fun bind(tile: View, motif: Motif)

    /** Text for a category without motifs. */
    protected abstract fun emptyHint(): Int

    /** The category to start with if none was open before. */
    protected abstract fun firstCategory(): String

    protected fun setUp() {
        // the same height for every category, a dialog that jumps is hard to use
        grid.layoutParams.height = (activity.resources.displayMetrics.heightPixels * gridHeight).toInt()
        grid.adapter = adapter
        addCategory(FAVORITES, R.string.favorites)
        Animation.Group.entries.forEach { addCategory(it.name, it.title) }
        addCategory(MINECRAFT, R.string.group_minecraft)
        select(settings.getString(categoryKey, null)?.takeIf { it in buttons } ?: firstCategory())
    }

    protected fun addCategory(key: String, title: Int) {
        val button = activity.layoutInflater.inflate(R.layout.category, categories, false) as Button
        button.setText(title)
        button.setOnClickListener { select(key) }
        button.tag = title
        buttons[key] = button
        categories.addView(button)
    }

    protected fun select(key: String) {
        category = key
        settings.edit().putString(categoryKey, key).apply()
        buttons.forEach { (other, button) -> button.isSelected = other == key }
        // the chosen category may be outside of the visible part of the row
        buttons.getValue(key).let { it.post { it.requestRectangleOnScreen(Rect(0, 0, it.width, it.height)) } }
        showItems()
        grid.setSelection(0)
    }

    protected open fun showItems() {
        adapter.items = itemsOf(category)
        hint.visibility = if (adapter.items.isEmpty()) View.VISIBLE else View.GONE
        hint.setText(emptyHint())
    }

    protected open fun itemsOf(category: String): List<Motif> = when (category) {
        FAVORITES -> find(favorites.all())
        MINECRAFT -> store.all()
        else -> builtIn.getValue(category)
    }

    /** The motifs with these [ids]. Textures that were deleted in the meantime are left out. */
    protected open fun find(ids: List<String>): List<Motif> =
        (builtIn.values.flatten() + store.all()).associateBy { it.id }.let { ids.mapNotNull(it::get) }

    protected companion object {
        const val FAVORITES = "FAVORITES"
        const val MINECRAFT = "MINECRAFT"
    }
}
