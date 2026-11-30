package com.dopdop.bopdop.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class SmartMixTest {
    /** Chroma weighted on the given notes (0 = C). */
    private fun chromaOf(vararg notes: Int) = FloatArray(12) { if (it in notes) 1f else 0.05f }

    @Test fun readsMajorAndMinorKeys() {
        // C major scale with the tonic triad stressed.
        val c = MusicKey.of(FloatArray(12) { when (it) { 0, 4, 7 -> 2f; 2, 5, 9, 11 -> 1f; else -> 0.05f } })!!
        assertEquals(0, c.tonic); assertFalse(c.minor)
        // A minor: A C E stressed over the same notes.
        val am = MusicKey.of(FloatArray(12) { when (it) { 9, 0, 4 -> 2f; 2, 5, 7, 11 -> 1f; else -> 0.05f } })!!
        assertEquals(9, am.tonic); assertTrue(am.minor)
    }

    @Test fun camelotWheel() {
        assertEquals("8B", MusicKey(0, false, 1.0).camelotName())   // C major
        assertEquals("9B", MusicKey(7, false, 1.0).camelotName())   // G major
        assertEquals("8A", MusicKey(9, true, 1.0).camelotName())    // A minor
        val c = MusicKey(0, false, 1.0)
        assertTrue(c.mixesWith(MusicKey(7, false, 1.0)))   // a fifth up
        assertTrue(c.mixesWith(MusicKey(5, false, 1.0)))   // a fifth down
        assertTrue(c.mixesWith(MusicKey(9, true, 1.0)))    // relative minor
        assertFalse(c.mixesWith(MusicKey(6, false, 1.0)))  // F# major: as far as it gets
    }

    @Test fun chromaHearsAnAChord() {
        // One second of an A minor chord (A3, C4, E4) at the analysis rate.
        val rate = AudioEnvelope.RATE
        val n = rate * 2
        val mono = FloatArray(n) { i -> val t = i.toDouble() / rate; (sin(2 * PI * 220.0 * t) + sin(2 * PI * 261.63 * t) + sin(2 * PI * 329.63 * t)).toFloat() * 0.2f }
        val ch = AudioEnvelope.chroma(mono, n)
        val top = ch.indices.sortedByDescending { ch[it] }.take(3).toSet()
        assertEquals(setOf(9, 0, 4), top)
    }

    @Test fun mixStartsWhereTheSectionChanges() {
        // 120 bpm (2 s bars) from 0; loud for 12 bars, then a quiet outro.
        val bars = FloatArray(20) { if (it < 12) 1f else 0.3f }
        val r = Rhythm(120.0, 0, 3.0, lastLoudMs = 40_000, downbeatMs = 0, barEnergy = bars)
        // Asked for bar 13 (26 s); the section changes at bar 12 (24 s).
        assertEquals(24_000L, BeatMix.phraseStart(r, 26_000))
    }

    @Test fun clashingKeysGetAQuickMix() {
        val a = Rhythm(120.0, 0, 3.0, lastLoudMs = 200_000, downbeatMs = 0, key = MusicKey(0, false, 0.8))
        val b = Rhythm(120.0, 0, 3.0, lastLoudMs = 30_000, downbeatMs = 0, key = MusicKey(6, false, 0.8))
        val p = BeatMix.planFrom(a, b, 200_000, 20_000, emptyList(), emptyList())
        assertTrue(p.keysClash)
        assertTrue("mix ${p.mixMs}", p.mixMs <= 4_000)
        val q = BeatMix.planFrom(a, b.copy(key = MusicKey(7, false, 0.8)), 200_000, 20_000, emptyList(), emptyList())
        assertFalse(q.keysClash)
        assertEquals(8_000L, q.mixMs)
    }
}
