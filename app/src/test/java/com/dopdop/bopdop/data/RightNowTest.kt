package com.dopdop.bopdop.data

import com.dopdop.bopdop.data.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class RightNowTest {
    private fun t(id: String, artist: String = "Artist $id") = Track("yt:$id", "Song $id", artist, durationSec = 200)
    private fun at(day: Int, hour: Int) = LocalDateTime.of(2026, 11, day, hour, 0).toEpochSecond(ZoneOffset.UTC) * 1000

    @Test fun picksWhatYouPlayAtThisHour() {
        // Mornings: songs m1..m6 at 8 am. Nights: n1..n6 at 11 pm. Over two weeks of weekdays.
        val morning = (1..6).map { t("m$it") }; val night = (1..6).map { t("n$it") }
        val events = (2..13).flatMap { d -> morning.map { PlayEvent(it.id, at(d, 8)) } + night.map { PlayEvent(it.id, at(d, 23)) } }
        val s = StatsState(events = events, tracks = (morning + night).associateBy { it.id })
        // Monday 1 Dec 2026, 8:30 am.
        val now = LocalDateTime.of(2026, 12, 1, 8, 30).toEpochSecond(ZoneOffset.UTC) * 1000
        val p = SmartPlaylists.rightNow(s, LibraryState(), now, ZoneOffset.UTC)!!
        assertEquals(morning.map { it.id }.toSet(), p.tracks.map { it.id }.toSet())
        assertTrue(p.subtitle, p.subtitle.contains("morning"))
    }

    @Test fun skipsRecentRepeatsAndLimitsArtists() {
        val same = (1..6).map { t("a$it", artist = "One Artist") }
        val other = (1..4).map { t("b$it") }
        val now = LocalDateTime.of(2026, 12, 1, 20, 0).toEpochSecond(ZoneOffset.UTC) * 1000
        val events = (2..10).flatMap { d -> (same + other).map { PlayEvent(it.id, at(d, 20)) } } +
            PlayEvent("yt:b1", now - 3_600_000L) // played an hour ago: rests
        val s = StatsState(events = events, tracks = (same + other).associateBy { it.id })
        val ids = SmartPlaylists.rightNow(s, LibraryState(), now, ZoneOffset.UTC)!!.tracks.map { it.id }
        assertFalse("yt:b1" in ids)
        assertEquals(3, ids.count { it.startsWith("yt:a") })
    }

    @Test fun needsEnoughListening() {
        val s = StatsState(events = listOf(PlayEvent("yt:x", at(5, 9))), tracks = mapOf("yt:x" to t("x")))
        assertNull(SmartPlaylists.rightNow(s, LibraryState(), at(6, 9), ZoneOffset.UTC))
    }
}
