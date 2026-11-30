package com.dopdop.bopdop.playback

import android.util.Log
import com.dopdop.bopdop.data.MusicRepository
import com.dopdop.bopdop.data.model.LyricLine
import com.dopdop.bopdop.data.model.Track
import com.dopdop.bopdop.data.net.Http
import com.dopdop.bopdop.data.net.TtlCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** A part of a video to skip, from SponsorBlock: [category] is "sponsor", "music_offtopic"… */
data class SkipSegment(val startMs: Long, val endMs: Long, val category: String)

/**
 * SponsorBlock, as Tuby uses it: the community's marks for the parts of a YouTube video that aren't
 * the point (sponsors, the talking before a music video starts…). Asked for by the first 4 characters
 * of the id's SHA-256, so the service never learns which video is playing.
 */
object SponsorBlock {
    /** Every category, its name, and whether it's skipped until you choose. */
    val KINDS = listOf(
        Triple("music_offtopic", "Non-music parts", true), Triple("sponsor", "Sponsors", true),
        Triple("selfpromo", "Self-promotion", true), Triple("interaction", "Subscribe reminders", true),
        Triple("intro", "Intros", false), Triple("outro", "End cards", false), Triple("preview", "Previews", false),
    )
    val DEFAULTS = KINDS.filter { it.third }.map { it.first }
    private val cache = TtlCache<String, List<SkipSegment>>(6 * 3600_000L, 200)

    suspend fun segments(videoId: String): List<SkipSegment> = cache.getOrLoad(videoId) {
        withContext(Dispatchers.IO) {
            runCatching {
                val hash = MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray()).joinToString("") { "%02x".format(it) }
                val cats = JSONArray(KINDS.map { it.first }).toString()
                val url = "https://sponsor.ajay.app/api/skipSegments/${hash.take(4)}?categories=" + java.net.URLEncoder.encode(cats, "UTF-8")
                Http.client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    if (!r.isSuccessful) return@runCatching emptyList()
                    val arr = JSONArray(r.body?.string().orEmpty())
                    (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.firstOrNull { it.optString("videoID") == videoId }
                        ?.optJSONArray("segments")?.let { s ->
                            (0 until s.length()).mapNotNull { s.optJSONObject(it) }.map { o ->
                                val seg = o.getJSONArray("segment")
                                SkipSegment((seg.getDouble(0) * 1000).toLong(), (seg.getDouble(1) * 1000).toLong(), o.optString("category"))
                            }
                        }.orEmpty()
                }
            }.getOrDefault(emptyList())
        }
    }
}

/**
 * Where a song's best part is, on the file that's actually playing (Hi-Res and FLAC included, which
 * aren't on the YouTube video's timeline):
 * 1. its synced lyrics, already timed to the album version: the chorus is the line block sung most;
 * 2. YouTube's "Most Replayed" graph for the song version, used only when its length matches the
 *    track within 2 s, and then only to say which chorus (the one nearest its peak);
 * 3. a third of the way in.
 */
object BestPart {
    private const val TAG = "BestPart"
    private val cache = TtlCache<String, Long>(12 * 3600_000L, 300)

    /** ms into [t] where its best part starts. [durationMs] is the playing file's length. */
    suspend fun of(t: Track, durationMs: Long): Long = cache.getOrLoad("${t.id}@${durationMs / 2000}") {
        val lyrics = runCatching { MusicRepository.lyrics(t) }.getOrNull()?.synced.orEmpty()
        val peak = if (t.id.startsWith("yt:")) runCatching { mostReplayedPeak(t.rawId, durationMs) }.getOrNull() else null
        val chorus = choruses(lyrics)
        val start = when {
            chorus.isNotEmpty() && peak != null -> chorus.minBy { kotlin.math.abs(it - peak) }
            chorus.isNotEmpty() -> chorus.getOrElse(1) { chorus[0] }   // the second time round is usually the full chorus
            peak != null -> peak
            else -> durationMs / 3
        }
        // A beat before it, so it never starts mid-word.
        (start - 1_200).coerceIn(0, (durationMs - 30_000).coerceAtLeast(0)).also {
            Log.i(TAG, "${t.title}: best part at ${it / 1000}s (lyrics ${chorus.size} choruses, peak ${peak?.div(1000)})")
        }
    }

    /** Start times of the most-sung line's appearances (the chorus), if any line comes back 2+ times. */
    internal fun choruses(lines: List<LyricLine>): List<Long> {
        val sung = lines.filter { it.text.isNotBlank() && it.text.trim() != "♪" }
        val key = { s: String -> s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim() }
        val repeated = sung.groupBy { key(it.text) }.filterKeys { it.length >= 6 }.values.filter { it.size >= 2 }
        val best = repeated.maxByOrNull { it.size } ?: return emptyList()
        // Several appearances close together are one chorus: keep each run's first line.
        return best.map { it.timeMs }.sorted().fold(mutableListOf()) { acc, ms -> if (acc.isEmpty() || ms - acc.last() > 20_000) acc += ms; acc }
    }

    /** The Most Replayed peak (ms), when the graph exists and fits a track of [durationMs]. */
    private suspend fun mostReplayedPeak(videoId: String, durationMs: Long): Long? = withContext(Dispatchers.IO) {
        val body = JSONObject().put("videoId", videoId).put("context", JSONObject().put("client",
            JSONObject().put("clientName", "WEB").put("clientVersion", "2.20251101.00.00").put("hl", "en"))).toString()
        val text = Http.client.newCall(Request.Builder().url("https://www.youtube.com/youtubei/v1/next?prettyPrint=false")
            .post(body.toRequestBody("application/json".toMediaType())).build()).execute().use { it.body?.string() } ?: return@withContext null
        val i = text.indexOf("MARKER_TYPE_HEATMAP").takeIf { it > 0 } ?: return@withContext null
        val arr = Regex("\"startMillis\":\"(\\d+)\",\"durationMillis\":\"(\\d+)\",\"intensityScoreNormalized\":([0-9.eE-]+)")
            .findAll(text, (i - 40_000).coerceAtLeast(0)).map { Triple(it.groupValues[1].toLong(), it.groupValues[2].toLong(), it.groupValues[3].toDouble()) }.toList()
        if (arr.size < 20) return@withContext null
        val total = arr.maxOf { it.first + it.second }
        if (durationMs > 0 && kotlin.math.abs(total - durationMs) > 2_000) return@withContext null   // another edit: don't trust its times
        // Skip the first 10 %: the opening is often "replayed" just because people start there.
        arr.filter { it.first > total / 10 }.maxByOrNull { it.third }?.first
    }
}
