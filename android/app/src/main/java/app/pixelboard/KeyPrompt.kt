package app.pixelboard

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewTreeObserver
import android.widget.EditText
import android.widget.TextView
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Asks for the key for updates. A key copied on GitHub is already in the field when the user comes back. */
class KeyPrompt(
    private val activity: Activity,
    private val updater: Updater,
    private val store: KeyStore,
    private val log: (String) -> Unit,
    private val onSaved: () -> Unit,
) {
    private var dialog: AlertDialog? = null
    private var offered = ""

    val isOpen get() = dialog?.isShowing == true

    fun dismiss() {
        dialog?.dismiss()
    }

    fun show(title: String) {
        dismiss()
        val view = activity.layoutInflater.inflate(R.layout.key, null)
        val field = view.findViewById<EditText>(R.id.key)
        val status = view.findViewById<TextView>(R.id.key_status)
        val shown = AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(view)
            .setPositiveButton(R.string.key_save, null)
            .setNeutralButton(R.string.key_open, null)
            .setNegativeButton(R.string.update_later) { _, _ -> store.postpone() }
            .setCancelable(false) // a tap beside the dialog must not lose the key
            .create()
        dialog = shown
        shown.show()
        // set here, because buttons from the builder would close the dialog
        shown.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            try {
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(CREATE)))
            } catch (e: ActivityNotFoundException) {
                report(status, activity.getString(R.string.key_no_browser))
            }
        }
        shown.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { save(field.text.toString().trim(), shown, status) }
        val focus = ViewTreeObserver.OnWindowFocusChangeListener { if (it) takeCopied(field, status) }
        view.viewTreeObserver.addOnWindowFocusChangeListener(focus)
    }

    /** Android shows the clipboard only to the window in front, so this waits for the focus. */
    private fun takeCopied(field: EditText, status: TextView) {
        val clip = activity.getSystemService(ClipboardManager::class.java).primaryClip ?: return
        val text = if (clip.itemCount > 0) clip.getItemAt(0).text?.toString()?.trim().orEmpty() else ""
        if (!text.startsWith("github_pat_") || text == offered) return
        offered = text
        field.setText(text)
        report(status, activity.getString(R.string.key_taken))
    }

    private fun save(key: String, shown: AlertDialog, status: TextView) {
        val button = shown.getButton(AlertDialog.BUTTON_POSITIVE)
        button.isEnabled = false
        report(status, activity.getString(R.string.key_testing))
        Thread {
            var saved = false
            val message = try {
                val expires = updater.test(key)
                store.key = key
                updater.key = key
                saved = true
                log("Update-Schlüssel gespeichert, gültig bis ${expires ?: "unbekannt"}")
                ""
            } catch (e: Updater.NoAccess) {
                activity.getString(if (e.refusal == Updater.Refusal.UNKNOWN_KEY) R.string.key_unknown else R.string.key_repository)
            } catch (e: IOException) {
                log("Update-Schlüssel nicht geprüft: $e")
                activity.getString(R.string.key_offline)
            }
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                button.isEnabled = true
                if (saved) {
                    shown.dismiss()
                    onSaved()
                } else {
                    report(status, message)
                }
            }
        }.start()
    }

    private fun report(status: TextView, text: String) {
        status.text = text
        status.visibility = View.VISIBLE
    }

    companion object {
        /** Name, one year and read access are filled in. The repositories have to be picked there. */
        const val CREATE = "https://github.com/settings/personal-access-tokens/new?name=Update-Schluessel&expires_in=366&contents=read"
        private const val WARN_DAYS = 14L

        fun title(activity: Activity, refusal: Updater.Refusal): String = activity.getString(when (refusal) {
            Updater.Refusal.NO_KEY -> R.string.key_needed
            Updater.Refusal.UNKNOWN_KEY -> R.string.key_expired
            Updater.Refusal.WRONG_REPOSITORY -> R.string.key_refused
        })

        fun endsSoon(expires: LocalDate?, today: LocalDate = LocalDate.now()) = expires != null && expires <= today.plusDays(WARN_DAYS)

        fun date(day: LocalDate): String = day.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
    }
}
