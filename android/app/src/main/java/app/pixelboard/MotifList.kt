package app.pixelboard

import android.content.SharedPreferences

/** Ids of motifs in the order in which they were added, saved under [key]. */
class MotifList(private val settings: SharedPreferences, private val key: String) {
    fun all(): List<String> = settings.getString(key, null).orEmpty().split(',').filter { it.isNotEmpty() }

    operator fun contains(id: String) = id in all()

    fun toggle(id: String) = save(if (id in this) all() - id else all() + id)

    fun remove(id: String) = save(all() - id)

    fun save(ids: List<String>) = settings.edit().putString(key, ids.joinToString(",")).apply()

    companion object {
        const val FAVORITES = "favorites"
        const val STORAGE = "storage"
    }
}
