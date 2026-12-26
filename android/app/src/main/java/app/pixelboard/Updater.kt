package app.pixelboard

import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Looks for new versions among the releases on GitHub and downloads them. Blocks, call it in the background. */
open class Updater(private val address: String = LATEST) {
    class Release(val version: String, val notes: String, val url: String, val size: Long, val sha256: String?)

    /** The latest release if it is newer than [installed] and has a file for Android. */
    open fun find(installed: String): Release? {
        val text = open(address) { it.inputStream.bufferedReader().readText() }
        return try {
            parse(text)?.takeIf { isNewer(it.version, installed) }
        } catch (e: JSONException) {
            throw IOException("Antwort nicht lesbar: ${e.message}")
        }
    }

    /** [progress] gets percent and returns false to stop. Returns whether the file is complete. */
    open fun download(release: Release, target: File, progress: (Int) -> Boolean): Boolean {
        val hash = MessageDigest.getInstance("SHA-256")
        var done = 0L
        val stopped = open(release.url) { connection ->
            target.outputStream().use { out ->
                connection.inputStream.use { input ->
                    val buffer = ByteArray(32 * 1024)
                    while (progress((done * 100 / release.size.coerceAtLeast(1)).toInt().coerceAtMost(100))) {
                        val count = input.read(buffer)
                        if (count < 0) return@open false
                        out.write(buffer, 0, count)
                        hash.update(buffer, 0, count)
                        done += count
                    }
                    true
                }
            }
        }
        if (stopped) return false
        if (done != release.size) throw IOException("Download unvollständig: $done von ${release.size} Bytes")
        val sum = hash.digest().joinToString("") { "%02x".format(it) }
        if (release.sha256 != null && release.sha256 != sum) throw IOException("Download beschädigt")
        return true
    }

    private fun <T> open(url: String, read: (HttpURLConnection) -> T): T {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 20_000
            if (connection.responseCode != 200) throw IOException("Antwort ${connection.responseCode}")
            return read(connection)
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        const val LATEST = "https://api.github.com/repos/The-Stonemaster/Pixelboard/releases/latest"
        private const val FILE = "Pixelboard.apk"

        fun parse(json: String): Release? {
            val release = JSONObject(json)
            val assets = release.getJSONArray("assets")
            val file = (0 until assets.length()).map(assets::getJSONObject).find { it.getString("name") == FILE } ?: return null
            return Release(
                release.getString("tag_name").removePrefix("v"),
                release.optString("body").replace("\r", "").trim(),
                file.getString("browser_download_url"),
                file.getLong("size"),
                file.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"),
            )
        }

        fun isNewer(version: String, than: String): Boolean {
            val new = numbers(version) ?: return false
            val old = numbers(than) ?: return false
            for (i in 0 until maxOf(new.size, old.size)) {
                val difference = new.getOrElse(i) { 0 } - old.getOrElse(i) { 0 }
                if (difference != 0) return difference > 0
            }
            return false
        }

        private fun numbers(version: String): List<Int>? =
            version.split('.').map { it.toIntOrNull() ?: return null }
    }
}
