package app.pixelboard

import android.app.Activity
import android.app.AlertDialog
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.GridView
import android.widget.TextView

/** Dialog to choose which textures of a game file or resource pack to import. */
class TexturePicker(
    private val activity: Activity,
    private val textures: List<Texture>,
    private val onImport: (List<Texture>) -> Unit,
) {
    val chosen = textures.filter(TextureReader::isKnown).toMutableSet()
    private var dialog: AlertDialog? = null

    private val adapter = MotifAdapter<Texture>(
        create = { activity.layoutInflater.inflate(R.layout.texture, it, false) },
        bind = { tile, texture ->
            tile.findViewById<PixelGridView>(R.id.preview).play(texture.frames, texture.frameMs)
            tile.findViewById<TextView>(R.id.title).text = texture.title
            tile.isActivated = texture in chosen // the grid itself uses isSelected
            tile.setOnClickListener {
                if (!chosen.remove(texture)) chosen.add(texture)
                tile.isActivated = texture in chosen
                showCount()
            }
        },
    )

    fun createView(): View {
        val view = activity.layoutInflater.inflate(R.layout.textures, null)
        val grid: GridView = view.findViewById(R.id.textures)
        grid.layoutParams.height = activity.resources.displayMetrics.heightPixels / 2
        grid.adapter = adapter
        adapter.items = textures
        view.findViewById<EditText>(R.id.search).addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(text: Editable) {
                adapter.items = textures.filter { it.title.contains(text.trim(), ignoreCase = true) }
            }
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {}
        })
        view.findViewById<View>(R.id.choose_none).setOnClickListener {
            chosen.clear()
            adapter.notifyDataSetChanged()
            showCount()
        }
        return view
    }

    fun show() {
        dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.textures_choose)
            .setView(createView())
            .setPositiveButton(R.string.import_none) { _, _ -> onImport(textures.filter { it in chosen }) }
            .setNegativeButton(R.string.cancel, null)
            .show()
        showCount()
    }

    private fun showCount() {
        val button = dialog?.getButton(AlertDialog.BUTTON_POSITIVE) ?: return
        button.text = activity.getString(R.string.import_count, chosen.size)
        button.isEnabled = chosen.isNotEmpty()
    }
}
