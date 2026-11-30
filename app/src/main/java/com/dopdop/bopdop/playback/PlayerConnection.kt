package com.dopdop.bopdop.playback

import android.content.ComponentName
import android.content.Context
import android.view.TextureView
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.dopdop.bopdop.data.LibraryStore
import com.dopdop.bopdop.data.MusicRepository
import com.dopdop.bopdop.data.model.Track
import com.dopdop.bopdop.data.ytm.YtMusic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class RepeatMode { OFF, ALL, ONE }

/** UI-side handle on the playback service: commands in, observable state out. */
object PlayerConnection {
    private val scope = MainScope()
    private var controller: MediaController? = null
    private val pending = mutableListOf<(MediaController) -> Unit>()
    private var playGeneration = 0L
    private var videoJob: Job? = null
    private var videoRequest = 0L
    private val _video = MutableStateFlow(VideoPlaybackState())
    val video: StateFlow<VideoPlaybackState> = _video.asStateFlow()

    private val _current = MutableStateFlow<Track?>(null)
    val current: StateFlow<Track?> = _current.asStateFlow()
    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()
    private val _buffering = MutableStateFlow(false)
    val buffering: StateFlow<Boolean> = _buffering.asStateFlow()
    private val _queue = MutableStateFlow<List<Track>>(emptyList())
    val queue: StateFlow<List<Track>> = _queue.asStateFlow()
    private val _index = MutableStateFlow(0)
    val index: StateFlow<Int> = _index.asStateFlow()
    private val _shuffle = MutableStateFlow(false)
    val shuffle: StateFlow<Boolean> = _shuffle.asStateFlow()
    private val _repeat = MutableStateFlow(RepeatMode.OFF)
    val repeat: StateFlow<RepeatMode> = _repeat.asStateFlow()
    private val _context = MutableStateFlow(QueueStore.load()?.context.orEmpty())
    /** "Playing from …" label. */
    val context: StateFlow<String> = _context.asStateFlow()
    private val _sleepAt = MutableStateFlow<Long?>(null)
    /** Wall-clock ms the sleep timer fires at (Long.MAX_VALUE = end of track). */
    val sleepAt: StateFlow<Long?> = _sleepAt.asStateFlow()
    /** Volume before a sleep fade began; put back when the timer stops or is cancelled. */
    private var volumeBeforeFade: Float? = null
    private var sleepJob: Job? = null

    private val _notices = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** Short messages from playback for the screen to show ("Skipped sponsor"). */
    val notices: kotlinx.coroutines.flow.SharedFlow<String> = _notices
    fun toast(message: String) { _notices.tryEmit(message) }

    /** A Listen Together guest is hearing the host over Wi-Fi: its own copy pauses (and loads nothing). */
    fun pauseForWifi() = withController { c -> c.pause() }

    /** Seek [t] (the song playing) to its best part, found on the file that's playing. */
    fun jumpToBestPart(t: Track) = withController { c ->
        if (c.currentMediaItem?.mediaId != t.id) return@withController
        val dur = c.duration.takeIf { it > 0 } ?: return@withController
        scope.launch {
            val start = BestPart.of(t, dur)
            withController { cc -> if (cc.currentMediaItem?.mediaId == t.id) { cc.seekTo(start); toast("Best part") } }
        }
    }

    val position: Long get() = controller?.currentPosition ?: 0L
    val bufferedPosition: Long get() = controller?.bufferedPosition ?: 0L
    val duration: Long get() = controller?.duration?.takeIf { it > 0 } ?: ((_current.value?.durationSec ?: 0) * 1000L)

    fun connect(context: Context) {
        if (controller != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(listener)
            sync(c)
            pending.forEach { it(c) }
            pending.clear()
        }, ContextCompat.getMainExecutor(context))
    }

    private fun withController(block: (MediaController) -> Unit) {
        controller?.let(block) ?: pending.add(block)
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            sync(player)
            // Video mode carries on to the next song (buttons, queue, auto-advance) while the picture is on screen.
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) && videoMode && videoScreen && player.currentMediaItem?.videoId == null) {
                scope.launch { delay(300); setVideoEnabled(true) }
            }
        }
    }

    private fun sync(p: Player) {
        val item = p.currentMediaItem
        val video = _video.value
        if (video.trackId != item?.mediaId) {
            videoRequest++
            videoJob?.cancel()
            _video.value = (item?.mediaId?.let { videoLooks[it] } ?: VideoPlaybackState()).copy(trackId = item?.mediaId, active = pictureShown(p), loading = false, error = null)
        } else if (!video.loading) {
            _video.value = video.copy(active = pictureShown(p))
        }
        _current.value = p.currentMediaItem?.toTrack()
        _isPlaying.value = p.isPlaying
        _buffering.value = p.playbackState == Player.STATE_BUFFERING
        watchVideoStall(p)
        _index.value = p.currentMediaItemIndex
        _shuffle.value = p.shuffleModeEnabled
        _repeat.value = when (p.repeatMode) { Player.REPEAT_MODE_ONE -> RepeatMode.ONE; Player.REPEAT_MODE_ALL -> RepeatMode.ALL; else -> RepeatMode.OFF }
        val tl = p.currentTimeline
        val w = Timeline.Window()
        _queue.value = (0 until tl.windowCount).mapNotNull { tl.getWindow(it, w).mediaItem.toTrack() }
        if (_sleepAt.value == Long.MAX_VALUE && p.playbackState == Player.STATE_ENDED) cancelSleep()
    }

    // --- commands -------------------------------------------------------------------

    fun play(tracks: List<Track>, start: Int = 0, context: String = "", shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        cancelVideoRequest()
        val selected = tracks[start.coerceIn(tracks.indices)]
        val unique = uniqueQueueTracks(tracks)
        playGeneration++
        _context.value = context
        withController { c ->
            // Shuffle buttons turn shuffle on; otherwise it stays as the listener left it.
            if (shuffle) c.shuffleModeEnabled = true
            val first = if (shuffle) unique.indices.random() else unique.indexOfFirst { sameQueueSong(it, selected) }
            c.setMediaItems(unique.map { it.toMediaItem() }, first, 0L)
            c.prepare()
            c.play()
        }
    }

    fun playSingle(t: Track, context: String = "") = startRadio(t, context)

    /**
     * Song ⇄ Video. While a video plays, the sound already is the song from its own source, so going
     * back to Song only switches the picture track off: the music never stops, the video stops
     * downloading, and switching back for the same song is instant. Only the first switch to
     * Video for a song has to find and load the video.
     */
    /** You picked Video (until you pick Song): each new song switches to its video too. */
    @Volatile private var videoMode = false
    /** The player is open on its cover page with the app in front: video only follows songs while it can be seen. */
    @Volatile var videoScreen = false

    /** The Song | Video switch: [enabled] by the user, so it sticks across songs. */
    fun chooseVideo(enabled: Boolean) { videoMode = enabled; setVideoEnabled(enabled) }

    fun setVideoEnabled(enabled: Boolean) = withController { c ->
        val item = c.currentMediaItem ?: return@withController
        val track = item.toTrack() ?: return@withController
        if (!enabled) {
            cancelVideoRequest()
            if (item.videoId != null) {
                // Back to the song itself (Hi-Res again), at the same moment of the music.
                val index = c.currentMediaItemIndex
                val at = (c.currentPosition - (videoShift[track.id] ?: 0L)).coerceAtLeast(0)
                showPicture(c, false)
                c.replaceMediaItem(index, track.toMediaItem())
                c.seekTo(index, at)
                c.prepare()
            }
            _video.value = VideoPlaybackState(trackId = track.id)
            return@withController
        }
        if (_video.value.loading) return@withController
        if (item.videoId != null) {
            showPicture(c, true)
            _video.value = (videoLooks[track.id] ?: VideoPlaybackState()).copy(trackId = track.id, active = true, loading = false, error = null)
            return@withController
        }
        cancelVideoRequest()
        val request = videoRequest
        val generation = playGeneration
        _video.value = VideoPlaybackState(trackId = track.id, loading = true)
        videoJob = scope.launch {
            try {
                val cap = VideoQualityPolicy.maxHeight(LibraryStore.settings.videoQuality)
                // Usually already found while the player was open (see prefetchVideo); else found now.
                val (match, streams) = findVideo(track, cap).await()
                if (request != videoRequest || generation != playGeneration || c.currentMediaItem?.mediaId != track.id) return@launch
                val index = c.currentMediaItemIndex
                // The video plays with its own sound, on its own timeline, from the same moment of the
                // music: YouTube Music's song-to-video map gives the shift (an intro, say), else none.
                val shift = match.segments.firstOrNull()?.let { it.videoStartMs - it.songStartMs } ?: 0L
                videoShift[track.id] = shift
                val position = (c.currentPosition + shift).coerceAtLeast(0)
                _video.value = VideoPlaybackState(track.id, active = true,
                    aspectRatio = if (streams.width > 0 && streams.height > 0) streams.width.toFloat() / streams.height else 16f / 9f,
                    height = streams.height).also { videoLooks[track.id] = it }
                showPicture(c, true)
                c.replaceMediaItem(index, track.toMediaItem().forVideo(match.videoId, streams.audio != null, cap))
                c.seekTo(index, position)
                c.prepare()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (request == videoRequest && c.currentMediaItem?.mediaId == track.id) {
                    _video.value = VideoPlaybackState(trackId = track.id,
                        error = "Music video unavailable. Keep listening or try again.")
                    android.util.Log.w("VideoPlayback", "Video unavailable for ${track.id}: ${e.message}", e)
                }
            }
        }
    }

    /**
     * A song's video being found, or found: which video, and its streams (the slow part: searches,
     * stream clients, tokens). Shared by the switch and the look-ahead, so a tap waits only for
     * what's left. Kept for the current song; a failure is tried again on the next ask.
     */
    private class VideoFind(val trackId: String, val cap: Int, val at: Long,
                            val job: kotlinx.coroutines.Deferred<Pair<com.dopdop.bopdop.data.model.MusicVideoMatch, com.dopdop.bopdop.data.ytm.ResolvedVideo>>) {
        @Volatile var failed = false
        init { job.invokeOnCompletion { if (it != null) failed = true } }
    }
    private var videoFind: VideoFind? = null

    private fun findVideo(track: Track, cap: Int): kotlinx.coroutines.Deferred<Pair<com.dopdop.bopdop.data.model.MusicVideoMatch, com.dopdop.bopdop.data.ytm.ResolvedVideo>> {
        videoFind?.let { f ->
            // Stream urls last hours; past 30 minutes VideoResolver checks and renews them anyway.
            if (f.trackId == track.id && f.cap == cap && !f.failed && System.currentTimeMillis() - f.at < 30 * 60_000) return f.job
        }
        val job = scope.async(Dispatchers.IO) {
            val match = YtMusic.musicVideoFor(track) ?: throw IllegalStateException("No music video found for this song")
            match to VideoResolver.prepare(match.videoId, cap)
        }
        videoFind = VideoFind(track.id, cap, System.currentTimeMillis(), job)
        return job
    }

    /**
     * Look-ahead while the full player shows the Song | Video switch: find the playing song's video
     * now, so tapping Video doesn't wait for the search and stream lookup. Only the lookup: nothing
     * of the video itself is downloaded until it's chosen.
     */
    fun prefetchVideo() = withController { c ->
        val track = c.currentMediaItem?.toTrack() ?: return@withController
        if (track.isPodcast || c.currentMediaItem?.videoId != null) return@withController
        findVideo(track, VideoQualityPolicy.maxHeight(LibraryStore.settings.videoQuality))
    }

    /** Each song's best-known shift into its video, to carry the position back when the video is turned off. */
    private val videoShift = HashMap<String, Long>()

    private var stallJob: Job? = null
    /** Size and resolution of each song's video, so turning the picture back on is instant. */
    private val videoLooks = HashMap<String, VideoPlaybackState>()

    private fun showPicture(c: Player, on: Boolean) {
        val params = c.trackSelectionParameters
        if ((C.TRACK_TYPE_VIDEO !in params.disabledTrackTypes) == on) return
        c.trackSelectionParameters = params.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !on).build()
    }

    /** The current item carries a video and its picture track is switched on. */
    private fun pictureShown(p: Player) = p.currentMediaItem?.videoId != null && C.TRACK_TYPE_VIDEO !in p.trackSelectionParameters.disabledTrackTypes

    /**
     * The song comes first: if the picture holds playback up for more than a few seconds, drop back
     * to the song alone at the same spot rather than leave the music stuck.
     */
    private fun watchVideoStall(p: Player) {
        val stalled = pictureShown(p) && p.playWhenReady && p.playbackState == Player.STATE_BUFFERING
        if (!stalled) { stallJob?.cancel(); stallJob = null; return }
        if (stallJob?.isActive == true) return
        val id = p.currentMediaItem?.mediaId
        stallJob = scope.launch {
            delay(4_000)
            val c = controller ?: return@launch
            val item = c.currentMediaItem
            if (item?.mediaId != id || item?.videoId == null || c.playbackState != Player.STATE_BUFFERING) return@launch
            // Hiding the picture is not enough when the video source itself is stuck: put the
            // song back on its own so only its audio has to load.
            val track = item.toTrack() ?: return@launch
            cancelVideoRequest()
            val index = c.currentMediaItemIndex
            val position = c.currentPosition
            // A fresh item beside it, not replaceMediaItem: that keeps the stuck video source when the
            // address matches.
            c.addMediaItem(index + 1, track.toMediaItem())
            c.seekTo(index + 1, position)
            c.removeMediaItem(index)
            c.prepare()
            _video.value = VideoPlaybackState(trackId = id, error = "Video was slow, so the song carried on without it.")
        }
    }

    private fun cancelVideoRequest() {
        videoRequest++
        videoJob?.cancel()
        videoJob = null
        if (_video.value.loading) _video.value = _video.value.copy(loading = false)
    }

    internal fun onVideoFailure(id: String) {
        if (_video.value.trackId == id) _video.value = VideoPlaybackState(trackId = id,
            error = "Video stopped loading. Switched back to audio.")
    }

    fun attachVideoSurface(view: TextureView) = withController { c ->
        if (c.isCommandAvailable(Player.COMMAND_SET_VIDEO_SURFACE)) c.setVideoTextureView(view)
    }

    fun detachVideoSurface(view: TextureView) = withController { c ->
        if (c.isCommandAvailable(Player.COMMAND_SET_VIDEO_SURFACE)) c.clearVideoTextureView(view)
    }

    /** Plays the track now and fills the queue with its radio. */
    fun startRadio(t: Track, context: String = "${t.title} Radio") {
        play(listOf(t), 0, context)
        val generation = playGeneration
        scope.launch {
            val more = runCatching { MusicRepository.related(t) }.getOrDefault(emptyList())
            withController { c ->
                if (generation == playGeneration && c.currentMediaItem?.mediaId == t.id) {
                    c.appendRadio(more, limit = 25)
                }
            }
        }
    }

    fun playNext(t: Track) = withController { c ->
        if (c.mediaItemCount == 0) { play(listOf(t)); return@withController }
        val next = c.currentMediaItemIndex + 1
        if (c.currentMediaItem?.toTrack()?.let { sameQueueSong(it, t) } == true) return@withController
        val existing = (next until c.mediaItemCount).firstOrNull {
            c.getMediaItemAt(it).toTrack()?.let { queued -> sameQueueSong(queued, t) } == true
        }
        if (existing != null) c.moveMediaItem(existing, next)
        else c.addMediaItem(next, t.toMediaItem())
    }

    fun addToQueue(tracks: List<Track>) = withController { c ->
        if (tracks.isEmpty()) return@withController
        if (c.mediaItemCount == 0) { play(tracks); return@withController }
        c.appendUnique(tracks)
    }

    /** Watching Shorts with sound: the song steps aside. */
    fun pauseForShorts() = withController { it.pause() }

    /** Back from Shorts: the song carries on where it was. */
    fun resumeAfterShorts() = withController { it.play() }

    /** Select the exact on-screen Short's audio, even when shuffle is enabled; keep the queue. */
    fun continueFromShorts(t: Track) {
        cancelVideoRequest()
        playGeneration++
        withController { c ->
            val current = c.currentMediaItem?.toTrack()
            if (current?.id != t.id) {
                val existing = shortsQueueIndex(c.queueTracks(), t)
                if (existing >= 0) c.seekTo(existing, 0L)
                else if (c.mediaItemCount == 0) c.setMediaItem(t.toMediaItem())
                else {
                    val at = c.currentMediaItemIndex + 1
                    c.addMediaItem(at, t.toMediaItem())
                    c.seekTo(at, 0L)
                }
            }
            if (c.playbackState == Player.STATE_IDLE || c.playbackState == Player.STATE_ENDED) c.prepare()
            c.play()
        }
    }

    fun toggle() = withController { c ->
        if (c.isPlaying) c.pause() else {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            if (c.playbackState == Player.STATE_ENDED) c.seekTo(0)
            c.play()
        }
    }

    fun next() = withController { if (it.hasNextMediaItem()) it.seekToNextMediaItem() }
    fun previous() = withController { it.seekToPrevious() }
    private val _seeks = kotlinx.coroutines.flow.MutableSharedFlow<Long>(extraBufferCapacity = 4)
    /** User scrubs, so Listen Together can tell the room straight away. */
    val seeks: kotlinx.coroutines.flow.SharedFlow<Long> = _seeks

    fun seekTo(ms: Long) = withController { it.seekTo(ms); _seeks.tryEmit(ms) }

    /** Remote control (Listen Together): jump without announcing it as a user seek. */
    fun syncTo(index: Int, ms: Long, playing: Boolean) = withController { c ->
        if (index in 0 until c.mediaItemCount && (index != c.currentMediaItemIndex || kotlin.math.abs(c.currentPosition - ms) > 1500)) c.seekTo(index, ms)
        if (playing) c.play() else c.pause()
    }
    fun skipTo(index: Int) = withController { if (index in 0 until it.mediaItemCount) { it.seekTo(index, 0L); it.play() } }
    fun removeAt(index: Int) = withController { if (index in 0 until it.mediaItemCount) it.removeMediaItem(index) }
    fun move(from: Int, to: Int) = withController { if (from != to) it.moveMediaItem(from, to) }
    fun clearUpNext() = withController { c ->
        val i = c.currentMediaItemIndex
        if (i + 1 < c.mediaItemCount) c.removeMediaItems(i + 1, c.mediaItemCount)
    }

    fun toggleShuffle() = withController { it.shuffleModeEnabled = !it.shuffleModeEnabled }

    fun cycleRepeat() = withController {
        it.repeatMode = when (it.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    /**
     * minutes = 0 → stop at the end of the current track. Either way the music fades out gently
     * over the last moments (30 s for a timer, 5 s at the end of a song) instead of cutting off.
     */
    fun sleepIn(minutes: Int) = sleepFor(minutes * 60_000L, endOfSong = minutes == 0)

    /** Push a running timer back by [minutes]. */
    fun extendSleep(minutes: Int) {
        val at = _sleepAt.value ?: return
        if (at == Long.MAX_VALUE) return
        sleepFor((at - System.currentTimeMillis()).coerceAtLeast(0) + minutes * 60_000L)
    }

    private fun sleepFor(ms: Long, endOfSong: Boolean = false) {
        sleepJob?.cancel()
        restoreVolume()
        if (endOfSong) {
            _sleepAt.value = Long.MAX_VALUE
            sleepJob = scope.launch {
                val id = _current.value?.id
                while (true) {
                    delay(250)
                    val c = controller ?: continue
                    val left = c.duration - c.currentPosition
                    if (c.currentMediaItem?.mediaId != id || (c.duration > 0 && left < 400)) { c.pause(); break }
                    if (c.duration > 0 && left < 5_000) fadeTo(c, left / 5_000f)
                }
                restoreVolume()
                _sleepAt.value = null
            }
            return
        }
        _sleepAt.value = System.currentTimeMillis() + ms
        sleepJob = scope.launch {
            val fade = minOf(30_000L, ms / 4)
            delay(ms - fade)
            val steps = 30
            repeat(steps) { i ->
                controller?.let { fadeTo(it, 1f - (i + 1) / steps.toFloat()) }
                delay(fade / steps)
            }
            controller?.pause()
            restoreVolume()
            _sleepAt.value = null
        }
    }

    private fun fadeTo(c: Player, level: Float) {
        val base = volumeBeforeFade ?: c.volume.also { volumeBeforeFade = it }
        c.volume = base * level.coerceIn(0f, 1f)
    }

    private fun restoreVolume() {
        val v = volumeBeforeFade ?: return
        controller?.volume = v
        volumeBeforeFade = null
    }

    fun cancelSleep() { sleepJob?.cancel(); restoreVolume(); _sleepAt.value = null }

    fun currentMediaItem(): MediaItem? = controller?.currentMediaItem
}
