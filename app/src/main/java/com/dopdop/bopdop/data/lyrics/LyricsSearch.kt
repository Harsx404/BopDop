package com.dopdop.bopdop.data.lyrics

import com.dopdop.bopdop.data.model.Track
import com.dopdop.bopdop.data.ytm.YtMusic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Lyrics-first search: type a line you remember, find the song. The catalogue's own search
 * already knows a lot of lyrics; its top songs (for the line, and for the line plus "lyrics") are
 * then checked against their real lyrics, and only songs whose lyrics hold the line are shown,
 * with the line itself. Words match loosely, the way people type lyrics: Hinglish spellings
 * ("gayi"/"gai", "jaana"/"jana"), and lyrics in Devanagari, Gurmukhi, Arabic or other scripts are
 * romanized before comparing.
 */
object LyricsSearch {
    data class Hit(val track: Track, val line: String, val score: Double)

    /** A line of lyrics is a few words long; shorter queries are titles and names. */
    fun looksLikeLyrics(q: String) = words(q).size >= 4

    private const val CANDIDATES = 5
    private const val MIN_SCORE = 0.6

    suspend fun find(q: String, searched: List<Track>): List<Hit> = withContext(Dispatchers.IO) {
        val want = words(q)
        if (want.size < 4) return@withContext emptyList()
        // First the songs you've played here (their lyrics are on the phone), then the catalogue's picks.
        val known = LyricsIndex.all().mapNotNull { (t, lines) -> bestLine(want, lines)?.let { (line, score) -> Hit(t, line, score) } }
            .filter { it.score >= MIN_SCORE }.sortedByDescending { it.score }.take(3).toList()
        val more = runCatching { YtMusic.searchSongs("$q lyrics") }.getOrDefault(emptyList())
        val candidates = (searched.take(3) + more.take(3) + searched.drop(3)).distinctBy { it.id }.take(CANDIDATES)
        coroutineScope {
            candidates.map { t ->
                async {
                    val lyrics = withTimeoutOrNull(6_000) { runCatching { LyricsApi.get(t) }.getOrNull() } ?: return@async null
                    val lines = if (lyrics.isSynced) lyrics.synced.map { it.text } else lyrics.plain.orEmpty().lines()
                    bestLine(want, lines)?.let { (line, score) -> Hit(t, line, score) }
                }
            }.awaitAll().filterNotNull().filter { it.score >= MIN_SCORE }.sortedByDescending { it.score }
        }.let { found -> (known + found).distinctBy { it.track.id } }
    }

    /** The lyric line (with the one after it, as people run lines together) that holds most of [want]. */
    internal fun bestLine(want: List<String>, lines: List<String>): Pair<String, Double>? {
        val clean = lines.map { it.trim() }.filter { it.isNotEmpty() && it != "♪" }
        if (clean.isEmpty()) return null
        val latin = clean.map { l -> if (Romanize.canRomanize(l)) Romanize.line(l, false) else l }
        fun share(text: String) = words(text).let { have -> want.count { w -> have.any { same(w, it) } }.toDouble() / want.size }
        var best: Pair<String, Double>? = null
        var bestOwn = -1.0
        for (i in clean.indices) {
            val score = share(latin[i] + " " + latin.getOrElse(i + 1) { "" })
            // Ties go to the line that holds more of it on its own (not the line before it).
            val own = share(latin[i])
            if (best == null || score > best.second || score == best.second && own > bestOwn) { best = clean[i] to score; bestOwn = own }
        }
        return best
    }

    internal fun words(s: String): List<String> =
        s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.map(::fold)

    /** Spelling folded the way Hinglish varies: doubled vowels, w/v, z/j, ph/f, a trailing h. */
    private fun fold(w: String): String = w
        .replace("aa", "a").replace("ee", "i").replace("oo", "u").replace("ii", "i")
        .replace("ph", "f").replace('w', 'v').replace('z', 'j').replace("ae", "e").replace("ai", "e").replace("ay", "e")
        .replace(Regex("(.)\\1+"), "$1").removeSuffix("h")

    /** The same word, give or take a letter (for words long enough that this can't be a different word). */
    private fun same(a: String, b: String): Boolean {
        if (a == b) return true
        if (minOf(a.length, b.length) < 4 || kotlin.math.abs(a.length - b.length) > 1) return false
        // One edit apart.
        var i = 0; var j = 0; var edits = 0
        while (i < a.length && j < b.length) {
            if (a[i] == b[j]) { i++; j++; continue }
            if (++edits > 1) return false
            when { a.length > b.length -> i++; b.length > a.length -> j++; else -> { i++; j++ } }
        }
        return edits + (a.length - i) + (b.length - j) <= 1
    }
}
