package app.pixelboard

import android.content.Context
import java.io.File
import java.io.IOException
import java.time.LocalDate

/** Keeps the key for updates on this device. The folder is private to the app and never part of a backup. */
class KeyStore(context: Context) {
    private val file = File(context.noBackupFilesDir, "update-key")
    private val settings = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    var key: String
        get() = try { file.readText().trim() } catch (e: IOException) { "" }
        set(value) = file.writeText(value)

    /** After "Später" the app asks again a week later. */
    fun postpone(today: LocalDate = LocalDate.now()) = settings.edit().putLong("ask", today.plusDays(7).toEpochDay()).apply()

    fun mayAsk(today: LocalDate = LocalDate.now()) = today.toEpochDay() >= settings.getLong("ask", 0)
}
