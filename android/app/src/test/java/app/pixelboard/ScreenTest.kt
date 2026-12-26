package app.pixelboard

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.GridView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-w360dp-h780dp-xhdpi")
class ScreenTest {
    @Test fun paintUndoAndRender() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        val grid = activity.findViewById<PixelGridView>(R.id.grid)
        assertFalse(activity.findViewById<View>(R.id.send).isEnabled)

        fun touch(action: Int, index: Int) {
            val cell = grid.width * 0.97f / 16
            val x = grid.width * 0.015f + (index % 16 + 0.5f) * cell
            val y = grid.width * 0.015f + (index / 16 + 0.5f) * cell
            grid.dispatchTouchEvent(MotionEvent.obtain(0, 0, action, x, y, 0))
        }
        val heart = listOf("0110110", "1111111", "1111111", "0111110", "0011100", "0001000")
        heart.forEachIndexed { y, row -> row.forEachIndexed { x, c -> if (c == '1') touch(MotionEvent.ACTION_DOWN, (y + 4) * 16 + x + 4) } }
        assertEquals(27, grid.pixels.count { it == 0xFF0000 })
        activity.findViewById<Button>(R.id.undo).performClick()
        assertEquals(26, grid.pixels.count { it == 0xFF0000 })
        touch(MotionEvent.ACTION_DOWN, 224)
        touch(MotionEvent.ACTION_MOVE, 239)
        assertEquals(42, grid.pixels.count { it == 0xFF0000 })

        render(activity.window.decorView, "build/screen.png")
    }

    private val activity by lazy { Robolectric.buildActivity(MainActivity::class.java).setup().get() }
    private val store by lazy { TextureStore(File(activity.filesDir, "test")) }
    private val settings by lazy { activity.getSharedPreferences("test", 0) }
    private var picked: String? = null

    private fun open() = AnimationPicker(activity, settings, store, {}) { picked = it.id }.createView().also(::display)

    private fun display(view: View) {
        activity.setContentView(view)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(900))
    }

    private fun shown(view: View) = view.findViewById<GridView>(R.id.animations).adapter
        .let { a -> (0 until a.count).map { (a.getItem(it) as Motif).id } }

    private fun tile(view: View, id: String): View {
        val grid = view.findViewById<GridView>(R.id.animations)
        return grid.adapter.getView(shown(view).indexOf(id), null, grid)
    }

    private fun category(view: View, title: Int) = view.findViewWithTag<View>(title).performClick()

    @Test fun animationsAndFavorites() {
        var view = open()
        val seen = Animation.Group.entries.flatMap { category(view, it.title); shown(view) }
        assertEquals(Animation.entries.map { it.name }.toSet(), seen.toSet())
        assertEquals(56, seen.size)
        assertEquals(56, Animation.entries.map { activity.getString(it.title) }.distinct().size)

        category(view, R.string.favorites)
        assertEquals(emptyList<String>(), shown(view))
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.hint).visibility)

        category(view, Animation.Group.RETRO.title)
        tile(view, "LAVALAMPE").performClick()
        assertEquals("LAVALAMPE", picked)
        tile(view, "KASSETTE").findViewById<View>(R.id.star).performClick()
        tile(view, "LAVALAMPE").findViewById<View>(R.id.star).performClick()

        // both are still there after the dialog opens again, and one can be removed
        category(view, R.string.favorites)
        view = open()
        assertEquals(listOf("KASSETTE", "LAVALAMPE"), shown(view))
        tile(view, "KASSETTE").findViewById<View>(R.id.star).performClick()
        assertEquals(listOf("LAVALAMPE"), shown(open()))
        category(view, Animation.Group.RETRO.title)
        display(view)
        render(activity.window.decorView, "build/animations.png")
    }

    private val black = IntArray(256)

    private fun openStorage(drawing: IntArray = black) = StoragePicker(activity, settings, store, drawing, { _, _ -> }, {})

    @Test fun designsForTheStorage() {
        store.save(Texture("moving", 150, List(3) { i -> IntArray(256) { i * 1000 + it } }))
        val drawing = IntArray(256) { if (it % 5 == 0) 0x12AB00 + it else 0 }
        var picker = openStorage(drawing)
        var view = picker.createView()
        display(view)
        assertEquals(emptyList<String>(), shown(view))
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.hint).visibility)
        render(activity.window.decorView, "build/storage_empty.png")

        category(view, Animation.Group.RETRO.title)
        tile(view, "LAVALAMPE").performClick()
        tile(view, "KASSETTE").performClick()
        category(view, R.string.group_minecraft)
        tile(view, "texture:moving").performClick()
        category(view, R.string.storage_chosen)
        view.findViewById<View>(R.id.add_drawing).performClick()
        view.findViewById<View>(R.id.add_drawing).performClick() // the same drawing only once
        tile(view, "LAVALAMPE").performClick() // taken out again
        view.findViewWithTag<View>(60).performClick()
        display(view)
        render(activity.window.decorView, "build/storage.png")

        // the choice is still there later, also after painting something else, but without deleted textures
        store.delete("texture:moving")
        picker = openStorage()
        view = picker.createView()
        assertEquals(60, picker.seconds)
        assertEquals(listOf("Kassette", "Zeichnung"), picker.designs.map { it.title })
        org.junit.Assert.assertArrayEquals(drawing, picker.designs[1].frames.single())
        view.findViewById<View>(R.id.add_drawing).performClick() // nothing painted
        assertEquals(2, picker.designs.size)

        for (group in listOf(Animation.Group.SEA, Animation.Group.MAGIC)) {
            category(view, group.title)
            shown(view).forEach { tile(view, it).performClick() }
        }
        assertEquals(12, picker.designs.size)
        category(view, Animation.Group.MAGIC.title)
        display(view)
        render(activity.window.decorView, "build/storage_full.png")
    }

    @Test fun storageDialogNeedsDesigns() {
        activity.findViewById<View>(R.id.store).performClick()
        val dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
        val save = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
        assertFalse(save.isEnabled)
        category(dialog.window!!.decorView, Animation.Group.SEA.title)
        val grid = dialog.findViewById<GridView>(R.id.animations)
        grid.adapter.getView(0, null, grid).performClick()
        assertEquals(true, save.isEnabled)
        shadowOf(Looper.getMainLooper()).idle()
        render(dialog.window!!.decorView, "build/storage_dialog.png")
        save.performClick() // not connected, so nothing is asked
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(activity.getString(R.string.storage_connect_first), org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
    }

    /** Made-up pictures, laid out like the block textures in game files and packs. */
    private fun picture(width: Int, height: Int, color: (Int, Int) -> Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height) for (x in 0 until width) bitmap.setPixel(x, y, color(x, y))
        return java.io.ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private fun archive(vararg files: Pair<String, ByteArray>) = java.io.ByteArrayOutputStream().also { out ->
        java.util.zip.ZipOutputStream(out).use { zip ->
            for ((name, data) in files) {
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(data)
            }
        }
    }.toByteArray()

    private val opaque = 0xFF000000.toInt()
    private fun pattern(x: Int, y: Int) = opaque or (x * 16 shl 16) or (y * 16 shl 8) or 77

    private fun read(data: ByteArray, name: String = "x.jar") = TextureReader.read(data.inputStream(), name)

    @Test fun texturesFromArchives() {
        val block = "assets/minecraft/textures/block/"
        val strip = picture(16, 48) { _, y -> opaque or (y / 16 + 1) }
        val result = read(archive(
            block + "zebra.png" to picture(16, 16, ::pattern),
            block + "moving.png.mcmeta" to """{"animation":{"frametime":3,"frames":[0,{"index":2,"time":5},1]}}""".toByteArray(),
            block + "moving.png" to strip,
            block + "stone.png" to picture(32, 32) { x, y -> pattern(x / 2, y / 2) },
            block + "broken.png" to ByteArray(20),
            block + "grass_block_top.png" to picture(16, 16) { _, _ -> -1 },
            "assets/minecraft/textures/item/apple.png" to picture(16, 16, ::pattern),
            "META-INF/MANIFEST.MF" to ByteArray(3),
        ))
        assertEquals(true, result.fromArchive)
        assertEquals(listOf("grass_block_top", "stone", "moving", "zebra"), result.textures.map { it.name })
        val byName = result.textures.associateBy { it.name }
        val exact = IntArray(256) { pattern(it % 16, it / 16) and 0xFFFFFF }
        org.junit.Assert.assertArrayEquals(exact, byName.getValue("zebra").frames.single())
        org.junit.Assert.assertArrayEquals(exact, byName.getValue("stone").frames.single())
        assertEquals(0x91BD59, byName.getValue("grass_block_top").frames[0][0])
        assertEquals(150, byName.getValue("moving").frameMs)
        assertEquals(listOf(1, 3, 2), byName.getValue("moving").frames.map { it[0] })

        // packs of the other edition use another folder and have no timing next to the picture
        val pack = read(archive("resource_pack/textures/blocks/deep/lava_still.png" to strip)).textures.single()
        assertEquals("lava_still", pack.name)
        assertEquals(100, pack.frameMs)
        assertEquals(3, pack.frames.size)

        val picker = TexturePicker(activity, result.textures) {}
        assertEquals(setOf("grass_block_top", "stone"), picker.chosen.map { it.name }.toSet())
        display(picker.createView())
        render(activity.window.decorView, "build/textures.png")
    }

    @Test fun importedTexturesStayAndCanBeDeleted() {
        val single = read(picture(16, 16, ::pattern), "Mein Block, neu.png")
        assertEquals(false, single.fromArchive)
        assertEquals("mein_block_neu", single.textures.single().name)
        assertEquals(0, read("kein Bild".toByteArray(), "x.txt").textures.size)

        val view = open()
        category(view, R.string.group_minecraft)
        assertEquals(emptyList<String>(), shown(view))
        display(view)
        render(activity.window.decorView, "build/empty.png")

        val moving = Texture("moving", 150, List(3) { i -> IntArray(256) { i * 1000 + it } })
        repeat(2) { store.save(single.textures.single()) } // importing again replaces the old one
        store.save(moving)
        category(view, R.string.group_minecraft)
        assertEquals(listOf("texture:mein_block_neu", "texture:moving"), shown(view))
        val loaded = store.all().first { it.id == "texture:moving" }
        assertEquals(150, loaded.frameMs)
        moving.frames.forEachIndexed { i, frame -> org.junit.Assert.assertArrayEquals(frame, loaded.frames[i]) }

        tile(view, "texture:moving").findViewById<View>(R.id.star).performClick()
        category(view, R.string.favorites)
        assertEquals(listOf("texture:moving"), shown(view))

        category(view, R.string.group_minecraft)
        tile(view, "texture:moving").findViewById<View>(R.id.delete).performClick()
        org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog().getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("texture:mein_block_neu"), shown(view))
        category(view, R.string.favorites)
        assertEquals(emptyList<String>(), shown(view))
        store.delete("texture:mein_block_neu")
        assertEquals(0, store.all().size)
    }

    /** Reads the GIF files with the decoder of Java and compares every pixel. */
    @Test fun animationsSurviveTheGifFormat() {
        val resources = org.robolectric.RuntimeEnvironment.getApplication().resources
        for (animation in Animation.entries) {
            val frames = animation.frames(resources)
            val gif = GifEncoder.encode(frames, animation.frameMs)
            println("GIF ${animation.name} ${frames.size} frames ${gif.size} bytes")
            File("build/${animation.name}.gif").writeBytes(gif)
            val decoded = decode(gif)
            assertEquals(frames.size, decoded.size)
            frames.forEachIndexed { i, frame -> org.junit.Assert.assertArrayEquals(frame, decoded[i]) }
        }
    }

    /** Just enough of a GIF reader for full frames with a global color table. */
    private fun decode(gif: ByteArray): List<IntArray> {
        val bits = (gif.u(10) and 7) + 1
        val clear = 1 shl bits
        fun color(i: Int) = (gif.u(13 + 3 * i) shl 16) or (gif.u(14 + 3 * i) shl 8) or gif.u(15 + 3 * i)
        val frames = mutableListOf<IntArray>()
        var at = 13 + 3 * clear
        while (gif.u(at) != 0x3B) {
            at += 8 + 10 // delay block and image header
            assertEquals(bits, gif.u(at++))
            val data = java.io.ByteArrayOutputStream()
            while (gif.u(at) != 0) {
                data.write(gif, at + 1, gif.u(at))
                at += gif.u(at) + 1
            }
            at++
            val packed = data.toByteArray()
            var position = 0
            fun read(width: Int) = (0 until width).sumOf { ((packed.u(position / 8) shr (position++ % 8)) and 1) shl it }
            assertEquals(clear, read(bits + 1))
            val table = MutableList(clear + 2) { listOf(it) }
            val pixels = mutableListOf<Int>()
            var previous: List<Int>? = null
            var width = bits + 1
            while (true) {
                val code = read(width)
                if (code == clear + 1) break
                val entry = table.getOrNull(code) ?: (previous!! + previous.first())
                previous?.let { table += it + entry.first() }
                pixels += entry
                previous = entry
                if (table.size == 1 shl width) width++
            }
            frames += IntArray(pixels.size) { color(pixels[it]) }
        }
        return frames
    }

    private fun render(root: View, file: String) {
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        File(file).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
