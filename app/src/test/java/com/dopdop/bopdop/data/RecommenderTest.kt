package com.dopdop.bopdop.data

import com.dopdop.bopdop.data.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommenderTest {
    private fun t(id: String, title: String, artist: String) = Track("yt:$id", title, artist, durationSec = 200)

    private val seed = t("s", "Kesariya", "Arijit Singh")

    @Test fun dropsSeedVersionsDislikedAndRecentlyHeard() {
        val pool = listOf(
            t("1", "Kesariya (Lofi Flip)", "Arijit Singh"), t("2", "Tum Hi Ho", "Arijit Singh"),
            t("3", "Apna Bana Le", "Arijit Singh"), t("4", "Bad Song", "Someone"), t("5", "Raataan Lambiyan", "Jubin Nautiyal"),
        )
        val out = Recommender.rank(seed, pool, liked = emptyList(), history = listOf(t("h", "Tum Hi Ho", "Arijit Singh")), disliked = { it.title == "Bad Song" })
        val titles = out.map { it.title }
        assertFalse("Kesariya (Lofi Flip)" in titles)
        assertFalse("Tum Hi Ho" in titles)
        assertFalse("Bad Song" in titles)
        assertTrue("Apna Bana Le" in titles && "Raataan Lambiyan" in titles)
    }

    @Test fun keepsYouTubesOrderAndOnlyBreaksUpTheSameArtistTwiceInARow() {
        val pool = listOf(t("1", "One", "A"), t("2", "Two", "A"), t("3", "Three", "B"), t("4", "Four", "C"), t("5", "Five", "D"))
        val out = Recommender.rank(seed, pool, emptyList(), emptyList()) { false }.map { it.title }
        assertEquals(listOf("One", "Three", "Two", "Four", "Five"), out)
    }

    @Test fun addsNothingYouTubeDidNotSuggest() {
        val pool = (1..12).map { t("p$it", "New $it", listOf("Arijit Singh", "Pritam", "Shreya Ghoshal", "KK")[it % 4]) }
        val liked = listOf(t("l1", "Channa Mereya", "Arijit Singh"))
        val out = Recommender.rank(seed, pool, liked, emptyList()) { false }
        assertEquals(pool.toSet(), out.toSet())
    }

    @Test fun onlyTheLastFewPlaysAreHeldBack() {
        val history = (1..30).map { t("h$it", "Heard $it", "H$it") }
        val pool = listOf(t("a", "Heard 3", "H3"), t("b", "Heard 25", "H25"))
        val out = Recommender.rank(seed, pool, emptyList(), history) { false }.map { it.title }
        assertEquals(listOf("Heard 25"), out)
    }

    @Test fun dropsSongsSkippedTwiceUnlessLiked() {
        val now = 1_000_000_000_000L
        val skipped = t("k", "Skipped Twice", "Artist K")
        val likedSkip = t("lk", "Liked But Skipped", "Artist L")
        val stats = StatsState(
            skips = listOf(PlayEvent(skipped.id, now - 1000), PlayEvent(skipped.id, now - 2000), PlayEvent(likedSkip.id, now - 1000), PlayEvent(likedSkip.id, now - 2000)),
            tracks = mapOf(skipped.id to skipped, likedSkip.id to likedSkip),
        )
        val pool = listOf(skipped, likedSkip, t("ok", "Fine Song", "Artist M"))
        val out = Recommender.rank(seed, pool, listOf(likedSkip), emptyList(), Taste.from(stats, listOf(likedSkip), now)) { false }.map { it.title }
        assertFalse("Skipped Twice" in out)
        assertTrue("Liked But Skipped" in out && "Fine Song" in out)
    }

    @Test fun skippedArtistsSinkButFavouritesAreNotPushedPastYouTube() {
        val now = 1_000_000_000_000L
        val fav = t("f0", "Old Fav", "Fav Artist")
        val meh = t("m0", "Meh", "Skipped Artist")
        val stats = StatsState(
            events = (1..12).map { PlayEvent(fav.id, now - it * 3_600_000L) },
            skips = (1..4).map { PlayEvent(meh.id, now - it * 3_600_000L) },
            tracks = mapOf(fav.id to fav, meh.id to meh),
        )
        val pool = listOf(t("x1", "Skipped Artist Song", "Skipped Artist")) + (1..8).map { t("n$it", "Neutral $it", "Neutral $it") } +
            listOf(t("x2", "Fav Artist New", "Fav Artist"))
        val out = Recommender.rank(seed, pool, emptyList(), emptyList(), Taste.from(stats, emptyList(), now)) { false }.map { it.title }
        assertEquals(9, out.indexOf("Fav Artist New"))
        assertTrue(out.indexOf("Skipped Artist Song") > 2)
    }
}
