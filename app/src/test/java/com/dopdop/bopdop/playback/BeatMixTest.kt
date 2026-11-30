package com.dopdop.bopdop.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BeatMixTest {
    /** Onsets of a beat at [bpm] starting [offsetMs] in, as the analyser's hops see them. */
    private fun clicks(bpm: Double, offsetMs: Double, seconds: Int): FloatArray {
        val hopMs = 256 * 1000.0 / 11_025
        val n = (seconds * 1000 / hopMs).toInt()
        val out = FloatArray(n)
        var t = offsetMs
        while (t < seconds * 1000) { out[(t / hopMs).toInt().coerceAtMost(n - 1)] = 1f; t += 60_000 / bpm }
        return out
    }

    @Test fun findsTempoAndFirstBeat() {
        val onset = clicks(128.0, 300.0, 30)
        val r = BeatMix.analyse(onset, FloatArray(onset.size) { 0.5f }, fromMs = 10_000)!!
        assertEquals(128.0, r.bpm, 1.5)
        // The first beat, within a hop or two, counted from where the stretch starts.
        assertTrue("first beat ${r.firstBeatMs}", kotlin.math.abs(r.firstBeatMs - 10_300) < 60 || kotlin.math.abs((r.firstBeatMs - 10_300) % r.beatMs) < 60)
    }

    @Test fun findsBeatOneFromTheKick() {
        val onset = clicks(120.0, 0.0, 30)
        // Kicks only on every fourth beat, starting at the third: beat one is the third beat.
        val bass = FloatArray(onset.size)
        val hopMs = 256 * 1000.0 / 11_025
        var t = 1_000.0
        while (t < 30_000) { bass[(t / hopMs).toInt()] = 1f; t += 2_000 }
        val r = BeatMix.analyse(onset, FloatArray(onset.size) { 0.5f }, fromMs = 0, bass = bass)!!
        assertTrue("downbeat ${r.downbeatMs}", kotlin.math.abs(r.downbeatMs - 1_000) < 60)
    }

    @Test fun planSwapsBassOnABarAndKeepsSingersApart() {
        val out = Rhythm(120.0, 0, 3.0, lastLoudMs = 200_000, downbeatMs = 0)
        val inc = Rhythm(124.0, 250, 3.0, lastLoudMs = 30_000, downbeatMs = 250)
        val p = BeatMix.planFrom(out, inc, 200_000, 20_000,
            outLyrics = listOf(com.dopdop.bopdop.data.model.LyricLine(180_000, "last line")),
            incLyrics = listOf(com.dopdop.bopdop.data.model.LyricLine(9_000, "first line")))
        // Incoming vocals at 9 s: the mix is over before they start.
        assertTrue("mix ${p.mixMs}", p.mixMs <= 9_000 - 250)
        // Starts on a bar line; the swap lands on a bar too.
        assertEquals(0L, p.outStartMs % 2_000)
        assertEquals(0L, p.swapMs % 2_000)
        assertTrue(p.beatMatched)
    }

    @Test fun nextBeatSnapsForward() {
        val r = Rhythm(120.0, 1_000, 3.0, 60_000)
        assertEquals(1_500, r.beatAtOrAfter(1_200))
        assertEquals(1_000, r.beatAtOrAfter(0))
    }
}
