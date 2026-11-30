package com.dopdop.bopdop.data.lyrics

import android.content.Context
import com.dopdop.bopdop.data.model.Lyrics
import com.dopdop.bopdop.data.model.Track
import org.json.JSONObject
import java.io.File

/**
 * Lyrics memory for lyrics-first search: the words of songs you've played here, kept as plain text
 * on the phone (newest 2,000 songs, a few MB), so a remembered line finds a song you know even
 * when the catalogue's search doesn't, and with no network at all.
 */
object LyricsIndex {
    private const val MAX = 2_000
    private var dir: File? = null

    fun init(context: Context) { dir = File(context.filesDir, "lyrics_index").apply { mkdirs() } }

    private fun key(id: String) = id.replace(Regex("[^A-Za-z0-9_.-]"), "_")

    /** Keep [t]'s lyrics (as text lines). Called whenever lyrics load for a song. */
    fun remember(t: Track, l: Lyrics) {
        val d = dir ?: return
        val lines = if (l.isSynced) l.synced.map { it.text } else l.plain.orEmpty().lines()
        val text = lines.map { it.trim() }.filter { it.isNotEmpty() && it != "♪" }.joinToString("\n")
        if (text.isEmpty()) return
        runCatching {
            File(d, key(t.id) + ".json").writeText(JSONObject().put("track", t.toJson()).put("text", text).toString())
            val files = d.listFiles() ?: return
            if (files.size > MAX) files.sortedBy { it.lastModified() }.take(files.size - MAX).forEach { it.delete() }
        }
    }

    /** Every remembered song with its lyric lines. */
    fun all(): Sequence<Pair<Track, List<String>>> {
        val files = dir?.listFiles()?.sortedByDescending { it.lastModified() } ?: return emptySequence()
        return files.asSequence().mapNotNull { f ->
            runCatching {
                val o = JSONObject(f.readText())
                Track.fromJson(o.getJSONObject("track")) to o.getString("text").lines()
            }.getOrNull()
        }
    }
}
