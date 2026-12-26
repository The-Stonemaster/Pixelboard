package app.pixelboard

import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter

/** Tiles for a grid. [bind] fills a tile, which may have shown another item before. */
class MotifAdapter<T>(private val create: (ViewGroup) -> View, private val bind: (View, T) -> Unit) : BaseAdapter() {
    var items: List<T> = emptyList()
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    override fun getCount() = items.size
    override fun getItem(position: Int) = items[position]
    override fun getItemId(position: Int) = position.toLong()
    override fun getView(position: Int, old: View?, parent: ViewGroup) =
        (old ?: create(parent)).also { bind(it, items[position]) }
}
