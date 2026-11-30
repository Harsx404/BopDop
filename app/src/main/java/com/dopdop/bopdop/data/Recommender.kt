package com.dopdop.bopdop.data

import com.dopdop.bopdop.data.model.SongVersion
import com.dopdop.bopdop.data.model.Track

/**
 * Turns YouTube Music's radio for a song into Laya's up-next. YouTube's order is the
 * recommendation (it already follows the seed and, when you're signed in, your account), so it's
 * kept, and only cleaned up:
 *
 * - Out: songs marked "Not for me", the seed song in any version, songs you skipped twice lately,
 *   and songs from your last few plays (liked ones may come round again, just not right away).
 * - The same recording once, and the same artist never twice in a row when anything else is left.
 * - An artist you skip far more than you play sinks a few places; nothing is pushed up past
 *   YouTube's own picks, and nothing is added that YouTube didn't suggest.
 */
object Recommender {
    /** Plays that are too recent to come round again. */
    private const val RECENT = 15

    fun primaryArtist(t: Track) = SongVersion.artists(t.artist).firstOrNull().orEmpty()

    fun rank(seed: Track, pool: List<Track>, liked: List<Track>, history: List<Track>, taste: Taste = Taste.NONE, disliked: (Track) -> Boolean): List<Track> {
        val recent = history.take(RECENT)
        val likedSet = liked.map { it.id }.toHashSet()
        fun heardRecently(t: Track) = t.id !in likedSet && recent.any { SongVersion.sameSong(it, t) }
        fun skippedOut(t: Track) = t.id !in likedSet && taste.skips(t) >= Taste.SKIPS_TO_DROP
        val waiting = pool.asSequence()
            .filter { !disliked(it) && !SongVersion.sameSong(it, seed) && !heardRecently(it) && !skippedOut(it) }
            .distinctBy { SongVersion.recordingKey(it.title) + "|" + primaryArtist(it) }
            .toList()
            .let(taste::sinkSkipped)
            .toMutableList()
        val out = ArrayList<Track>(waiting.size)
        while (waiting.isNotEmpty()) {
            val last = out.lastOrNull()?.let(::primaryArtist).orEmpty()
            // YouTube's next pick, unless it's the same artist again and another is waiting.
            val i = waiting.indexOfFirst { last.isEmpty() || primaryArtist(it) != last }.takeIf { it >= 0 } ?: 0
            out += waiting.removeAt(i)
        }
        return out
    }
}

/**
 * What your own listening says, for nudging recommendations: how much you like each artist (plays
 * in the last three months, the last month counting double, plus likes, minus skips) and how often
 * you skipped each song lately. Built from on-phone history only.
 */
class Taste(private val artistScore: Map<String, Double>, private val songSkips: Map<String, Int>) {
    fun affinity(t: Track) = artistScore[Recommender.primaryArtist(t).lowercase()] ?: 0.0
    fun skips(t: Track) = songSkips[key(t)] ?: 0

    /** YouTube's order, except that an artist you skip far more than you play drops eight places. A stable sort. */
    fun sinkSkipped(tracks: List<Track>): List<Track> {
        if (artistScore.isEmpty()) return tracks
        return tracks.withIndex().sortedBy { (i, t) -> i + if (affinity(t) <= -3.0) 8.0 else 0.0 }.map { it.value }
    }

    companion object {
        const val SKIPS_TO_DROP = 2
        private const val DAY = 86_400_000L
        val NONE = Taste(emptyMap(), emptyMap())

        private fun key(t: Track) = SongVersion.recordingKey(t.title) + "|" + Recommender.primaryArtist(t).lowercase()

        fun from(stats: StatsState, liked: List<Track>, now: Long = System.currentTimeMillis()): Taste {
            val score = HashMap<String, Double>()
            fun add(t: Track?, w: Double) {
                val a = t?.let { Recommender.primaryArtist(it).lowercase() }?.takeIf { it.isNotEmpty() } ?: return
                score[a] = (score[a] ?: 0.0) + w
            }
            stats.events.forEach { e -> if (e.at >= now - 90 * DAY) add(stats.tracks[e.id], if (e.at >= now - 30 * DAY) 1.0 else 0.5) }
            liked.forEach { add(it, 3.0) }
            val songSkips = HashMap<String, Int>()
            stats.skips.forEach { e ->
                if (e.at < now - 60 * DAY) return@forEach
                val t = stats.tracks[e.id] ?: return@forEach
                add(t, -1.5)
                songSkips[key(t)] = (songSkips[key(t)] ?: 0) + 1
            }
            return Taste(score, songSkips)
        }
    }
}
