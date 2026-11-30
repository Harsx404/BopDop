package com.dopdop.bopdop.playback

import com.dopdop.bopdop.data.model.LyricLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BestPartTest {
    private fun l(s: Int, text: String) = LyricLine(s * 1000L, text)

    @Test fun chorusIsTheMostSungLineAndEachRoundCountsOnce() {
        val lines = listOf(
            l(10, "Verse one goes here"), l(30, "Tum hi ho, ab tum hi ho"), l(33, "Tum hi ho, ab tum hi ho"),
            l(60, "Second verse line"), l(90, "Tum hi ho, ab tum hi ho!"), l(150, "Tum hi ho ab tum hi ho"),
        )
        assertEquals(listOf(30_000L, 90_000L, 150_000L), BestPart.choruses(lines))
    }

    @Test fun noRepeatsMeansNoChorus() {
        assertTrue(BestPart.choruses(listOf(l(5, "only once here"), l(20, "and this one too"))).isEmpty())
    }
}
