package app.pixelboard

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

/** A block texture from a file of the user, scaled to the panel. */
class Texture(val name: String, val frameMs: Int, val frames: List<IntArray>) {
    val title get() = name.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

/** Reads block textures from picture files, from the game file (.jar) and from resource packs (.zip, .mcpack). */
object TextureReader {
    class Result(val textures: List<Texture>, val fromArchive: Boolean)

    private val BLOCK = Regex("""(?:^|/)textures/blocks?/(?:.+/)?([^/]+)\.png(\.mcmeta)?$""", RegexOption.IGNORE_CASE)
    private const val MAX_FILE = 4 shl 20
    private const val MAX_FRAMES = 64
    private const val TICK_MS = 50

    /** Well-known blocks come first and are already ticked. Both editions of the game have their own names. */
    private val KNOWN = listOf(
        "grass_block_side", "grass_side_carried", "grass_side", "grass_block_top", "dirt", "stone", "cobblestone", "oak_planks", "planks_oak",
        "oak_log", "log_oak", "bricks", "brick", "stone_bricks", "stonebrick", "sand", "gravel", "bookshelf", "crafting_table_front",
        "furnace_front", "furnace_front_off", "furnace_front_on", "tnt_side", "coal_ore", "iron_ore", "gold_ore", "diamond_ore",
        "emerald_ore", "redstone_ore", "lapis_ore", "iron_block", "gold_block", "diamond_block", "emerald_block", "obsidian",
        "crying_obsidian", "glowstone", "netherrack", "bedrock", "carved_pumpkin", "pumpkin_face_off", "jack_o_lantern",
        "pumpkin_face_on", "melon_side", "cactus_side", "slime_block", "slime", "honey_block_side", "note_block", "noteblock",
        "water_still", "lava_still", "nether_portal", "portal", "sea_lantern", "command_block_front",
    )

    /** These are gray in the files, the game colors them by landscape. The values are typical for a meadow. */
    private fun tint(name: String): Int? = when {
        name == "grass_block_top" || name == "grass_top" || name == "short_grass" || name == "fern" -> 0x91BD59
        name in listOf("oak_leaves", "jungle_leaves", "acacia_leaves", "dark_oak_leaves", "mangrove_leaves", "vine", "leaves_oak") -> 0x77AB2F
        name == "spruce_leaves" -> 0x619961
        name == "birch_leaves" -> 0x80A755
        name == "water_still" || name == "water_flow" -> 0x3F76E4
        else -> null
    }

    fun isKnown(texture: Texture) = texture.name in KNOWN

    @Throws(IOException::class)
    fun read(input: InputStream, fileName: String): Result {
        val stream = BufferedInputStream(input)
        stream.mark(4)
        val archive = stream.read() == 'P'.code && stream.read() == 'K'.code
        stream.reset()
        if (archive) return Result(readArchive(stream), true)
        val texture = decode(cleanName(fileName.substringBeforeLast('.')), readLimited(stream), null)
        return Result(listOfNotNull(texture), false)
    }

    private fun readArchive(stream: InputStream): List<Texture> {
        val pictures = LinkedHashMap<String, ByteArray>()
        val timings = HashMap<String, String>()
        ZipInputStream(stream).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val match = BLOCK.find(entry.name) ?: continue
                val name = cleanName(match.groupValues[1])
                if (match.groupValues[2].isNotEmpty()) timings.putIfAbsent(name, readLimited(zip).decodeToString())
                else pictures.putIfAbsent(name, readLimited(zip))
            }
        }
        return pictures.mapNotNull { (name, data) -> decode(name, data, timings[name]) }
            .sortedWith(compareBy({ KNOWN.indexOf(it.name).let { i -> if (i < 0) KNOWN.size else i } }, { it.name }))
    }

    private fun decode(name: String, data: ByteArray, timing: String?): Texture? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, options)
        val width = options.outWidth
        val height = options.outHeight
        if (width <= 0 || height <= 0 || width.toLong() * height > 16_000_000) return null
        val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }) ?: return null

        // moving textures hold their frames below each other
        val strip = height > width && height % width == 0
        val tileHeight = if (strip) width else height
        val tint = tint(name)
        val tiles = List(minOf(height / tileHeight, MAX_FRAMES)) { i ->
            val pixels = IntArray(width * tileHeight)
            bitmap.getPixels(pixels, 0, width, 0, i * tileHeight, width, tileHeight)
            val scaled = Drawing.scale(pixels, width, tileHeight, crop = true)
            if (tint == null) scaled else IntArray(scaled.size) { multiply(scaled[it], tint) }
        }
        val (frameMs, order) = readTiming(timing)
        val frames = order.mapNotNull(tiles::getOrNull).take(MAX_FRAMES).ifEmpty { tiles }
        return Texture(name, frameMs, frames)
    }

    private fun readTiming(text: String?): Pair<Int, List<Int>> {
        // without a description, as in packs of the Bedrock Edition, two ticks look right
        if (text == null) return 2 * TICK_MS to emptyList()
        return try {
            val animation = JSONObject(text).optJSONObject("animation") ?: return 2 * TICK_MS to emptyList()
            val order = animation.optJSONArray("frames")
            val frameMs = animation.optInt("frametime", 1).coerceIn(1, 200) * TICK_MS
            frameMs to List(order?.length() ?: 0) { i -> order!!.optJSONObject(i)?.optInt("index") ?: order.optInt(i) }
        } catch (e: JSONException) {
            2 * TICK_MS to emptyList()
        }
    }

    private fun multiply(a: Int, b: Int) =
        listOf(16, 8, 0).fold(0) { sum, shift -> sum or (((a shr shift and 0xFF) * (b shr shift and 0xFF) / 255) shl shift) }

    /** Names become part of file names and of the list of favorites. */
    private fun cleanName(name: String) = name.lowercase().replace(Regex("[^a-z0-9_]+"), "_").trim('_').take(60).ifEmpty { "textur" }

    private fun readLimited(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            out.write(buffer, 0, n)
            if (out.size() > MAX_FILE) throw IOException("Datei zu groß")
        }
    }
}

/** The imported textures, one file each: all frames below each other, the time per frame in the name. */
class TextureStore(private val folder: File) {
    private val pattern = Regex("""([a-z0-9_]+)\.(\d+)\.png""")

    fun all(): List<Motif> = folder.listFiles().orEmpty().mapNotNull { file ->
        val (name, ms) = pattern.matchEntire(file.name)?.destructured ?: return@mapNotNull null
        Motif(PREFIX + name, Texture(name, 0, emptyList()).title, ms.toInt()) { load(file) }
    }.sortedBy { it.title }

    @Throws(IOException::class)
    fun save(texture: Texture) {
        folder.mkdirs()
        val size = Protocol.SIZE
        val pixels = texture.frames.flatMap { it.asIterable() }.map { it or (0xFF shl 24) }.toIntArray()
        val bitmap = Bitmap.createBitmap(pixels, size, size * texture.frames.size, Bitmap.Config.ARGB_8888)
        val temporary = File(folder, "neu.tmp")
        temporary.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        delete(PREFIX + texture.name)
        if (!temporary.renameTo(File(folder, "${texture.name}.${texture.frameMs}.png"))) throw IOException("nicht gespeichert")
    }

    fun delete(id: String) {
        val name = id.removePrefix(PREFIX)
        folder.listFiles().orEmpty().filter { pattern.matchEntire(it.name)?.groupValues?.get(1) == name }.forEach { it.delete() }
    }

    private fun load(file: File): List<IntArray> {
        val bitmap = BitmapFactory.decodeFile(file.path) ?: return listOf(IntArray(Protocol.PIXELS))
        return framesOf(bitmap)
    }

    companion object {
        const val PREFIX = "texture:"
    }
}

/** Splits a picture with 16x16 frames below each other. */
fun framesOf(bitmap: Bitmap): List<IntArray> {
    val size = Protocol.SIZE
    return List(bitmap.height / size) { i ->
        val frame = IntArray(Protocol.PIXELS)
        bitmap.getPixels(frame, 0, size, 0, i * size, size, size)
        IntArray(frame.size) { frame[it] and 0xFFFFFF }
    }
}
