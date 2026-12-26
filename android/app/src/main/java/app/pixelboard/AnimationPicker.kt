package app.pixelboard

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences
import android.view.View
import android.widget.TextView

/** Dialog to show motifs on the panel. It stays open, so that one can try several. */
class AnimationPicker(
    activity: Activity,
    settings: SharedPreferences,
    store: TextureStore,
    private val onImport: () -> Unit,
    private val onPicked: (Motif) -> Unit,
) : MotifBrowser(activity, settings, store, R.layout.animations, R.layout.animation, "category", 0.55) {
    fun createView(): View {
        view.findViewById<View>(R.id.import_textures).setOnClickListener { onImport() }
        setUp()
        return view
    }

    fun show() {
        AlertDialog.Builder(activity)
            .setTitle(R.string.animations)
            .setView(createView())
            .setNegativeButton(R.string.close, null)
            .show()
    }

    /** Shows the category of the imported textures, after an import. */
    fun showTextures() = select(MINECRAFT)

    override fun firstCategory() = if (favorites.all().isEmpty()) Animation.Group.entries.first().name else FAVORITES

    override fun emptyHint() = if (category == MINECRAFT) R.string.no_textures else R.string.no_favorites

    override fun showItems() {
        super.showItems()
        view.findViewById<View>(R.id.import_textures).visibility = if (category == MINECRAFT) View.VISIBLE else View.GONE
    }

    override fun bind(tile: View, motif: Motif) {
        tile.findViewById<TextView>(R.id.title).text = motif.title
        tile.findViewById<PixelGridView>(R.id.preview).play(motif.frames, motif.frameMs)
        tile.setOnClickListener { onPicked(motif) }
        val star: TextView = tile.findViewById(R.id.star)
        showStar(star, motif)
        // a tile stays in the favorites until the list opens again, so a slip is easy to undo
        star.setOnClickListener {
            favorites.toggle(motif.id)
            showStar(star, motif)
        }
        val delete: View = tile.findViewById(R.id.delete)
        delete.visibility = if (category == MINECRAFT) View.VISIBLE else View.GONE
        delete.setOnClickListener { askDelete(motif) }
    }

    private fun askDelete(motif: Motif) {
        AlertDialog.Builder(activity)
            .setMessage(activity.getString(R.string.delete_question, motif.title))
            .setPositiveButton(R.string.delete) { _, _ ->
                store.delete(motif.id)
                favorites.remove(motif.id)
                showItems()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showStar(star: TextView, motif: Motif) {
        val on = motif.id in favorites
        star.setText(if (on) R.string.star_on else R.string.star_off)
        star.setTextColor(activity.getColor(if (on) R.color.accent else R.color.text_dim))
        star.contentDescription = activity.getString(if (on) R.string.favorite_remove else R.string.favorite_add)
    }
}
