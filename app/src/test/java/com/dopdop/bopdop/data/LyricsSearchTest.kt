package com.dopdop.bopdop.data

import com.dopdop.bopdop.data.lyrics.LyricsSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsSearchTest {
    private val naina = listOf(
        "Ishq bala hai sohniye",
        "Mere dil pe tu maar gayi ae raid marjaaniye",
        "Naina, naina",
    )

    @Test fun findsTheLineDespiteSpelling() {
        val (line, score) = LyricsSearch.bestLine(LyricsSearch.words("mere dil pe tu mar gai ae raid marjaniye"), naina)!!
        assertEquals("Mere dil pe tu maar gayi ae raid marjaaniye", line)
        assertTrue("score $score", score >= 0.85)
    }

    @Test fun linesRunTogether() {
        // The end of one line and the start of the next, typed as one.
        val lines = listOf("Is this the real life", "Is this just fantasy", "Caught in a landslide")
        val (line, score) = LyricsSearch.bestLine(LyricsSearch.words("is this the real life is this just fantasy"), lines)!!
        assertEquals("Is this the real life", line)
        assertEquals(1.0, score, 0.001)
    }

    @Test fun unrelatedLyricsScoreLow() {
        val (_, score) = LyricsSearch.bestLine(LyricsSearch.words("never gonna give you up"), naina)!!
        assertTrue("score $score", score < 0.6)
    }

    @Test fun onlyLongQueriesCount() {
        assertFalse(LyricsSearch.looksLikeLyrics("arijit singh"))
        assertTrue(LyricsSearch.looksLikeLyrics("tum hi ho ab tum hi ho"))
    }
}
