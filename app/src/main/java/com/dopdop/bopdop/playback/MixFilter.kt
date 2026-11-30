package com.dopdop.bopdop.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Automix's DJ filter: a high-pass whose cutoff [cutoffHz] the mix moves. Around 220 Hz it takes the
 * bass out (the incoming song before the bass swap, the outgoing one after it); swept higher it thins
 * the outgoing song away. At 0 it does nothing: samples are copied through untouched, which is all it
 * ever does outside a mix. The cutoff glides (~80 ms), so a jump is never a click. 16-bit PCM only,
 * and it stands aside for bit-perfect output.
 */
@OptIn(UnstableApi::class)
class MixFilter : BaseAudioProcessor() {
    /** Target cutoff; 0 = off. Written from the mix, read on the audio thread. */
    @Volatile var cutoffHz = 0f

    private var rate = 44_100
    private var channels = 2
    private var current = 0f
    private var b0 = 1f; private var b1 = 0f; private var b2 = 0f; private var a1 = 0f; private var a2 = 0f
    /** Per channel: x[n-1], x[n-2], y[n-1], y[n-2]. */
    private var z = FloatArray(8)

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) return AudioFormat.NOT_SET
        rate = inputAudioFormat.sampleRate
        channels = inputAudioFormat.channelCount
        z = FloatArray(channels * 4)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val out = replaceOutputBuffer(bytes)
        val target = if (BitPerfect.bypassEffects) 0f else cutoffHz
        if (target < MIN_HZ && current < MIN_HZ) {
            current = 0f
            out.put(inputBuffer).flip()
            return
        }
        val frames = bytes / (2 * channels)
        // Glide toward the target, from just above "off" when starting so it fades in, not jumps.
        if (current < MIN_HZ) { current = MIN_HZ; z.fill(0f) }
        val k = 1 - exp(-frames / (0.08 * rate)).toFloat()
        current += ((if (target < MIN_HZ) MIN_HZ * 0.9f else target) - current) * k
        coefficients(current)
        val input = inputBuffer.order(ByteOrder.nativeOrder()).asShortBuffer()
        for (f in 0 until frames) for (c in 0 until channels) {
            val x = input.get(f * channels + c) / 32768f
            val o = c * 4
            val y = b0 * x + b1 * z[o] + b2 * z[o + 1] - a1 * z[o + 2] - a2 * z[o + 3]
            z[o + 1] = z[o]; z[o] = x; z[o + 3] = z[o + 2]; z[o + 2] = y
            out.putShort((y * 32767).toInt().coerceIn(-32768, 32767).toShort())
        }
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }

    /** RBJ cookbook high-pass, Q = 0.707. */
    private fun coefficients(hz: Float) {
        val w = 2 * PI * hz.coerceAtMost(rate * 0.45f) / rate
        val alpha = sin(w) / (2 * 0.7071)
        val cw = cos(w)
        val a0 = 1 + alpha
        b0 = ((1 + cw) / 2 / a0).toFloat(); b1 = (-(1 + cw) / a0).toFloat(); b2 = b0
        a1 = (-2 * cw / a0).toFloat(); a2 = ((1 - alpha) / a0).toFloat()
    }

    override fun onFlush() { z.fill(0f) }
    override fun onReset() { z.fill(0f); current = 0f; cutoffHz = 0f }

    companion object {
        /** Below this the filter is off. */
        const val MIN_HZ = 25f
        /** Where the bass is gone but the song still sounds whole. */
        const val BASS_CUT_HZ = 220f
        /** How thin the outgoing song is by the time it's gone. */
        const val DRAIN_HZ = 1_400f
    }
}
