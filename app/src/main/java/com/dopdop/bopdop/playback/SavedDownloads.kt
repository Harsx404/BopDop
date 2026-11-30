package com.dopdop.bopdop.playback

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import com.dopdop.bopdop.data.MusicRepository
import com.dopdop.bopdop.data.model.Lyrics
import com.dopdop.bopdop.data.model.Track
import com.dopdop.bopdop.data.net.Http
import com.dopdop.bopdop.data.ytm.YtMusic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.images.ArtworkFactory
import java.io.File

/**
 * A downloaded song saved to the phone's Music/Laya folder, tagged, so it shows up properly in any
 * player: title, artist, album, year, cover and the song's lyrics (synced as LRC when we have them,
 * which players such as Poweramp show). FLAC, M4A and MP3 get full tags; WebM (Opus) can't carry
 * them in a form players read, so it's saved with the phone's library fields filled in instead.
 */
@OptIn(UnstableApi::class)
internal object SavedDownloads {
    private const val TAG = "SavedDownloads"

    suspend fun save(ctx: Context, t: Track) = withContext(Dispatchers.IO) {
        runCatching {
            val tmpDir = File(ctx.cacheDir, "export").apply { mkdirs() }
            val raw = File(tmpDir, "song.bin")
            // The downloaded bytes, straight from Laya's download store (no network).
            val src = CacheDataSource.Factory().setCache(Downloads.cache(ctx)).setUpstreamDataSourceFactory(null)
                .setCacheKeyFactory { it.key ?: t.id }.createDataSource()
            src.open(DataSpec.Builder().setUri("bopdop://play?id=${t.id}").setKey(t.id).build())
            raw.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) { val n = src.read(buf, 0, buf.size); if (n < 0) break; out.write(buf, 0, n) }
            }
            src.close()
            val kind = kindOf(raw)
            val file = File(tmpDir, "song.${kind.ext}").also { raw.renameTo(it) }
            if (kind.taggable) tag(file, t)
            publish(ctx, file, t, kind)
            file.delete()
            Log.i(TAG, "saved ${t.title} as ${kind.ext}${if (kind.taggable) " with tags" else ""}")
        }.onFailure { Log.w(TAG, "couldn't save ${t.title}: ${it.message}") }
    }

    private class Kind(val ext: String, val mime: String, val taggable: Boolean)

    /** What the bytes are, from their first bytes. */
    private fun kindOf(f: File): Kind {
        val h = ByteArray(12); f.inputStream().use { it.read(h) }
        return when {
            String(h, 0, 4) == "fLaC" -> Kind("flac", "audio/flac", true)
            String(h, 4, 4) == "ftyp" -> Kind("m4a", "audio/mp4", true)
            String(h, 0, 3) == "ID3" || (h[0] == 0xFF.toByte() && (h[1].toInt() and 0xE0) == 0xE0) -> Kind("mp3", "audio/mpeg", true)
            else -> Kind("webm", "audio/webm", false)
        }
    }

    private suspend fun tag(file: File, t: Track) {
        val af = AudioFileIO.read(file)
        val tag = af.tagOrCreateAndSetDefault
        tag.setField(FieldKey.TITLE, t.title)
        if (t.artist.isNotBlank()) tag.setField(FieldKey.ARTIST, t.artist)
        if (t.album.isNotBlank()) tag.setField(FieldKey.ALBUM, t.album)
        lrc(runCatching { MusicRepository.lyrics(t) }.getOrNull())?.let { runCatching { tag.setField(FieldKey.LYRICS, it) } }
        cover(t)?.let { bytes ->
            val art = ArtworkFactory.getNew().apply { binaryData = bytes; mimeType = "image/jpeg"; pictureType = 3 }
            runCatching { tag.deleteArtworkField(); tag.setField(art) }
        }
        af.commit()
    }

    /** Synced lyrics as LRC ("[01:02.34]line"), else the plain text. */
    private fun lrc(l: Lyrics?): String? {
        if (l == null) return null
        if (l.isSynced) return l.synced.joinToString("\n") { line ->
            val m = line.timeMs / 60_000; val s = (line.timeMs / 1000) % 60; val cs = (line.timeMs % 1000) / 10
            "[%02d:%02d.%02d]%s".format(m, s, cs, line.text)
        }
        return l.plain?.takeIf { it.isNotBlank() }
    }

    private fun cover(t: Track): ByteArray? = t.artwork.takeIf { it.isNotBlank() }?.let { url ->
        runCatching { Http.client.newCall(Request.Builder().url(YtMusic.resize(url, 1000)).build()).execute().use { if (it.isSuccessful) it.body?.bytes() else null } }.getOrNull()
    }

    /** Into Music/Laya through the media library, so every player finds it (no storage permission needed). */
    private fun publish(ctx: Context, file: File, t: Track, kind: Kind) {
        val name = "${t.artist.substringBefore(",").trim()} - ${t.title}".replace(Regex("[\\\\/:*?\"<>|]"), " ").take(120) + "." + kind.ext
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name)
            put(MediaStore.Audio.Media.MIME_TYPE, kind.mime)
            put(MediaStore.Audio.Media.TITLE, t.title)
            put(MediaStore.Audio.Media.ARTIST, t.artist)
            put(MediaStore.Audio.Media.ALBUM, t.album)
            put(MediaStore.Audio.Media.IS_MUSIC, 1)
            if (Build.VERSION.SDK_INT >= 29) { put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/Laya"); put(MediaStore.Audio.Media.IS_PENDING, 1) }
        }
        val collection = if (Build.VERSION.SDK_INT >= 29) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val uri = ctx.contentResolver.insert(collection, values) ?: error("no media library entry")
        ctx.contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
        if (Build.VERSION.SDK_INT >= 29) ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
    }
}
