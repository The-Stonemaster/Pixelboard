package app.pixelboard

/** Something to pick and send: a built-in animation or an imported texture. A single frame is a still picture. */
class Motif(val id: String, val title: String, val frameMs: Int, load: () -> List<IntArray>) {
    val frames by lazy(load)
}
