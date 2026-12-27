package app.pixelboard

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import java.io.IOException

/** Offers a new version and hands it to the installer of Android, which asks once more before it replaces the app. */
class UpdatePrompt(private val activity: Activity, private val updater: Updater, private val log: (String) -> Unit) {
    private var dialog: AlertDialog? = null
    @Volatile private var stopped = false
    private val store = KeyStore(activity)
    private val keys = KeyPrompt(activity, updater, store, log) {
        Toast.makeText(activity, R.string.key_saved, Toast.LENGTH_SHORT).show()
        check()
    }

    /** Whether the user is still entering a key, perhaps in the browser right now. */
    val asksForKey get() = keys.isOpen

    fun check() = background {
        val installed = activity.packageManager.getPackageInfo(activity.packageName, 0).versionName.orEmpty()
        updater.key = store.key
        try {
            val release = updater.find(installed)
            val expires = updater.expires
            if (release != null) {
                log("Version ${release.version} gefunden, installiert ist $installed")
                onScreen { offer(release) }
            } else if (expires != null && KeyPrompt.endsSoon(expires)) {
                askForKey(activity.getString(R.string.key_ends, KeyPrompt.date(expires)))
            }
        } catch (e: Updater.NoAccess) {
            log("Suche nach Updates: ${e.message}")
            askForKey(KeyPrompt.title(activity, e.refusal))
        } catch (e: IOException) { // no connection is common and no reason to bother anyone
            log("Suche nach Updates: $e")
        }
    }

    fun changeKey() = keys.show(activity.getString(R.string.key_button))

    private fun askForKey(title: String) {
        if (store.mayAsk()) onScreen { if (!keys.isOpen) keys.show(title) }
    }

    fun dismiss() {
        stopped = true
        keys.dismiss()
        dialog?.dismiss()
    }

    private fun offer(release: Updater.Release) {
        dialog = AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.update_title, release.version))
            .setMessage(release.notes.ifEmpty { null })
            .setPositiveButton(R.string.update_now) { _, _ -> download(release) }
            .setNegativeButton(R.string.update_later, null)
            .show()
    }

    private fun download(release: Updater.Release) {
        stopped = false
        val progress = AlertDialog.Builder(activity)
            .setMessage(activity.getString(R.string.update_progress, 0))
            .setNegativeButton(R.string.cancel) { _, _ -> stopped = true }
            .setCancelable(false)
            .show()
        dialog = progress
        background {
            var shown = 0
            try {
                val complete = updater.download(release, UpdateProvider.file(activity)) { percent ->
                    if (percent != shown) onScreen { progress.setMessage(activity.getString(R.string.update_progress, percent)) }
                    shown = percent
                    !stopped
                }
                if (complete) onScreen {
                    progress.dismiss()
                    if (!stopped) install()
                }
            } catch (e: IOException) {
                log("Update nicht geladen: $e")
                onScreen {
                    progress.dismiss()
                    if (!stopped) failed(release)
                }
            }
        }
    }

    private fun failed(release: Updater.Release) {
        dialog = AlertDialog.Builder(activity)
            .setMessage(R.string.update_failed)
            .setPositiveButton(R.string.update_retry) { _, _ -> download(release) }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun install() {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(UpdateProvider.uri(activity), UpdateProvider.TYPE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            activity.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            log("Kein Installationsprogramm: $e")
        }
    }

    private fun background(work: () -> Unit) = Thread(work).start()

    private fun onScreen(action: () -> Unit) = activity.runOnUiThread { if (!activity.isDestroyed) action() }
}
