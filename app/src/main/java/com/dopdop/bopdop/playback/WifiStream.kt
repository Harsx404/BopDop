@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.dopdop.bopdop.playback

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.net.wifi.WifiManager
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** What Wi-Fi streaming is doing now, for the Listen Together screen. */
data class WifiStreamState(
    /** "off", "host" (sending) or "guest" (looking for / hearing the host). */
    val role: String = "off",
    /** Host: phones listening over Wi-Fi now. */
    val listeners: Int = 0,
    /** Guest: true while the host's sound is playing here. */
    val connected: Boolean = false,
    /** Guest: the song the host is playing, from the stream itself. */
    val nowPlaying: String = "",
)

/**
 * Listen Together over Wi-Fi: on the same network the host sends its live sound to guests, so guests
 * download nothing at all. Nothing is stored: the host taps its own output as it plays (after the
 * equalizer and levelling), compresses it on the fly (AAC, about 128 kbps) and sends it over the local
 * network; guests play it as it arrives.
 *
 * - Finding each other: the host announces itself on the network (UDP broadcast, port [BEACON]) with a
 *   short hash of the room code; guests in that room connect. No address to type.
 * - Private: the room code is the key. Every packet is sealed with AES-GCM under a key made from it, so
 *   only room members can hear, and nothing leaves the local network.
 * - Live: about 150 ms of buffer; a guest who falls behind drops a little to catch up.
 *
 * Designed after the WiFi Audio Streaming app's approach (live capture, beacon discovery, room key),
 * written for Laya; none of its code is used.
 */
object WifiStream {
    private const val TAG = "WifiStream"
    private const val BEACON = 47901
    private const val SAMPLE_BITRATE = 128_000
    private const val T_CONFIG: Byte = 1
    private const val T_AUDIO: Byte = 2
    private const val T_META: Byte = 3
    private const val T_HELLO: Byte = 9

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(WifiStreamState())
    val state: StateFlow<WifiStreamState> = _state.asStateFlow()

    /** True while this phone is a guest hearing the host: the room shouldn't start its own copy. */
    val receiving: Boolean get() = _state.value.connected

    private var app: Context? = null
    private var roomCode = ""
    private var jobs = listOf<Job>()
    private var multicast: WifiManager.MulticastLock? = null

    fun init(context: Context) { app = context.applicationContext }

    /** Host: start sending for the room [code]. */
    fun host(code: String) {
        if (_state.value.role == "host" && roomCode == code) return
        stop(); roomCode = code
        _state.value = WifiStreamState(role = "host")
        jobs = listOf(scope.launch { serve() }, scope.launch { announce() })
        Log.i(TAG, "hosting on Wi-Fi")
    }

    /** Guest: look for the host of room [code] on this Wi-Fi, and play its sound when found. */
    fun listen(code: String) {
        if (_state.value.role == "guest" && roomCode == code) return
        stop(); roomCode = code
        _state.value = WifiStreamState(role = "guest")
        jobs = listOf(scope.launch { findAndPlay() })
        Log.i(TAG, "looking for the host on Wi-Fi")
    }

    fun stop() {
        jobs.forEach { it.cancel() }; jobs = emptyList()
        clients.forEach { runCatching { it.socket.close() } }; clients.clear()
        server?.let { runCatching { it.close() } }; server = null
        encoder?.let { runCatching { it.stop(); it.release() } }; encoder = null
        multicast?.let { runCatching { it.release() } }; multicast = null
        pcm.clear()
        val wasReceiving = receiving
        _state.value = WifiStreamState()
        if (wasReceiving) onGuestLost?.invoke()
    }

    /** Set by Listen Together: the guest stopped hearing the host, so it should play its own copy again. */
    var onGuestLost: (() -> Unit)? = null

    // --- crypto ----------------------------------------------------------------------------------

    private fun key(): SecretKeySpec =
        SecretKeySpec(MessageDigest.getInstance("SHA-256").digest("laya-wifi-together:$roomCode".toByteArray()), "AES")
    private fun roomTag(): String = MessageDigest.getInstance("SHA-256").digest("laya-room:$roomCode".toByteArray())
        .take(6).joinToString("") { "%02x".format(it) }
    private val random = SecureRandom()

    private fun seal(type: Byte, payload: ByteArray): ByteArray {
        val nonce = ByteArray(12).also(random::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(), GCMParameterSpec(128, nonce)) }
        return nonce + c.doFinal(byteArrayOf(type) + payload)
    }

    private fun open(packet: ByteArray): Pair<Byte, ByteArray>? = runCatching {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, packet, 0, 12)) }
        val plain = c.doFinal(packet, 12, packet.size - 12)
        plain[0] to plain.copyOfRange(1, plain.size)
    }.getOrNull()

    // --- host ------------------------------------------------------------------------------------

    private class Client(val socket: Socket, val out: DataOutputStream)
    private val clients = CopyOnWriteArrayList<Client>()
    private var server: ServerSocket? = null
    private var encoder: MediaCodec? = null
    private var config: ByteArray? = null
    private var format: Pair<Int, Int>? = null
    private var meta = ""
    private val pcm = ArrayBlockingQueue<ByteArray>(64)

    /** Called from the audio output with 16-bit PCM as it plays; cheap when nobody is listening. */
    internal fun onPcm(sampleRate: Int, channels: Int, data: ByteBuffer) {
        if (_state.value.role != "host" || clients.isEmpty()) return
        val f = sampleRate to channels
        if (format != f) { format = f; scope.launch { restartEncoder(f) } }
        val bytes = ByteArray(data.remaining()); data.duplicate().get(bytes)
        // Never hold up playback: if the encoder is behind, the oldest block goes.
        if (!pcm.offer(bytes)) { pcm.poll(); pcm.offer(bytes) }
    }

    /** The host's song changed: guests see what's playing. */
    fun nowPlaying(title: String) {
        meta = title
        if (_state.value.role == "host") broadcast(T_META, title.toByteArray())
    }

    private suspend fun serve() {
        val s = ServerSocket(0).also { server = it }
        while (scope.isActive && !s.isClosed) {
            val sock = runCatching { s.accept() }.getOrNull() ?: break
            scope.launch { admit(sock) }
        }
    }

    private fun admit(sock: Socket) = runCatching {
        sock.tcpNoDelay = true
        sock.soTimeout = 5_000
        val input = DataInputStream(sock.getInputStream())
        // The guest proves it knows the room code: its hello must open under the room key.
        val hello = ByteArray(input.readInt().coerceIn(0, 4096)).also { input.readFully(it) }
        if (open(hello)?.first != T_HELLO) { sock.close(); return@runCatching }
        sock.soTimeout = 0
        val c = Client(sock, DataOutputStream(sock.getOutputStream().buffered()))
        clients += c
        _state.update { it.copy(listeners = clients.size) }
        config?.let { send(c, T_CONFIG, it) }
        if (meta.isNotEmpty()) send(c, T_META, meta.toByteArray())
        Log.i(TAG, "a guest joined over Wi-Fi (${clients.size})")
    }.onFailure { runCatching { sock.close() } }

    private fun send(c: Client, type: Byte, payload: ByteArray) {
        val p = seal(type, payload)
        runCatching { synchronized(c) { c.out.writeInt(p.size); c.out.write(p); c.out.flush() } }.onFailure {
            clients.remove(c); runCatching { c.socket.close() }
            _state.update { s -> s.copy(listeners = clients.size) }
        }
    }

    private fun broadcast(type: Byte, payload: ByteArray) = clients.forEach { send(it, type, payload) }

    private fun restartEncoder(f: Pair<Int, Int>) {
        encoder?.let { runCatching { it.stop(); it.release() } }
        val (rate, ch) = f
        val mf = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, ch).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, SAMPLE_BITRATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
        }
        val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply { configure(mf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); start() }
        encoder = enc
        scope.launch { pump(enc, rate, ch) }
    }

    /** Feeds PCM into the encoder and sends what comes out. */
    private suspend fun pump(enc: MediaCodec, rate: Int, ch: Int) {
        val info = MediaCodec.BufferInfo()
        var pts = 0L
        while (scope.isActive && encoder === enc) {
            val block = pcm.poll() ?: run { delay(5); null }
            if (block != null) runCatching {
                val i = enc.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    val b = enc.getInputBuffer(i)!!; b.clear()
                    val n = minOf(block.size, b.remaining()); b.put(block, 0, n)
                    enc.queueInputBuffer(i, 0, n, pts, 0)
                    pts += n * 1_000_000L / (rate * ch * 2)
                }
            }
            while (true) {
                val o = runCatching { enc.dequeueOutputBuffer(info, 0) }.getOrDefault(-1)
                if (o < 0) break
                val ob = enc.getOutputBuffer(o)!!
                val bytes = ByteArray(info.size); ob.position(info.offset); ob.get(bytes)
                enc.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                    // Config: sample rate, channels and the decoder's setup bytes, for anyone who joins.
                    config = ByteBuffer.allocate(8 + bytes.size).putInt(rate).putInt(ch).put(bytes).array()
                    broadcast(T_CONFIG, config!!)
                } else broadcast(T_AUDIO, bytes)
            }
        }
    }

    /** Tell guests on this Wi-Fi where the room is, every second. */
    private suspend fun announce() {
        DatagramSocket().use { s ->
            s.broadcast = true
            while (scope.isActive) {
                val port = server?.localPort
                if (port != null) runCatching {
                    val msg = "LAYA1|${roomTag()}|$port".toByteArray()
                    s.send(DatagramPacket(msg, msg.size, InetAddress.getByName("255.255.255.255"), BEACON))
                }
                delay(1_000)
            }
        }
    }

    // --- guest -----------------------------------------------------------------------------------

    private suspend fun findAndPlay() {
        val wifi = app?.getSystemService(WifiManager::class.java)
        multicast = wifi?.createMulticastLock("laya-together")?.apply { setReferenceCounted(false); acquire() }
        val tag = roomTag()
        while (scope.isActive) {
            val host = runCatching {
                DatagramSocket(null).use { s ->
                    s.reuseAddress = true; s.broadcast = true; s.soTimeout = 3_000
                    s.bind(InetSocketAddress(BEACON))
                    val buf = ByteArray(256)
                    while (true) {
                        val p = DatagramPacket(buf, buf.size); s.receive(p)
                        val parts = String(p.data, 0, p.length).split('|')
                        if (parts.size == 3 && parts[0] == "LAYA1" && parts[1] == tag) return@use p.address to parts[2].toInt()
                    }
                    @Suppress("UNREACHABLE_CODE") null
                }
            }.getOrNull()
            if (host != null) runCatching { play(host.first, host.second) }.onFailure { Log.i(TAG, "Wi-Fi stream ended: ${it.message}") }
            if (receiving) { _state.update { it.copy(connected = false, nowPlaying = "") }; onGuestLost?.invoke() }
            delay(2_000)
        }
    }

    private fun play(addr: InetAddress, port: Int) {
        Socket().use { sock ->
            sock.connect(InetSocketAddress(addr, port), 3_000)
            sock.tcpNoDelay = true; sock.soTimeout = 4_000
            val out = DataOutputStream(sock.getOutputStream())
            val hello = seal(T_HELLO, "hello".toByteArray())
            out.writeInt(hello.size); out.write(hello); out.flush()
            val input = DataInputStream(sock.getInputStream().buffered())
            var decoder: MediaCodec? = null
            var track: AudioTrack? = null
            try {
                while (true) {
                    val size = input.readInt()
                    if (size !in 13..1_000_000) error("bad packet")
                    val pkt = ByteArray(size).also { input.readFully(it) }
                    val (type, body) = open(pkt) ?: continue
                    when (type) {
                        T_META -> _state.update { it.copy(nowPlaying = String(body)) }
                        T_CONFIG -> {
                            val bb = ByteBuffer.wrap(body); val rate = bb.int; val ch = bb.int
                            val csd = ByteArray(bb.remaining()).also { bb.get(it) }
                            decoder?.let { runCatching { it.stop(); it.release() } }
                            track?.let { runCatching { it.stop(); it.release() } }
                            decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                                configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, ch).apply {
                                    setByteBuffer("csd-0", ByteBuffer.wrap(csd)); setInteger(MediaFormat.KEY_IS_ADTS, 0)
                                }, null, null, 0)
                                start()
                            }
                            track = newTrack(rate, ch)
                            if (!receiving) {
                                _state.update { it.copy(connected = true) }
                                // Hearing the host: this phone's own copy steps aside (and downloads nothing).
                                scope.launch(Dispatchers.Main) { PlayerConnection.pauseForWifi() }
                                Log.i(TAG, "hearing the host over Wi-Fi")
                            }
                        }
                        T_AUDIO -> {
                            val d = decoder ?: continue; val t = track ?: continue
                            val i = d.dequeueInputBuffer(5_000)
                            if (i >= 0) { d.getInputBuffer(i)!!.apply { clear(); put(body) }; d.queueInputBuffer(i, 0, body.size, 0, 0) }
                            val info = MediaCodec.BufferInfo()
                            while (true) {
                                val o = d.dequeueOutputBuffer(info, 0)
                                if (o < 0) break
                                val ob = d.getOutputBuffer(o)!!
                                ob.position(info.offset); ob.limit(info.offset + info.size)
                                t.write(ob, info.size, AudioTrack.WRITE_BLOCKING)
                                d.releaseOutputBuffer(o, false)
                            }
                        }
                    }
                }
            } finally {
                decoder?.let { runCatching { it.stop(); it.release() } }
                track?.let { runCatching { it.stop(); it.release() } }
            }
        }
    }

    /** A small buffer (about 150 ms ahead) so the stream stays close to the host. */
    private fun newTrack(rate: Int, ch: Int): AudioTrack {
        val mask = if (ch == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val min = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT)
        val want = maxOf(min, rate * ch * 2 * 150 / 1000)
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(want).setTransferMode(AudioTrack.MODE_STREAM).build().apply { play() }
    }
}

/**
 * Passes the sound through untouched, and hands a copy to [WifiStream] while it's hosting. Sits after
 * the equalizer, levelling and speed, so guests hear exactly what the host hears.
 */
internal class WifiTap : BaseAudioProcessor() {
    private var rate = 44_100
    private var channels = 2
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) return AudioProcessor.AudioFormat.NOT_SET
        rate = inputAudioFormat.sampleRate; channels = inputAudioFormat.channelCount
        return inputAudioFormat
    }
    override fun queueInput(inputBuffer: ByteBuffer) {
        val n = inputBuffer.remaining()
        if (n == 0) return
        WifiStream.onPcm(rate, channels, inputBuffer)
        replaceOutputBuffer(n).order(ByteOrder.nativeOrder()).put(inputBuffer).flip()
    }
}
