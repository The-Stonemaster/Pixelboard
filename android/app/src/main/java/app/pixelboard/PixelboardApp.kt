package app.pixelboard

import android.app.Application

open class PixelboardApp : Application() {
    val panel by lazy { Panel(this) }
    open val updater = Updater()
}
