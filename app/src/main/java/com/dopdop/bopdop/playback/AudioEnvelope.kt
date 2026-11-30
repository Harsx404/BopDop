package com.dopdop.bopdop.playback

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * A stretch of a song's audio boiled down to what rhythm and matching need, one value per hop
 * ([HOP] samples at [RATE], about 23 ms): how sharply the sound rises (onsets), how loud it is, and
 * how sharply the low end rises (kicks). Automix reads tempo and bars from it; video sync lines two
 * recordings up by it.
 */
class AudioEnvelope(val onset: FloatArray, val loud: FloatArray, val bass: FloatArray, val chroma: FloatArray = FloatArray(12)) {
    companion object {
        const val RATE = 11_025
        const val HOP = 256
        const val HOP_MS = HOP * 1000.0 / RATE

        /**
         * Decodes [lenMs] of [url] from [fromMs] (network or file, any codec the phone has) into an
         * envelope. Null when there's too little audio to say anything (under 8 s).
         */
        fun read(url: String, userAgent: String?, fromMs: Long, lenMs: Long): AudioEnvelope? {
            val ex = MediaExtractor()
            try {
                ex.setDataSource(url, userAgent?.let { mapOf("User-Agent" to it) } ?: emptyMap())
                val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
                ex.selectTrack(track)
                val fmt = ex.getTrackFormat(track)
                val dec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
                try {
                    dec.configure(fmt, null, null, 0); dec.start()
                    ex.seekTo(fromMs * 1000, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                    val ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    val step = max(1, fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) / RATE)
                    val mono = FloatArray(((lenMs / 1000.0) * RATE).toInt() + RATE)
                    var n = 0
                    val info = MediaCodec.BufferInfo()
                    var eos = false
                    val endUs = (fromMs + lenMs) * 1000
                    var acc = 0f; var accN = 0
                    while (n < mono.size - 1) {
                        if (!eos) {
                            val i = dec.dequeueInputBuffer(10_000)
                            if (i >= 0) {
                                val size = ex.readSampleData(dec.getInputBuffer(i)!!, 0)
                                if (size < 0 || ex.sampleTime > endUs) { dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); eos = true }
                                else { dec.queueInputBuffer(i, 0, size, ex.sampleTime, 0); ex.advance() }
                            }
                        }
                        val o = dec.dequeueOutputBuffer(info, 10_000)
                        if (o >= 0) {
                            val pcm = dec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
                            if (info.presentationTimeUs >= fromMs * 1000) while (pcm.hasRemaining() && n < mono.size - 1) {
                                var sum = 0f
                                repeat(ch) { if (pcm.hasRemaining()) sum += pcm.get() / 32768f }
                                acc += sum / ch; accN++
                                if (accN == step) { mono[n++] = acc / step; acc = 0f; accN = 0 }
                            }
                            dec.releaseOutputBuffer(o, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                        } else if (eos && o == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    }
                    if (n < RATE * 8) return null
                    return of(mono, n)
                } finally { runCatching { dec.stop() }; dec.release() }
            } finally { ex.release() }
        }

        /** The envelope of [n] mono samples at [RATE]. */
        internal fun of(mono: FloatArray, n: Int): AudioEnvelope {
            // Energy per hop of the high-passed signal (beats are mostly attacks), then its rise (onsets).
            // The low end (one-pole low-pass, ~150 Hz) carries the kick.
            val hops = n / HOP
            val energy = FloatArray(hops); val loud = FloatArray(hops); val low = FloatArray(hops)
            var prev = 0f; var lp = 0f
            val lpK = 1f - exp(-2 * Math.PI * 150 / RATE).toFloat()
            for (h in 0 until hops) {
                var e = 0f; var l = 0f; var b = 0f
                for (k in h * HOP until (h + 1) * HOP) {
                    val x = mono[k]; val hp = x - prev; prev = x; e += hp * hp; l += x * x
                    lp += (x - lp) * lpK; b += lp * lp
                }
                energy[h] = ln(1f + 100f * e); loud[h] = sqrt(l / HOP); low[h] = ln(1f + 100f * b)
            }
            fun rise(v: FloatArray) = FloatArray(hops) { h -> if (h == 0) 0f else max(0f, v[h] - v[h - 1]) }
            return AudioEnvelope(rise(energy), loud, rise(low), chroma(mono, n))
        }

        private const val FFT = 4096

        /**
         * How much of each of the 12 notes (C, C#, … B) the stretch holds, whatever the octave: an FFT
         * every ~370 ms from 80 Hz to 2 kHz (where melody and chords live), each frame weighed equally.
         */
        internal fun chroma(mono: FloatArray, n: Int): FloatArray {
            val out = FloatArray(12)
            if (n < FFT) return out
            // Which note each FFT bin belongs to (or -1 outside the range), worked out once.
            val note = IntArray(FFT / 2) { b ->
                val hz = b * RATE.toDouble() / FFT
                if (hz < 80 || hz > 2000) -1 else (Math.round(12 * kotlin.math.log2(hz / 440.0)).toInt() + 9 + 1200) % 12
            }
            val window = FloatArray(FFT) { (0.5 - 0.5 * kotlin.math.cos(2 * Math.PI * it / (FFT - 1))).toFloat() }
            val re = FloatArray(FFT); val im = FloatArray(FFT); val frame = FloatArray(12)
            var start = 0
            while (start + FFT <= n) {
                for (i in 0 until FFT) { re[i] = mono[start + i] * window[i]; im[i] = 0f }
                fft(re, im)
                frame.fill(0f)
                for (b in 1 until FFT / 2) { val k = note[b]; if (k >= 0) frame[k] += re[b] * re[b] + im[b] * im[b] }
                val sum = frame.sum()
                if (sum > 1e-6f) for (k in 0 until 12) out[k] += frame[k] / sum
                start += FFT
            }
            return out
        }

        /** In-place radix-2 FFT. */
        private fun fft(re: FloatArray, im: FloatArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
                j = j xor bit
                if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
            }
            var len = 2
            while (len <= n) {
                val ang = -2 * Math.PI / len
                val wr = kotlin.math.cos(ang).toFloat(); val wi = kotlin.math.sin(ang).toFloat()
                var i = 0
                while (i < n) {
                    var cr = 1f; var ci = 0f
                    for (k in 0 until len / 2) {
                        val a = i + k; val b = a + len / 2
                        val tr = re[b] * cr - im[b] * ci; val ti = re[b] * ci + im[b] * cr
                        re[b] = re[a] - tr; im[b] = im[a] - ti; re[a] += tr; im[a] += ti
                        val ncr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = ncr
                    }
                    i += len
                }
                len = len shl 1
            }
        }
    }
}

/**
 * A musical key: [tonic] 0 = C … 11 = B, [minor] or major, and how clearly the music says so
 * ([strength], the correlation with the key's profile, about 0.5 and up for a clear key).
 */
data class MusicKey(val tonic: Int, val minor: Boolean, val strength: Double) {
    /** The Camelot wheel number (1–12): keys a step apart on the wheel mix without clashing. */
    val camelot: Int get() = if (minor) ((tonic * 7) % 12 + 4) % 12 + 1 else ((tonic * 7) % 12 + 7) % 12 + 1

    /** "8B", "5A": the Camelot name, for logs. */
    fun camelotName() = "$camelot${if (minor) "A" else "B"}"

    /** Same key, its relative major/minor, or one step round the wheel: these blend cleanly. */
    fun mixesWith(o: MusicKey): Boolean {
        if (camelot == o.camelot) return true
        val step = (camelot - o.camelot + 12) % 12
        return minor == o.minor && (step == 1 || step == 11)
    }

    companion object {
        // Krumhansl–Kessler key profiles: how much each scale step sounds "at home" in the key.
        private val MAJOR = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
        private val MINOR = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)

        /** The key that fits [chroma] best of all 24, or null when there's no tonal content. */
        fun of(chroma: FloatArray): MusicKey? {
            if (chroma.sum() <= 0f) return null
            var best: MusicKey? = null
            for (minor in listOf(false, true)) for (tonic in 0 until 12) {
                val p = if (minor) MINOR else MAJOR
                val r = pearson(DoubleArray(12) { chroma[(it + tonic) % 12].toDouble() }, p)
                if (best == null || r > best.strength) best = MusicKey(tonic, minor, r)
            }
            return best
        }

        private fun pearson(a: DoubleArray, b: DoubleArray): Double {
            val ma = a.average(); val mb = b.average()
            var num = 0.0; var da = 0.0; var db = 0.0
            for (i in a.indices) { val x = a[i] - ma; val y = b[i] - mb; num += x * y; da += x * x; db += y * y }
            return if (da == 0.0 || db == 0.0) 0.0 else num / sqrt(da * db)
        }
    }
}
