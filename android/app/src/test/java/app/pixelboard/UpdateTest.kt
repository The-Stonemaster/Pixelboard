package app.pixelboard

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Looper
import android.widget.EditText
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter.from
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.security.MessageDigest
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/** Used by Robolectric instead of [PixelboardApp], so that tests never ask GitHub. */
class TestPixelboardApp : PixelboardApp() {
    override var updater: Updater = object : Updater() {
        override fun find(installed: String): Release? = null
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de-w360dp-h780dp-xhdpi")
class UpdateTest {
    private val apk = ByteArray(200_000) { (it * 31).toByte() }
    private val sum = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val base = "http://127.0.0.1:${server.localPort}"
    private val answers = ConcurrentHashMap<String, Pair<String, ByteArray>>()
    private var installer: Intent? = null
    private val good = "github_pat_" + "a".repeat(82)
    private val old = "github_pat_" + "b".repeat(82)
    private val other = "github_pat_" + "c".repeat(82)
    private val leaked = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var closed = false
    @Volatile private var expires = "2099-01-31 12:00:00 UTC"

    /** Just enough of a web server, the one of Java is not visible to Android code. */
    @Before fun start() {
        thread {
            while (true) {
                val socket = try { server.accept() } catch (e: SocketException) { break }
                socket.use {
                    val lines = it.getInputStream().bufferedReader()
                    val path = lines.readLine().split(' ')[1]
                    val sent = generateSequence { lines.readLine() }.takeWhile(String::isNotEmpty)
                        .firstOrNull { line -> line.startsWith("Authorization: Bearer ") }?.substringAfterLast(' ')
                    if (path == "/storage" && sent != null) leaked += sent
                    var (head, body) = answers[path] ?: ("404 Not Found" to ByteArray(0))
                    if (sent == good) head += "\r\nGitHub-Authentication-Token-Expiration: $expires"
                    val refusal = when { // like GitHub
                        path == "/storage" -> null
                        sent == old -> "401 Unauthorized"
                        closed && sent != good -> "404 Not Found"
                        else -> null
                    }
                    if (refusal != null) { head = refusal; body = ByteArray(0) }
                    try {
                        it.getOutputStream().run {
                            write("HTTP/1.1 $head\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            write(body)
                        }
                    } catch (e: SocketException) {
                        // the app stopped a download
                    }
                }
            }
        }
    }

    @After fun stop() = server.close()

    private fun serve(path: String, data: ByteArray) {
        answers[path] = "200 OK" to data
    }

    private fun serveRelease(tag: String = "v9.10", digest: String = sum) {
        // the fields of GitHub that matter, between some that do not
        serve("/latest", """{"id":1,"tag_name":"$tag","name":"x","body":"- Neu\r\n- Schneller","assets":[
            {"name":"Pixelboard.exe","size":5,"browser_download_url":"$base/exe","digest":null},
            {"name":"Pixelboard.apk","url":"$base/api","size":${apk.size},"browser_download_url":"$base/apk","digest":"sha256:$digest"}]}""".toByteArray())
        // GitHub answers downloads with a redirect
        answers["/apk"] = "302 Found\r\nLocation: $base/storage" to ByteArray(0)
        answers["/api"] = answers["/apk"]!!
        serve("/storage", apk)
    }

    private fun until(condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!condition()) {
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("nothing happened", System.currentTimeMillis() < end)
            Thread.sleep(5)
        }
    }

    @Test fun versionsAreComparedAsNumbers() {
        for ((new, old) in listOf("0.10" to "0.9", "1.0" to "0.99", "0.7.1" to "0.7", "2" to "1.9")) {
            assertTrue(Updater.isNewer(new, old))
            assertFalse(Updater.isNewer(old, new))
        }
        assertFalse(Updater.isNewer("0.7.0", "0.7"))
        assertFalse(Updater.isNewer("beta", "0.7"))
        assertFalse(Updater.isNewer("", "0.7"))
    }

    @Test fun findsOnlyNewReleasesWithAFile() {
        assertThrows(IOException::class.java) { Updater("$base/latest").find("0.7") } // no release yet
        serveRelease()
        val release = Updater("$base/latest").find("0.7")!!
        assertEquals("9.10", release.version)
        assertEquals("- Neu\n- Schneller", release.notes)
        assertNull(Updater("$base/latest").find("9.10"))
        assertNull(Updater.parse("""{"tag_name":"v9","body":null,"assets":[]}"""))
        serve("/broken", "<html>".toByteArray())
        assertThrows(IOException::class.java) { Updater("$base/broken").find("0.7") }
    }

    @Test fun incompleteOrChangedDownloadsAreRefused() {
        serveRelease()
        val target = File.createTempFile("update", ".apk")
        val good = Updater("$base/latest").find("0.7")!!
        val updater = Updater()
        assertTrue(updater.download(good, target) { true })
        assertArrayEquals(apk, target.readBytes())
        assertFalse(updater.download(good, target) { it < 50 })
        val longer = Updater.Release("9", "", good.url, good.size + 1, null)
        assertThrows(IOException::class.java) { updater.download(longer, target) { true } }
        val other = Updater.Release("9", "", good.url, good.size, "00")
        assertThrows(IOException::class.java) { updater.download(other, target) { true } }
    }

    private fun refusal(key: String): Updater.Refusal =
        assertThrows(Updater.NoAccess::class.java) { Updater("$base/latest").also { it.key = key }.find("0.7") }.refusal

    @Test fun privateReleasesNeedAKey() {
        serveRelease()
        closed = true
        assertEquals(Updater.Refusal.NO_KEY, refusal(""))
        assertEquals(Updater.Refusal.NO_KEY, refusal("x\r\nX: y"))
        assertEquals(Updater.Refusal.UNKNOWN_KEY, refusal(old))
        assertEquals(Updater.Refusal.WRONG_REPOSITORY, refusal(other))
        val updater = Updater("$base/latest").also { it.key = good }
        val release = updater.find("0.7")!!
        assertEquals("$base/api", release.url)
        assertEquals(LocalDate.of(2099, 1, 31), updater.expires)
        val target = File.createTempFile("update", ".apk")
        assertTrue(updater.download(release, target) { true })
        assertArrayEquals(apk, target.readBytes())
        assertTrue("the key reached the storage", leaked.isEmpty())
    }

    @Test fun outdatedKeyDoesNoHarmWhilePublic() {
        serveRelease()
        val updater = Updater("$base/latest").also { it.key = old }
        assertEquals("$base/apk", updater.find("0.7")!!.url)
        assertNull(updater.expires)
    }

    private val latest get() = ShadowAlertDialog.getLatestAlertDialog()
    private fun status() = latest.findViewById<TextView>(R.id.key_status).text.toString()

    @Test fun copiedKeyIsTestedAndSaved() {
        serveRelease()
        closed = true
        val activity = startWithUpdate()
        until { latest != null }
        assertEquals("Updates brauchen einen Schlüssel", shadowOf(latest).title)
        latest.getButton(AlertDialog.BUTTON_NEUTRAL).performClick()
        assertEquals(KeyPrompt.CREATE, shadowOf(activity).nextStartedActivity.dataString)
        val field = latest.findViewById<EditText>(R.id.key)
        field.setText(other)
        latest.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        until { status() == activity.getString(R.string.key_repository) }
        assertEquals("", KeyStore(activity).key)
        activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", good))
        // back from the browser
        ReflectionHelpers.callInstanceMethod<Unit>(field.viewTreeObserver, "dispatchOnWindowFocusChange", from(Boolean::class.java, true))
        assertEquals(good, field.text.toString())
        latest.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        until { shadowOf(latest).title == "Version 9.10 ist da" }
        assertEquals(good, KeyStore(activity).key)
        assertFalse((activity.application as PixelboardApp).panel.logText().contains(good))
    }

    @Test fun remindsBeforeTheKeyEndsButNotEveryDay() {
        serveRelease(tag = "v0.1")
        closed = true
        expires = "${LocalDate.now().plusDays(5)} 12:00:00 UTC"
        KeyStore(RuntimeEnvironment.getApplication()).key = good
        startWithUpdate()
        until { latest != null }
        assertEquals("Der Update-Schlüssel läuft am ${KeyPrompt.date(LocalDate.now().plusDays(5))} ab", shadowOf(latest).title)
        latest.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        until { !latest.isShowing }
        val store = KeyStore(RuntimeEnvironment.getApplication())
        assertFalse(store.mayAsk())
        assertTrue(store.mayAsk(LocalDate.now().plusDays(7)))
    }

    private fun startWithUpdate(): MainActivity {
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        (controller.get().application as TestPixelboardApp).updater = Updater("$base/latest")
        return controller.setup().get()
    }

    @Test fun offersDownloadsAndInstalls() {
        serveRelease()
        val activity = startWithUpdate()
        until { ShadowAlertDialog.getLatestAlertDialog() != null }
        val offer = ShadowAlertDialog.getLatestAlertDialog()
        assertEquals("Version 9.10 ist da", shadowOf(offer).title)
        assertEquals("- Neu\n- Schneller", shadowOf(offer).message)
        offer.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        until { shadowOf(activity).nextStartedActivity.also { installer = it } != null }
        val intent = installer!!
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertFalse(ShadowAlertDialog.getLatestAlertDialog().isShowing)
        assertArrayEquals(apk, activity.contentResolver.openInputStream(intent.data!!)!!.use { it.readBytes() })
        assertThrows(FileNotFoundException::class.java) { activity.contentResolver.openFileDescriptor(intent.data!!, "w") }
    }

    @Test fun failedDownloadCanBeRepeated() {
        serveRelease(digest = "00")
        val activity = startWithUpdate()
        until { ShadowAlertDialog.getLatestAlertDialog() != null }
        ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        val message = activity.getString(R.string.update_failed)
        until { shadowOf(ShadowAlertDialog.getLatestAlertDialog()).message == message }
        assertNull(shadowOf(activity).nextStartedActivity)
        assertTrue((activity.application as PixelboardApp).panel.logText().contains("beschädigt"))
    }
}
