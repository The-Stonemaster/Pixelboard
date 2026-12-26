package app.pixelboard

import android.app.Application

class PixelboardApp : Application() {
    val panel by lazy { Panel(this) }
}
