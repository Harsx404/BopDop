package com.dopdop.bopdop.data

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.dopdop.bopdop.data.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.zip.ZipInputStream

/**
 * A theme pack from the BopDop store: colours for light and dark, a backdrop, an icon set, a
 * mascot and a seek bar look, any of which may be left out. Packs are only data (a manifest and
 * images), never code, and only packs signed with BopDop's key install.
 */
class ThemePack(
    val id: String,
    val name: String,
    val author: String,
    val version: Int,
    private val dir: File,
    private val colors: Map<String, Map<String, Color>>,
    private val backdrops: Map<String, String>,
    /** Pixel art: scale the backdrop and icons without smoothing. */
    val pixel: Boolean,
    private val iconFiles: List<String>,
    private val mascotFile: String?,
    val mascotName: String?,
    /** A [SeekStyle] name to switch to when the pack is applied, and the bar's own colours. */
    val seekStyle: String?,
    val seekPlayed: Color?,
    val seekRest: Color?,
    private val previewFile: String?,
    /** Now Playing's strip: scenery (rooftops, a skyline…) across the bottom of the cover. */
    private val horizonFile: String? = null,
    /** The colour the strip stands on; the player's background below it, so the two meet without a seam. */
    val horizonGround: Color? = null,
) {
    /** The pack's colour for [token] in light or dark, or null to keep BopDop's own. */
    fun color(token: String, dark: Boolean): Color? = (colors[if (dark) "dark" else "light"] ?: colors["dark"] ?: colors["light"])?.get(token)

    val hasIcons get() = iconFiles.size == 3
    val hasMascot get() = mascotFile != null

    fun backdropFile(dark: Boolean): File? = (backdrops[if (dark) "dark" else "light"] ?: backdrops["dark"] ?: backdrops["light"])?.let { File(dir, it) }
    fun previewFile(): File? = previewFile?.let { File(dir, it) } ?: backdropFile(true)
    fun mascotFile(): File? = mascotFile?.let { File(dir, it) }
    fun horizonFile(): File? = horizonFile?.let { File(dir, it) }

    private var icons: List<ImageBitmap>? = null
    /** The three 4×4 sheets of 24-pixel icons, in BopDop's festive icon order; loaded once. */
    @Synchronized fun iconSheets(): List<ImageBitmap>? {
        if (!hasIcons) return null
        icons?.let { return it }
        return iconFiles.mapNotNull { decode(File(dir, it)) }.takeIf { it.size == 3 }?.also { icons = it }
    }

    companion object {
        fun decode(f: File): ImageBitmap? =
            runCatching { BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inScaled = false })?.asImageBitmap() }.getOrNull()
    }
}

/**
 * Installed theme packs: downloaded from the BopDop website (a `bopdop://pack?u=…` link) or picked
 * as a `.bopdop` file. A pack is a zip of `manifest.json`, `signature` and its images. Before
 * anything is unpacked it's checked: the manifest must carry BopDop's signature, every file must
 * be listed in it with a matching SHA-256, names are plain (no folders), only PNG, WebP and JSON,
 * and sizes are capped. Installed packs live in the app's private files.
 */
object ThemePacks {
    private const val TAG = "ThemePacks"
    /** The only hosts a pack is downloaded from. */
    private val HOSTS = setOf("bopdop.online", "www.bopdop.online")
    private const val MAX_PACK = 30L * 1024 * 1024
    private const val MAX_FILE = 10L * 1024 * 1024
    private const val MAX_SIDE = 4096
    private val NAME = Regex("^[a-z0-9][a-z0-9_-]{0,63}\\.(png|webp|json)$")

    /**
     * BopDop's pack-signing public key (ECDSA P-256, X.509). The private half stays with whoever
     * builds packs (see tools/packs); a pack signed with anything else won't install.
     */
    private const val PUBLIC_KEY = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE1Rom3THbxfHVyQ7fiiL4cM3UWGReV/EN6UHjA7tbHRflvTm5uNtdirGRqRZirZ1CrewvLUylHpeVM5miaf03lw=="

    private lateinit var root: File
    /** The AMOLED theme ships with the app: true black, nothing to download, can't be removed. */
    const val AMOLED_ID = "laya-amoled"
    private val amoledColors = mapOf(
        "ink" to Color(0xFFF2F2F5), "text2" to Color(0xA8F2F2F5), "text3" to Color(0x70F2F2F5),
        "pearl" to Color(0xFF000000), "veil" to Color(0xFF161618),
        "onMedia" to Color(0xFFFFFFFF), "onMedia2" to Color(0xCCFFFFFF),
    )
    val AMOLED = ThemePack(
        id = AMOLED_ID, name = "AMOLED", author = "True black", version = 1, dir = File(""),
        colors = mapOf("dark" to amoledColors, "light" to amoledColors), backdrops = emptyMap(), pixel = false,
        iconFiles = emptyList(), mascotFile = null, mascotName = null, seekStyle = null, seekPlayed = null, seekRest = null,
        previewFile = null,
    )
    fun isBuiltIn(id: String) = id == AMOLED_ID

    private val _packs = MutableStateFlow<List<ThemePack>>(listOf(AMOLED))
    val packs: StateFlow<List<ThemePack>> = _packs.asStateFlow()

    fun init(ctx: Context) {
        if (::root.isInitialized) return
        root = File(ctx.filesDir, "packs").apply { mkdirs() }
        _packs.value = listOf(AMOLED) + root.listFiles().orEmpty().filter { it.isDirectory && it.name != AMOLED_ID }.mapNotNull { dir ->
            runCatching { load(dir) }.onFailure { Log.w(TAG, "dropping broken pack ${dir.name}", it); dir.deleteRecursively() }.getOrNull()
        }.sortedBy { it.name.lowercase() }
    }

    fun get(id: String): ThemePack? = _packs.value.firstOrNull { it.id == id }

    /** True for a link this app should download a pack from. */
    fun isPackLink(text: String): Boolean = runCatching { Uri.parse(text.trim()) }.getOrNull()
        ?.let { (it.scheme == "laya" || it.scheme == "bopdop") && it.host == "pack" } == true

    /** Download and install the pack a `bopdop://pack?u=https://bopdop.online/…` link points at. */
    suspend fun installFromLink(text: String): Result<ThemePack> = withContext(Dispatchers.IO) {
        runCatching {
            val url = Uri.parse(text.trim()).getQueryParameter("u") ?: error("This link doesn't point at a theme")
            val u = Uri.parse(url)
            require(u.scheme == "https" && u.host in HOSTS) { "Themes only install from bopdop.online" }
            Http.client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) error("Download failed (HTTP ${r.code})")
                val body = r.body ?: error("Download failed")
                if (body.contentLength() > MAX_PACK) error("This theme is too large")
                install(body.byteStream())
            }
        }
    }

    /** Install a `.bopdop` file the user picked. */
    suspend fun installFromFile(ctx: Context, uri: Uri): Result<ThemePack> = withContext(Dispatchers.IO) {
        runCatching { ctx.contentResolver.openInputStream(uri)?.use { install(it) } ?: error("Couldn't open that file") }
    }

    fun remove(id: String) {
        if (isBuiltIn(id)) return
        File(root, id).deleteRecursively()
        _packs.value = _packs.value.filterNot { it.id == id }
        if (LibraryStore.settings.themePack == id) LibraryStore.updateSettings { it.copy(themePack = "") }
    }

    /** Read the zip into memory (it's small and capped), check everything, then unpack it. */
    private fun install(stream: InputStream): ThemePack {
        val entries = LinkedHashMap<String, ByteArray>()
        var total = 0L
        ZipInputStream(stream).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) error("A theme can't contain folders")
                val name = e.name
                if (name != "manifest.json" && name != "signature" && !NAME.matches(name)) error("Unexpected file in theme: $name")
                if (name in entries) error("Duplicate file in theme: $name")
                val bytes = readCapped(zip, MAX_FILE)
                total += bytes.size
                if (total > MAX_PACK) error("This theme is too large")
                entries[name] = bytes
            }
        }
        val manifestBytes = entries["manifest.json"] ?: error("Not a Laya theme (no manifest)")
        val signature = entries["signature"] ?: error("This theme isn't signed")
        if (!verify(manifestBytes, signature)) error("This theme isn't from Laya, so it wasn't installed")
        val manifest = JSONObject(String(manifestBytes, Charsets.UTF_8))
        if (manifest.optInt("format") != 1) error("This theme needs a newer version of Laya")
        // Every file must be listed and match: nothing slipped in after signing.
        val listed = manifest.getJSONObject("files")
        val names = entries.keys - setOf("manifest.json", "signature")
        if (names != listed.keys().asSequence().toSet()) error("This theme's files don't match its manifest")
        for (n in names) if (!sha256(entries.getValue(n)).equals(listed.getString(n), ignoreCase = true)) error("$n was changed after the theme was signed")
        for (n in names.filter { !it.endsWith(".json") }) checkImage(n, entries.getValue(n))
        val id = manifest.getString("id")
        require(Regex("^[a-z0-9][a-z0-9-]{1,47}$").matches(id)) { "Bad theme id" }

        // Unpack beside, then swap in, so a failed write never leaves half a theme.
        val tmp = File(root, ".$id.tmp").apply { deleteRecursively(); mkdirs() }
        entries.forEach { (n, b) -> File(tmp, n).writeBytes(b) }
        val dest = File(root, id)
        dest.deleteRecursively()
        if (!tmp.renameTo(dest)) { tmp.deleteRecursively(); error("Couldn't save the theme") }
        val pack = load(dest)
        _packs.value = (_packs.value.filterNot { it.id == id } + pack).sortedBy { it.name.lowercase() }
        Log.i(TAG, "installed ${pack.id} v${pack.version}")
        return pack
    }

    private fun readCapped(input: InputStream, cap: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var n: Int
        while (input.read(buf).also { n = it } > 0) {
            out.write(buf, 0, n)
            if (out.size() > cap) error("A file in this theme is too large")
        }
        return out.toByteArray()
    }

    private fun checkImage(name: String, bytes: ByteArray) {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) error("$name isn't a picture")
        if (o.outWidth > MAX_SIDE || o.outHeight > MAX_SIDE) error("$name is too large")
    }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun verify(data: ByteArray, signature: ByteArray): Boolean = runCatching {
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.decode(PUBLIC_KEY, Base64.DEFAULT)))
        val sig = Base64.decode(String(signature, Charsets.US_ASCII).trim(), Base64.DEFAULT)
        Signature.getInstance("SHA256withECDSA").run { initVerify(key); update(data); verify(sig) }
    }.getOrDefault(false)

    /** A pack already installed and checked: just read its manifest. */
    private fun load(dir: File): ThemePack {
        val m = JSONObject(File(dir, "manifest.json").readText())
        fun colorsOf(o: JSONObject?) = o?.keys()?.asSequence()?.mapNotNull { k -> parseColor(o.optString(k))?.let { k to it } }?.toMap().orEmpty()
        val colors = m.optJSONObject("colors")?.let { c -> listOf("light", "dark").associateWith { colorsOf(c.optJSONObject(it)) } }.orEmpty()
        val backdrop = m.optJSONObject("backdrop")
        val backdrops = listOf("light", "dark").mapNotNull { k -> backdrop?.optString(k)?.ifBlank { null }?.let { k to it } }.toMap()
        val icons = m.optJSONArray("icons")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        val mascot = m.optJSONObject("mascot")
        val seek = m.optJSONObject("seekbar")
        val player = m.optJSONObject("player")
        return ThemePack(
            id = m.getString("id"), name = m.optString("name", m.getString("id")), author = m.optString("author", "Laya"),
            version = m.optInt("version", 1), dir = dir, colors = colors, backdrops = backdrops,
            pixel = backdrop?.optBoolean("pixel") == true || m.optBoolean("pixel"),
            iconFiles = icons, mascotFile = mascot?.optString("sheet")?.ifBlank { null }, mascotName = mascot?.optString("name")?.ifBlank { null },
            seekStyle = seek?.optString("style")?.ifBlank { null }?.uppercase(),
            seekPlayed = seek?.optString("played")?.let(::parseColor), seekRest = seek?.optString("rest")?.let(::parseColor),
            previewFile = m.optString("preview").ifBlank { null },
            horizonFile = player?.optString("horizon")?.ifBlank { null },
            horizonGround = player?.optString("ground")?.let(::parseColor),
        )
    }

    /** "#RRGGBB" or "#AARRGGBB". */
    internal fun parseColor(s: String): Color? {
        val h = s.trim().removePrefix("#")
        val v = h.toLongOrNull(16) ?: return null
        return when (h.length) { 6 -> Color(0xFF000000 or v); 8 -> Color(v); else -> null }
    }
}
