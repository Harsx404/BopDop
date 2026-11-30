package com.dopdop.bopdop.playback

import android.util.Log
import com.dopdop.bopdop.data.model.LyricLine
import com.dopdop.bopdop.data.model.Track
import com.dopdop.bopdop.data.net.TtlCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * A song's rhythm in one stretch of it: its tempo, where its beats fall (ms in the song), which of
 * them is beat one of a bar ([downbeatMs]), and where its sound actually ends (an outro often trails
 * off into silence long before the file does).
 */
data class Rhythm(
    val bpm: Double, val firstBeatMs: Long, val confidence: Double, val lastLoudMs: Long,
    val downbeatMs: Long = firstBeatMs,
    /** Loudness of each bar from [downbeatMs] on, for finding where the song's sections change. */
    val barEnergy: FloatArray = FloatArray(0),
    /** The stretch's musical key, when it has a clear one. */
    val key: MusicKey? = null,
) {
    /** Mean loudness of the [n] bars starting at bar line [ms] (negative [n]: the bars before it), or null outside what was heard. */
    fun energy(ms: Long, n: Int): Float? {
        val i = kotlin.math.round((ms - downbeatMs) / barMs).toInt()
        val range = if (n > 0) i until i + n else (i + n) until i
        if (range.first < 0 || range.last >= barEnergy.size) return null
        return range.map { barEnergy[it] }.average().toFloat()
    }
    val beatMs get() = 60_000.0 / bpm
    val barMs get() = beatMs * 4
    /** The beat at or after [ms]. */
    fun beatAtOrAfter(ms: Long): Long {
        val k = kotlin.math.ceil((ms - firstBeatMs) / beatMs).coerceAtLeast(0.0)
        return (firstBeatMs + k * beatMs).toLong()
    }
    /** The bar line (a downbeat) at or before [ms]. */
    fun barAtOrBefore(ms: Long): Long = (downbeatMs + kotlin.math.floor((ms - downbeatMs) / barMs) * barMs).toLong()
}

/** How one song runs into the next: where the old one starts mixing, where the new one comes in, how fast. */
data class MixPlan(
    /** ms in the outgoing song where the mix starts (on a bar line). */
    val outStartMs: Long,
    /** ms in the incoming song to start from (its first bar line). */
    val inStartMs: Long,
    val mixMs: Long,
    /** ms into the mix where the bass swaps from the outgoing song to the incoming one (on a bar). */
    val swapMs: Long,
    /** Outgoing bpm over incoming bpm (half/double time folded): the incoming song starts this much faster. */
    val tempoRatio: Float,
    val beatMatched: Boolean,
    /** The two keys clash: a short mix rather than a long blend. */
    val keysClash: Boolean = false,
)

/**
 * The beat side of Automix: reads a stretch of each song's audio (the outgoing song's last 45 s, the
 * incoming song's first 30 s), finds the tempo and beat grid from its onsets and where each bar starts
 * from its kick (low-end) accents, then plans a DJ-style transition:
 * - bar to bar: the mix starts on the outgoing song's bar line so it ends where its sound ends, and
 *   the new song comes in on its own first bar line;
 * - vocals apart: with synced lyrics, the mix is placed and sized so the outgoing singer is done by the
 *   bass swap and the incoming one hasn't started before the mix is over;
 * - one tempo: both songs follow a master tempo ramping from the old song's to the new one's (see
 *   [Crossfader]), so their beats stay locked all the way; within ±8 %, else bar-aligned only;
 * - a bass swap on the middle bar, the outgoing song then thinning away through a rising high-pass.
 * Nothing is kept but the result; songs it can't read get a plain crossfade.
 */
object BeatMix {
    private const val TAG = "Automix"
    private const val MIN_MIX = 6_000L
    private val rhythms = TtlCache<String, Rhythm>(6 * 3600_000L, 120)

    suspend fun plan(
        out: Track, outDurMs: Long, inc: Track, maxMixMs: Long,
        outLyrics: List<LyricLine> = emptyList(), incLyrics: List<LyricLine> = emptyList(),
    ): MixPlan? = withContext(Dispatchers.IO) {
        val a = rhythm(out, (outDurMs - 45_000).coerceAtLeast(0), 45_000) ?: return@withContext null
        val b = rhythm(inc, 0, 30_000) ?: return@withContext null
        planFrom(a, b, outDurMs, maxMixMs, outLyrics, incLyrics).also {
            Log.i(TAG, "plan: ${"%.1f".format(a.bpm)}→${"%.1f".format(b.bpm)} bpm, mix ${it.mixMs / 1000}s from ${it.outStartMs / 1000}s, " +
                "bass swap at ${it.swapMs / 1000}s, in at ${it.inStartMs}ms, " +
                (if (it.beatMatched) "beat-matched ×${"%.3f".format(it.tempoRatio)}" else "bar-aligned only") +
                ", keys ${a.key?.camelotName() ?: "?"}→${b.key?.camelotName() ?: "?"}" + if (it.keysClash) " (clash: quick mix)" else "")
        }
    }

    /** The plan itself, from both songs' rhythm (pure, for tests). */
    internal fun planFrom(
        a: Rhythm, b: Rhythm, outDurMs: Long, maxMixMs: Long,
        outLyrics: List<LyricLine>, incLyrics: List<LyricLine>,
    ): MixPlan {
        val end = minOf(a.lastLoudMs, outDurMs)
        val inStart = b.downbeatMs.coerceAtLeast(0)
        // Keys that clash sound sour layered over each other: a quick 8-beat mix instead of a long blend.
        val ka = a.key; val kb = b.key
        val clash = ka != null && kb != null && ka.strength > 0.6 && kb.strength > 0.6 && !ka.mixesWith(kb)
        val minMix = if (clash) 4_000L else MIN_MIX
        // 16 beats of the outgoing song (a phrase), 8 when the keys clash, within what the user set and 6–20 s.
        var mix = (a.beatMs * (if (clash) 8 else 16)).toLong().coerceIn(minMix, minOf(20_000, maxMixMs.coerceAtLeast(minMix)))
        // The incoming singer shouldn't start while the old song is still in the mix.
        incLyrics.firstOrNull { it.timeMs > inStart + 1_000 && it.text.isNotBlank() }
            ?.let { mix = minOf(mix, it.timeMs - inStart).coerceAtLeast(minMix) }
        // The outgoing singer should be done by the bass swap (half way): mix later and shorter if not.
        lastSungMs(outLyrics, end)?.let { sungTo -> if (sungTo > end - mix / 2) mix = (2 * (end - sungTo)).coerceIn(minMix, mix) }
        val outStart = phraseStart(a, end - mix).coerceIn(0, (outDurMs - 4_000).coerceAtLeast(0))
        // The bass swaps on the bar line nearest the middle of the mix.
        val bars = (mix / a.barMs).toInt()
        val swap = if (bars >= 2) ((bars / 2) * a.barMs).toLong() else mix / 2
        // Tempo: the incoming song's beat matched to the outgoing one (half or double time counts).
        var ratio = a.bpm / b.bpm
        if (ratio > 1.5) ratio /= 2 else if (ratio < 0.67) ratio *= 2
        val sure = a.confidence > 1.5 && b.confidence > 1.5
        val matched = sure && ratio in 0.92..1.08
        return MixPlan(outStart, inStart, mix, swap, if (matched) ratio.toFloat() else 1f, matched, clash)
    }

    /**
     * Where to start mixing out, near [ideal]: a DJ mixes where the song changes section (the
     * chorus ending, the outro starting), so of the bar lines from four bars before [ideal] to one
     * after, the one where the loudness of the four bars either side differs most wins; each bar away
     * from [ideal] costs a little. Without enough bars heard, the bar line at or before [ideal].
     */
    internal fun phraseStart(a: Rhythm, ideal: Long): Long {
        val base = a.barAtOrBefore(ideal)
        var best = base; var bestScore = Double.NEGATIVE_INFINITY
        for (k in -4..1) {
            val at = (base + k * a.barMs).toLong()
            val before = a.energy(at, -4) ?: continue
            val after = a.energy(at, 4) ?: continue
            val change = kotlin.math.abs(before - after) / maxOf(before, after, 1e-4f)
            val score = change - 0.06 * kotlin.math.abs(k)
            if (score > bestScore) { bestScore = score; best = at }
        }
        return best
    }

    /** When the last line sung before [endMs] is over: the next line, or 4 s after it starts. */
    private fun lastSungMs(lines: List<LyricLine>, endMs: Long): Long? {
        val i = lines.indexOfLast { it.timeMs < endMs && it.text.isNotBlank() }
        if (i < 0) return null
        return minOf(lines[i].timeMs + 4_000, lines.getOrNull(i + 1)?.timeMs ?: Long.MAX_VALUE)
    }

    /** The rhythm of [t] from [fromMs] for [lenMs], or null if its audio can't be read. */
    private fun rhythm(t: Track, fromMs: Long, lenMs: Long): Rhythm? = rhythms.get("${t.id}@$fromMs") ?: runCatching {
        val f = envelope(t, fromMs, lenMs) ?: return null
        analyse(f.onset, f.loud, fromMs, f.bass)?.copy(key = MusicKey.of(f.chroma))?.also { rhythms.put("${t.id}@$fromMs", it) }
    }.onFailure { Log.w(TAG, "couldn't read ${t.title}: ${it.message}") }.getOrNull()

    /** The envelope of [lenMs] of [t] from [fromMs], from the stream it plays from. */
    private fun envelope(t: Track, fromMs: Long, lenMs: Long): AudioEnvelope? {
        if (t.source == com.dopdop.bopdop.data.model.Source.LOCAL) return null
        val s = StreamResolver.resolve(StreamResolver.playUri(t))
        return AudioEnvelope.read(s.url, s.userAgent, fromMs, lenMs)
    }

    /**
     * Tempo by autocorrelation of the onsets (60–200 bpm, leaning to 120), then the beat phase that fits
     * best, then which beat of four is beat one: the one the low end ([bass]) hits hardest on average.
     */
    internal fun analyse(onset: FloatArray, loud: FloatArray, fromMs: Long, bass: FloatArray? = null): Rhythm? {
        val hopMs = AudioEnvelope.HOP_MS
        val mean = onset.average().toFloat()
        val o = FloatArray(onset.size) { onset[it] - mean }
        val minLag = (60_000.0 / 200 / hopMs).toInt(); val maxLag = (60_000.0 / 60 / hopMs).toInt()
        if (o.size < maxLag * 4) return null
        val ac = DoubleArray(maxLag + 1)
        for (lag in minLag..maxLag) { var s = 0.0; for (i in 0 until o.size - lag) s += o[i] * o[i + lag]; ac[lag] = s / (o.size - lag) }
        val weighted = (minLag..maxLag).map { lag ->
            val bpm = 60_000.0 / (lag * hopMs)
            lag to ac[lag] * exp(-0.5 * (ln(bpm / 120.0) / 0.45).let { it * it })
        }
        val (best, score) = weighted.maxBy { it.second }
        val acMean = (minLag..maxLag).map { abs(ac[it]) }.average()
        // Parabolic peak for a finer tempo.
        val y0 = ac.getOrElse(best - 1) { ac[best] }; val y1 = ac[best]; val y2 = ac.getOrElse(best + 1) { ac[best] }
        val denom = y0 - 2 * y1 + y2
        val period = best + if (denom != 0.0) (0.5 * (y0 - y2) / denom).coerceIn(-0.5, 0.5) else 0.0
        val bpm = 60_000.0 / (period * hopMs)
        // Phase: the offset whose beat train lands on the most onset.
        // Quarter-hop steps, each beat rounded to its nearest hop (a fractional period drifts otherwise).
        var bestPhase = 0.0; var bestSum = -1.0
        var ph = 0.0
        while (ph < period) {
            var s = 0.0; var k = 0
            while (true) { val idx = kotlin.math.round(ph + k * period).toInt(); if (idx >= onset.size) break; s += onset[idx]; k++ }
            if (s > bestSum) { bestSum = s; bestPhase = ph }
            ph += 0.25
        }
        // Beat one: of the four beat positions in a bar, the one with the strongest kicks (onsets break ties).
        val accent = DoubleArray(4)
        var k = 0
        while (true) {
            val idx = kotlin.math.round(bestPhase + k * period).toInt()
            if (idx >= onset.size) break
            accent[k % 4] += (bass?.get(idx) ?: 0f) + 0.25 * onset[idx]
            k++
        }
        val one = accent.indices.maxBy { accent[it] }
        // Where the sound ends: the last hop above a quarter of the stretch's typical loudness.
        val typical = loud.sorted()[loud.size / 2]
        val lastLoud = loud.indexOfLast { it > typical * 0.25f }.coerceAtLeast(0)
        val firstBeat = fromMs + (bestPhase * hopMs).toLong()
        // Loudness per bar from the first downbeat: where the song's sections change.
        val downbeatHop = bestPhase + one * period
        val barHops = period * 4
        val barCount = ((loud.size - downbeatHop) / barHops).toInt().coerceAtLeast(0)
        val barEnergy = FloatArray(barCount) { i ->
            val from = (downbeatHop + i * barHops).toInt(); val to = minOf((downbeatHop + (i + 1) * barHops).toInt(), loud.size)
            if (to > from) (from until to).map { loud[it] }.average().toFloat() else 0f
        }
        return Rhythm(bpm, firstBeat, if (acMean > 0) score / acMean else 0.0, fromMs + (lastLoud * hopMs).toLong(),
            downbeatMs = firstBeat + (one * period * hopMs).toLong(), barEnergy = barEnergy)
    }
}
