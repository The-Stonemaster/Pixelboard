package app.pixelboard

import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * Looks for new versions among the releases on GitHub and downloads them. Blocks, call it in the background.
 * While the repository is private, GitHub answers only with a [key] that may read it.
 */
open class Updater(private val address: String = LATEST) {
    enum class Refusal { NO_KEY, UNKNOWN_KEY, WRONG_REPOSITORY }

    /** GitHub does not show the releases to this app. */
    class NoAccess(val refusal: Refusal) : IOException("kein Zugriff auf die Releases ($refusal)")

    /** Empty without a key. */
    @Volatile var key = ""

    /** Last day of the key that the last search used, null if it worked without one. */
    @Volatile var expires: LocalDate? = null
        private set
    @Volatile private var used = ""

    class Release(val version: String, val notes: String, val url: String, val size: Long, val sha256: String?)

    /** The latest release if it is newer than [installed] and has a file for Android. */
    open fun find(installed: String): Release? {
        val text = latest()
        return try {
            parse(text, used.isNotEmpty())?.takeIf { isNewer(it.version, installed) }
        } catch (e: JSONException) {
            throw IOException("Antwort nicht lesbar: ${e.message}")
        }
    }

    /** Asks GitHub whether [candidate] opens the releases. Returns its last day, if GitHub names one. */
    open fun test(candidate: String): LocalDate? {
        if (!KEY.matches(candidate)) throw NoAccess(Refusal.UNKNOWN_KEY)
        return open(address, candidate, JSON) { expiry(it) }
    }

    /** An outdated key does no harm while the repository is public, so the search goes on without it. */
    private fun latest(): String {
        expires = null
        used = ""
        var refused: NoAccess? = null
        if (KEY.matches(key)) try {
            return open(address, key, JSON) {
                expires = expiry(it)
                it.inputStream.bufferedReader().readText()
            }.also { used = key }
        } catch (e: NoAccess) {
            refused = e
        }
        try {
            return open(address, "", JSON) { it.inputStream.bufferedReader().readText() }
        } catch (e: NoAccess) {
            throw refused ?: e
        }
    }

    /** [progress] gets percent and returns false to stop. Returns whether the file is complete. */
    open fun download(release: Release, target: File, progress: (Int) -> Boolean): Boolean {
        val hash = MessageDigest.getInstance("SHA-256")
        var done = 0L
        val stopped = open(release.url, used, "application/octet-stream") { connection ->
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

    /** Follows redirects itself, because [key] must not reach the server that stores the files. */
    private fun <T> open(url: String, key: String, accept: String, read: (HttpURLConnection) -> T): T {
        var target = URL(url)
        var secret = key
        repeat(5) {
            val connection = target.openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 10_000
                connection.readTimeout = 20_000
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("Accept", accept)
                if (secret.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer $secret")
                val code = connection.responseCode
                when {
                    code == 200 -> return read(connection)
                    code in 301..303 || code == 307 || code == 308 -> {
                        val next = URL(target, connection.getHeaderField("Location") ?: throw IOException("Antwort $code ohne Ziel"))
                        if (target.protocol == "https" && next.protocol != "https") throw IOException("Unsichere Weiterleitung")
                        target = next
                        secret = ""
                    }
                    code == 403 && connection.getHeaderField("X-RateLimit-Remaining") == "0" ->
                        throw IOException("Zu viele Anfragen an GitHub")
                    code == 401 -> throw NoAccess(Refusal.UNKNOWN_KEY)
                    code == 403 || code == 404 -> throw NoAccess(if (key.isEmpty()) Refusal.NO_KEY else Refusal.WRONG_REPOSITORY)
                    else -> throw IOException("Antwort $code")
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("Zu viele Weiterleitungen")
    }

    companion object {
        const val LATEST = "https://api.github.com/repos/The-Stonemaster/Pixelboard/releases/latest"
        private const val FILE = "Pixelboard.apk"
        private const val JSON = "application/vnd.github+json"
        private val KEY = Regex("[A-Za-z0-9_]{20,255}")

        /** For example "2027-12-27 02:39:00 UTC". */
        private fun expiry(connection: HttpURLConnection): LocalDate? = try {
            connection.getHeaderField("GitHub-Authentication-Token-Expiration")?.let { LocalDate.parse(it.take(10)) }
        } catch (e: DateTimeParseException) {
            null
        }

        /** Files of a [private] repository are only at the address of the API. */
        fun parse(json: String, private: Boolean = false): Release? {
            val release = JSONObject(json)
            val assets = release.getJSONArray("assets")
            val file = (0 until assets.length()).map(assets::getJSONObject).find { it.getString("name") == FILE } ?: return null
            return Release(
                release.getString("tag_name").removePrefix("v"),
                release.optString("body").replace("\r", "").trim(),
                file.getString(if (private) "url" else "browser_download_url"),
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
