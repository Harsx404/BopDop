@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.dopdop.bopdop.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Headset
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import com.dopdop.bopdop.ui.festive.ThemedIcon as Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import com.dopdop.bopdop.ui.components.LinePlayPause
import com.dopdop.bopdop.ui.components.LineSkip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dopdop.bopdop.data.LibraryStore
import com.dopdop.bopdop.data.together.Together
import com.dopdop.bopdop.data.model.Track
import com.dopdop.bopdop.data.model.formatDuration
import com.dopdop.bopdop.playback.PlayerConnection
import com.dopdop.bopdop.playback.RepeatMode
import com.dopdop.bopdop.playback.StreamQuality
import com.dopdop.bopdop.playback.StreamResolver
import com.dopdop.bopdop.ui.AppState
import com.dopdop.bopdop.ui.NowPlayingPage
import com.dopdop.bopdop.ui.Sheet
import com.dopdop.bopdop.ui.components.Artwork
import com.dopdop.bopdop.ui.components.PlayPauseGlyph
import com.dopdop.bopdop.ui.components.bounceClick
import com.dopdop.bopdop.ui.glass.ArtPalette
import com.dopdop.bopdop.ui.glass.LocalReduceMotion
import com.dopdop.bopdop.ui.glass.mediaGlass
import com.dopdop.bopdop.ui.glass.rememberArtPalette
import com.dopdop.bopdop.ui.glass.softShadow
import com.dopdop.bopdop.ui.theme.Bop
import com.dopdop.bopdop.ui.theme.BopType
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun NowPlaying(app: AppState) {
    // The expand spring overshoots past 1 — clamp so radius/offset never go negative.
    val p = app.player.value.coerceIn(0f, 1f)
    val track by PlayerConnection.current.collectAsState()
    val t = track ?: return
    if (p <= 0.001f) return
    val palette = rememberArtPalette(t.artwork)
    val wash by animateColorAsState(if (Bop.pack?.horizonGround != null) Bop.pack!!.horizonGround!! else if (Bop.halloween) Color(0xFF31223E) else if (Bop.diwali) Color(0xFF292147) else palette.wash, tween(900), label = "wash")
    val washDeep by animateColorAsState(if (Bop.halloween) Color(0xFF140E1D) else if (Bop.diwali) Color(0xFF17152D) else palette.washDeep, tween(900), label = "washDeep")
    val haze = rememberHazeState()
    val scope = rememberCoroutineScope()
    // Shorts with this song: pulled up from under the cover, and watched full screen.
    val shortsOn = LibraryStore.state.collectAsState().value.settings.shortsOnSong
    val shortClips by produceState(emptyList<com.dopdop.bopdop.data.ytm.ShortClip>(), t.id, shortsOn) {
        value = emptyList()
        if (shortsOn && !t.isPodcast && t.source != com.dopdop.bopdop.data.model.Source.LOCAL)
            value = runCatching { com.dopdop.bopdop.data.ytm.YtShorts.forSong(t) }.getOrDefault(emptyList())
    }
    // Like swiping into Reels: sliding the player up carries it off the top while the first Short
    // comes up full screen; [shortsOpen] once it's there, playing with sound in the Shorts feed.
    val shortsReveal = remember { Animatable(0f) }
    var shortsOpen by remember { mutableStateOf(false) }
    LaunchedEffect(shortClips.isEmpty(), app.nowPlayingPage) {
        if (shortClips.isEmpty() || app.nowPlayingPage != NowPlayingPage.ART) { shortsReveal.snapTo(0f); shortsOpen = false }
    }
    val openShorts: () -> Unit = { scope.launch { shortsReveal.animateTo(1f, spring(dampingRatio = 1f, stiffness = 380f)); shortsOpen = true } }
    val closeShorts: () -> Unit = { shortsOpen = false; scope.launch { shortsReveal.animateTo(0f, spring(dampingRatio = 1f, stiffness = 380f)) } }
    // Hand back the selected clip's audio immediately. Don't race a network match or shuffled next().
    val leaveShorts: (Track) -> Unit = { song ->
        PlayerConnection.continueFromShorts(song)
        closeShorts()
    }
    val video by PlayerConnection.video.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { PlayerConnection.videoScreen = false; PlayerConnection.setVideoEnabled(false) }
            if (event == Lifecycle.Event.ON_START) PlayerConnection.videoScreen = app.nowPlayingPage == NowPlayingPage.ART && app.player.targetValue > 0.5f
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); PlayerConnection.videoScreen = false; PlayerConnection.setVideoEnabled(false) }
    }
    // Expanded, on the cover page: where a video can be seen.
    val expanded = app.player.targetValue > 0.5f
    LaunchedEffect(app.nowPlayingPage, expanded) {
        PlayerConnection.videoScreen = app.nowPlayingPage == NowPlayingPage.ART && expanded
        if (app.nowPlayingPage != NowPlayingPage.ART) PlayerConnection.setVideoEnabled(false)
    }
    LaunchedEffect(video.error) { video.error?.let(app::toast) }
    val dim by animateFloatAsState(
        when (app.nowPlayingPage) { NowPlayingPage.ART -> 0f; NowPlayingPage.LYRICS -> 0.42f; NowPlayingPage.QUEUE -> 0.62f }, tween(420), label = "dim",
    )
    // Lyrics/queue: the artwork melts into a soft colour field behind the text.
    val artBlur by animateFloatAsState(if (app.nowPlayingPage == NowPlayingPage.ART) 0f else 46f, tween(520), label = "artBlur")
    // Swipe: depth-parallax swap inside the backdrop — the cover drifts back and fades
    // while the neighbour glides in over it. Nothing leaves the artwork area.
    val swipe = remember { Animatable(0f) }
    var swiped by remember { mutableStateOf(false) }
    // The track a swipe started on; once the player moves on, the old offset no longer applies.
    var swipeFrom by remember { mutableStateOf<String?>(null) }
    val queue by PlayerConnection.queue.collectAsState()
    val index by PlayerConnection.index.collectAsState()
    val nextArt = queue.getOrNull(index + 1)?.artwork
    val prevArt = queue.getOrNull(index - 1)?.artwork
    LaunchedEffect(t.id) {
        swipe.snapTo(0f)
        swipeFrom = null
        delay(120) // let the art transition read `swiped` before clearing it
        swiped = false
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val h = constraints.maxHeight.toFloat()
        val w = constraints.maxWidth.toFloat()
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    // Closes INTO the mini player's cover, shrinking with rounding corners; opening grows back
                    // out. A plain transform: the page isn't redrawn per frame, so it stays smooth.
                    val e = (1f - p).coerceIn(0f, 1f)
                    val target = app.miniArt ?: androidx.compose.ui.geometry.Rect(
                        25.dp.toPx(), h - 150.dp.toPx(), 71.dp.toPx(), h - 104.dp.toPx(),
                    )
                    // The real cover takes over for the last stretch.
                    alpha = 1f - ((e - 0.84f) / 0.16f).coerceIn(0f, 1f)
                    val eased = e * e * (3f - 2f * e)
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                    scaleX = 1f + (target.width / w - 1f) * eased
                    scaleY = 1f + (target.height / h - 1f) * eased
                    translationX = target.left * eased
                    translationY = target.top * eased
                    shape = RoundedCornerShape((eased * 14.dp.toPx() / scaleX.coerceAtLeast(0.05f)).coerceAtMost(w / 2f))
                    clip = e > 0f
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            // Part way into Shorts: past a short pull it carries on into them, else back to the player.
                            if (shortsReveal.value > 0f) { if (shortsReveal.value > 0.15f) openShorts() else closeShorts() }
                            else if (app.player.value < 0.82f) app.collapsePlayer() else app.expandPlayer(app.nowPlayingPage)
                        },
                    ) { change, d ->
                        change.consume()
                        // Fully open on the cover: pulling up brings in the song's Shorts; pulling down puts them away first.
                        val canShorts = shortClips.isNotEmpty() && app.nowPlayingPage == NowPlayingPage.ART && app.player.value >= 1f
                        if (canShorts && !shortsOpen && (d < 0f || shortsReveal.value > 0f)) scope.launch { shortsReveal.snapTo((shortsReveal.value - d / h).coerceIn(0f, 1f)) }
                        else scope.launch { app.player.snapTo((app.player.value - d / h).coerceIn(0f, 1f)) }
                    }
                },
        ) {
            // --- Backdrop: artwork full-bleed on top, melting into its own colour ---
            // Sliding into Shorts carries the whole player up and off the top.
            val slide = Modifier.graphicsLayer { translationY = -shortsReveal.value * size.height }
            Box(Modifier.fillMaxSize().then(slide).hazeSource(haze)) {
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to wash, 0.64f to wash, 1f to washDeep)))
                Box(
                    Modifier.fillMaxWidth().aspectRatio(0.86f).clipToBounds()
                        .then(if (android.os.Build.VERSION.SDK_INT >= 31 && artBlur > 0.5f) Modifier.blur(artBlur.dp, androidx.compose.ui.draw.BlurredEdgeTreatment.Rectangle) else Modifier),
                ) {
                    val active = swipeFrom == t.id
                    val sv = if (active) swipe.value else 0f
                    val incoming = if (sv < -1f) nextArt else if (sv > 1f) prevArt else null
                    val canvasUrl = rememberCanvasUrl(t)
                    AnimatedContent(
                        targetState = t.artwork,
                        // A swipe already brought the new cover in — don't crossfade it again.
                        transitionSpec = { if (swiped) EnterTransition.None togetherWith ExitTransition.None else fadeIn(tween(700)) togetherWith fadeOut(tween(700)) },
                        label = "bgart",
                        modifier = Modifier.fillMaxSize().graphicsLayer {
                            if (swipeFrom != t.id) return@graphicsLayer
                            val x = swipe.value
                            val prog = (kotlin.math.abs(x) / w).coerceIn(0f, 1f)
                            // Melts away: drifts with the finger, swells and softens. The zoom always
                            // outgrows the drift, so the cover never shows an edge.
                            translationX = x * 0.06f
                            val sc = 1f + 0.16f * prog
                            scaleX = sc; scaleY = sc
                            alpha = 1f - prog
                            liquidBlur(prog)
                        },
                    ) { art -> KenBurnsArt(art, still = canvasUrl != null || video.active) }
                    // Spotify Canvas, when the song has one: loops over the cover, under the music video.
                    if (canvasUrl != null && !video.active) CanvasVideo(canvasUrl, Modifier.fillMaxSize().graphicsLayer {
                        if (swipeFrom == t.id) alpha = 1f - (kotlin.math.abs(swipe.value) / w).coerceIn(0f, 1f)
                    })
                    // The music video takes the cover's place; it fades with the swipe like the art does.
                    AnimatedVisibility(video.active, enter = fadeIn(tween(500)), exit = fadeOut(tween(300))) {
                        MusicVideoHero(video, Modifier.fillMaxSize().graphicsLayer {
                            if (swipeFrom == t.id) alpha = 1f - (kotlin.math.abs(swipe.value) / w).coerceIn(0f, 1f)
                        })
                    }
                    if (incoming != null) Artwork(
                        incoming,
                        Modifier.fillMaxSize().graphicsLayer {
                            val x = if (swipeFrom == t.id) swipe.value else 0f
                            val prog = (kotlin.math.abs(x) / w).coerceIn(0f, 1f)
                            // Condenses in from the side the finger pulls from, settling from a zoom into focus.
                            translationX = -kotlin.math.sign(x) * (1f - prog) * w * 0.06f
                            val sc = 1f + 0.16f * (1f - prog)
                            scaleX = sc; scaleY = sc
                            alpha = (prog * 1.3f).coerceIn(0f, 1f)
                            liquidBlur(1f - prog)
                        },
                        corner = 0.dp, size = 1200,
                    )
                }
                Box(
                    Modifier.fillMaxWidth().aspectRatio(0.86f).background(
                        Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.28f), 0.2f to Color.Transparent, 0.5f to Color.Transparent, 0.86f to wash.copy(alpha = 0.85f), 1f to wash),
                    ),
                )
                // Lyrics: the cover swirls slowly behind the words instead of sitting still.
                // Not at a pixel festival: its own night covers the words' background, and the blurred,
                // turning covers underneath would keep the GPU busy for nothing.
                // A festival, or a theme pack with a backdrop, puts its own night behind the lyrics.
                val lyricsScene = Bop.festival || Bop.pack?.backdropFile(true) != null
                val motion = app.nowPlayingPage == NowPlayingPage.LYRICS && LibraryStore.settings.lyricsMotion && !lyricsScene &&
                    !LocalReduceMotion.current && android.os.Build.VERSION.SDK_INT >= 31
                val motionA by animateFloatAsState(if (motion) 1f else 0f, tween(900), label = "motionBg")
                if (motionA > 0.01f) LyricsMotionBackground(t.artwork, Modifier.fillMaxSize().graphicsLayer { alpha = motionA })
                Box(Modifier.fillMaxSize().background(washDeep.copy(alpha = dim)))
                // Lyrics at a festival: its own night takes over behind the words (always the dark one,
                // so the cream lyrics read), calmed through the middle where the lines scroll.
                val festiveLyrics by animateFloatAsState(if (lyricsScene && app.nowPlayingPage == NowPlayingPage.LYRICS) 1f else 0f, tween(700), label = "festiveLyrics")
                if (festiveLyrics > 0.01f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = festiveLyrics }) {
                    if (Bop.halloween) com.dopdop.bopdop.ui.festive.HalloweenBackground(Modifier.fillMaxSize(), dark = true)
                    else if (Bop.diwali) com.dopdop.bopdop.ui.festive.DiwaliBackground(Modifier.fillMaxSize(), dark = true)
                    else Bop.pack?.let { com.dopdop.bopdop.ui.festive.PackBackground(it, Modifier.fillMaxSize(), dark = true) }
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to wash.copy(alpha = 0.15f), 0.25f to washDeep.copy(alpha = 0.55f),
                        0.75f to washDeep.copy(alpha = 0.55f), 1f to wash.copy(alpha = 0.2f))))
                }
                // Contrast floor: light covers wash out white controls, so deepen the bottom a touch.
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.62f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.30f))))
                if (Bop.halloween) com.dopdop.bopdop.ui.festive.HalloweenPlayerHorizon(Modifier.fillMaxWidth().aspectRatio(0.86f).graphicsLayer { alpha = (1f - dim) * (1f - festiveLyrics) })
                else if (Bop.diwali) com.dopdop.bopdop.ui.festive.DiwaliPlayerHorizon(Modifier.fillMaxWidth().aspectRatio(0.86f).graphicsLayer { alpha = (1f - dim) * (1f - festiveLyrics) })
                else if (Bop.pack?.horizonFile() != null) com.dopdop.bopdop.ui.festive.PackPlayerHorizon(Bop.pack!!, Modifier.fillMaxWidth().aspectRatio(0.86f).graphicsLayer { alpha = (1f - dim) * (1f - festiveLyrics) })
            }

            // Lyrics full screen: after a few quiet seconds while the song plays, everything but the
            // words (and the system bars) fades away. The first touch only brings it all back.
            val playingNow by PlayerConnection.isPlaying.collectAsState()
            var lastTouch by remember { mutableLongStateOf(0L) }
            var immersive by remember { mutableStateOf(false) }
            val canImmerse = app.nowPlayingPage == NowPlayingPage.LYRICS && playingNow && app.sheet == null &&
                LibraryStore.state.collectAsState().value.settings.lyricsFullScreen
            LaunchedEffect(canImmerse, lastTouch) {
                immersive = false
                if (canImmerse) { kotlinx.coroutines.delay(6_000); immersive = true }
            }
            SystemBarsHidden(immersive)
            val shown = !immersive
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            Column(
                Modifier.fillMaxSize().then(slide)
                    // Bars may be hidden; keep their room so nothing jumps.
                    .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility).windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Press) lastTouch = System.nanoTime()
                            }
                        }
                    },
            ) {
                AnimatedVisibility(shown, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) { TopRow(app, haze) }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    AnimatedContent(
                        targetState = app.nowPlayingPage,
                        transitionSpec = { (fadeIn(tween(260)) + scaleIn(tween(320), 0.97f)) togetherWith fadeOut(tween(180)) },
                        label = "np",
                    ) { page ->
                        when (page) {
                            NowPlayingPage.ART -> ArtGestureArea(t, swipe, w, hasNext = nextArt != null, hasPrev = prevArt != null, onStart = { swipeFrom = t.id }) { swiped = true }
                            NowPlayingPage.LYRICS -> Column {
                                AnimatedVisibility(shown, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) { SongHeader(t, app, haze) }
                                LyricsView(t, palette, Modifier.weight(1f), immersive = immersive)
                            }
                            NowPlayingPage.QUEUE -> Column { SongHeader(t, app, haze); QueueView(app, Modifier.weight(1f)) }
                        }
                    }
                }
                AnimatedVisibility(shown, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) { BottomPanel(app, t, palette, haze) }
                AnimatedVisibility(shown && shortClips.isNotEmpty() && app.nowPlayingPage == NowPlayingPage.ART && shortsReveal.value < 0.05f,
                    enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    ShortsHint(shortClips.size, openShorts)
                }
            }
            // While full screen, a touch anywhere just brings the controls back (it doesn't seek or scroll).
            if (immersive) Box(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false).consume()
                        lastTouch = System.nanoTime()
                        do { val e = awaitPointerEvent(); e.changes.forEach { it.consume() } } while (e.changes.any { it.pressed })
                    }
                },
            )
            // The Shorts feed, coming up from below as the player goes: the first Short's picture while
            // sliding, then the feed itself, full screen. Back, the close button or a pull down on the
            // first Short slides the player back.
            if (shortClips.isNotEmpty() && (shortsOpen || shortsReveal.value > 0.001f)) Box(
                Modifier.fillMaxSize().graphicsLayer { translationY = (1f - shortsReveal.value) * size.height }.background(Color.Black),
            ) {
                if (shortsOpen) ShortsViewer(t, shortClips, onClose = leaveShorts)
                else Artwork(shortClips.first().thumbnail, Modifier.fillMaxSize(), corner = 0.dp, size = 720)
            }
        }
    }
}

/** Hides the status and navigation bars while [hidden]; a swipe from the edge shows them for a moment. */
@Composable
private fun SystemBarsHidden(hidden: Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    val window = (view.context as? android.app.Activity)?.window ?: return
    DisposableEffect(hidden) {
        val c = androidx.core.view.WindowCompat.getInsetsController(window, view)
        c.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hidden) c.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars()) else c.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        onDispose { if (hidden) c.show(androidx.core.view.WindowInsetsCompat.Type.systemBars()) }
    }
}

/** Soft focus for the cover swap (API 31+); clamped edges so the blur never fades to transparent. */
private fun androidx.compose.ui.graphics.GraphicsLayerScope.liquidBlur(amount: Float) {
    if (android.os.Build.VERSION.SDK_INT < 31) return
    val r = amount * 26.dp.toPx()
    renderEffect = if (r < 0.5f) null else androidx.compose.ui.graphics.BlurEffect(r, r, androidx.compose.ui.graphics.TileMode.Clamp)
}

/**
 * Lyrics backdrop from the cover: three heavily blurred, oversized copies turning and drifting at
 * different speeds, so its colours swirl like a lava lamp. Still while paused.
 */
@Composable
private fun LyricsMotionBackground(art: String, modifier: Modifier = Modifier) {
    val playing by PlayerConnection.isPlaying.collectAsState()
    // One turn a minute. It moves a few tenths of a degree a frame, so 30 updates a second look the
    // same as 60, and each update re-blurs the backdrop: half the rate is half that work.
    val turn = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        var prev = 0L
        while (true) androidx.compose.runtime.withFrameMillis { now ->
            if (prev == 0L) prev = now
            if (now - prev >= 33) { turn.floatValue = (turn.floatValue + (now - prev) * 0.006f) % 360_000f; prev = now }
        }
    }
    // Blurred at half size and then scaled up: after a blur this heavy the two look the same, and it is
    // a quarter of the pixels to blur.
    BoxWithConstraints(modifier.clipToBounds()) {
        val w = maxWidth; val h = maxHeight
        Box(
            Modifier.align(Alignment.Center).requiredSize(w / 2, h / 2)
                .graphicsLayer { scaleX = 2f; scaleY = 2f }
                .blur(36.dp, androidx.compose.ui.draw.BlurredEdgeTreatment.Rectangle),
        ) {
            val side = maxOf(w, h) * 0.95f / 2
            listOf(Triple(-0.30f, -0.25f, 1f), Triple(0.35f, 0.15f, -0.7f), Triple(-0.10f, 0.45f, 0.45f)).forEach { (fx, fy, speed) ->
                Artwork(
                    art,
                    Modifier.align(Alignment.Center).size(side).graphicsLayer {
                        val a = Math.toRadians((turn.floatValue * speed).toDouble())
                        translationX = (fx + 0.12f * kotlin.math.cos(a).toFloat()) * size.width
                        translationY = (fy + 0.12f * kotlin.math.sin(a).toFloat()) * size.height
                        rotationZ = turn.floatValue * speed
                        alpha = 0.85f
                    },
                    corner = 0.dp, size = 200,
                )
            }
        }
    }
}

/** Slow Ken Burns drift while playing — the photo feels alive, like the reference's hero shots. */
@Composable
private fun KenBurnsArt(art: String, still: Boolean = false) {
    val playing by PlayerConnection.isPlaying.collectAsState()
    val reduce = LocalReduceMotion.current
    val zoom = remember { Animatable(1.02f) }
    // Hidden under a Canvas or video, the zoom would only make every glass control re-blur each frame.
    LaunchedEffect(playing, reduce, still) {
        if (!playing || reduce || still) return@LaunchedEffect
        while (true) {
            zoom.animateTo(1.12f, tween(16000))
            zoom.animateTo(1.02f, tween(16000))
        }
    }
    Artwork(art, Modifier.fillMaxSize().graphicsLayer { scaleX = zoom.value; scaleY = zoom.value }, corner = 0.dp, size = 1200)
}

/**
 * Empty space over the artwork. Swipe to change song: the cover tracks the finger
 * (rubber-banding where there is no neighbour), a fling or a past-the-third
 * release completes the change. Double-tap likes, with a heart burst.
 */
@Composable
private fun ArtGestureArea(t: Track, swipe: Animatable<Float, AnimationVector1D>, width: Float, hasNext: Boolean, hasPrev: Boolean, onStart: () -> Unit, onSwiped: () -> Unit) {
    val scope = rememberCoroutineScope()
    val heart = remember { Animatable(0f) }
    val haptics = LocalHapticFeedback.current
    Box(
        Modifier.fillMaxSize()
            .pointerInput(t.id, hasNext, hasPrev) {
                val tracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
                var raw = 0f
                detectHorizontalDragGestures(
                    onDragStart = { tracker.resetTracking(); raw = 0f; onStart() },
                    onDragCancel = { scope.launch { swipe.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 400f)) } },
                    onDragEnd = {
                        val v = tracker.calculateVelocity().x
                        val goNext = hasNext && (swipe.value < -width / 3 || (v < -1400f && swipe.value < 0))
                        val goPrev = hasPrev && (swipe.value > width / 3 || (v > 1400f && swipe.value > 0))
                        scope.launch {
                            when {
                                goNext -> {
                                    haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
                                    swipe.animateTo(-width, tween(300, easing = FastOutSlowInEasing))
                                    onSwiped(); PlayerConnection.next()
                                }
                                goPrev -> {
                                    haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
                                    swipe.animateTo(width, tween(300, easing = FastOutSlowInEasing))
                                    onSwiped(); PlayerConnection.skipTo(PlayerConnection.index.value - 1)
                                }
                                else -> swipe.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 380f)) // settles back
                            }
                        }
                    },
                ) { change, d ->
                    change.consume()
                    tracker.addPosition(change.uptimeMillis, change.position)
                    raw += d
                    // Resist where there is nothing to swipe to.
                    val resisted = if ((raw < 0 && !hasNext) || (raw > 0 && !hasPrev)) raw * 0.22f else raw
                    scope.launch { swipe.snapTo(resisted) }
                }
            }
            .pointerInput(t.id) {
                detectTapGestures(onDoubleTap = {
                    if (!LibraryStore.isLiked(t.id)) LibraryStore.toggleLike(t)
                    scope.launch { heart.snapTo(0.01f); heart.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 300f)); delay(450); heart.animateTo(0f, tween(250)) }
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        if (heart.value > 0f) Icon(
            Icons.Rounded.Favorite, null, tint = Color.White,
            modifier = Modifier.size(110.dp).graphicsLayer { scaleX = heart.value; scaleY = heart.value; alpha = heart.value.coerceAtMost(1f) },
        )
    }
}

@Composable
private fun TopRow(app: AppState, haze: HazeState) {
    val ctx by PlayerConnection.context.collectAsState()
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        MediaCircle(
            Icons.Rounded.KeyboardArrowDown, "Close", haze, 46.dp,
            modifier = Modifier.align(Alignment.CenterStart),
        ) { app.collapsePlayer() }
        Column(
            Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .padding(horizontal = 60.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("PLAYING FROM", style = BopType.Micro, color = Bop.OnMedia3)
            Text(
                ctx.ifBlank { "Your queue" },
                style = BopType.BodyStrong,
                color = Bop.OnMedia,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        MediaCircle(
            Icons.Rounded.MoreHoriz, "More", haze, 46.dp,
            modifier = Modifier.align(Alignment.CenterEnd),
        ) { PlayerConnection.current.value?.let { app.sheet = Sheet.TrackOptions(it) } }
    }
}

@Composable
private fun BottomPanel(app: AppState, t: Track, palette: ArtPalette, haze: HazeState) {
    val playing by PlayerConnection.isPlaying.collectAsState()
    val buffering by PlayerConnection.buffering.collectAsState()
    val shuffle by PlayerConnection.shuffle.collectAsState()
    val repeat by PlayerConnection.repeat.collectAsState()
    val ctxLabel by PlayerConnection.context.collectAsState()
    val lib by LibraryStore.state.collectAsState()
    val quality by StreamResolver.quality.collectAsState()
    val video by PlayerConnection.video.collectAsState()
    val room by Together.state.collectAsState()
    val liked = t.id in lib.likedIds
    val onArt = app.nowPlayingPage == NowPlayingPage.ART

    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 14.dp)) {
        AnimatedVisibility(onArt, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Box(Modifier.fillMaxWidth().padding(bottom = 14.dp), contentAlignment = Alignment.Center) { VideoModeSwitch(video, haze) }
        }
        AnimatedVisibility(onArt, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            LiveLyricLine(t) { app.nowPlayingPage = NowPlayingPage.LYRICS }
        }
        AnimatedVisibility(onArt, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Row(Modifier.padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    AnimatedContent(t.title, transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(200)) }, label = "title") { title ->
                        com.dopdop.bopdop.ui.components.MarqueeText(title, BopType.Display, Bop.OnMedia)
                    }
                    com.dopdop.bopdop.ui.components.MarqueeText(
                        t.artist, BopType.Body, Bop.OnMedia2,
                        Modifier.padding(top = 2.dp).bounceClick { t.artistId?.let { id -> app.collapsePlayer(); app.openArtist(id, t.artist.split(",").first()) } },
                    )
                }
                Spacer(Modifier.width(12.dp))
                LikeCircle(t, liked, haze, app)
            }
        }
        ProgressPill(t, quality[t.id])
        Spacer(Modifier.height(14.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TransportCluster(playing, buffering, haze, app) }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            PageToggle(Icons.Rounded.Lyrics, "Lyrics", app.nowPlayingPage == NowPlayingPage.LYRICS, haze) {
                app.nowPlayingPage = if (app.nowPlayingPage == NowPlayingPage.LYRICS) NowPlayingPage.ART else NowPlayingPage.LYRICS
            }
            PageToggle(Icons.Rounded.Groups, "Listen Together", room.live, haze) {
                app.collapsePlayer()
                app.nav.navigate("together?code=") { launchSingleTop = true }
            }
            OutputToggle(haze)
            PageToggle(Icons.AutoMirrored.Rounded.QueueMusic, "Queue", app.nowPlayingPage == NowPlayingPage.QUEUE, haze) {
                app.nowPlayingPage = if (app.nowPlayingPage == NowPlayingPage.QUEUE) NowPlayingPage.ART else NowPlayingPage.QUEUE
            }
        }
    }
}

/**
 * The line being sung right now, small, just above the title — a glance at the words without
 * leaving the art. Only for timed lyrics; tap to open the full lyrics. Space is held while the song
 * has lyrics so the panel doesn't jump between lines and instrumental gaps.
 */
@Composable
private fun LiveLyricLine(t: Track, onOpen: () -> Unit) {
    val lyrics by produceState<com.dopdop.bopdop.data.model.Lyrics?>(null, t.id) {
        value = runCatching { com.dopdop.bopdop.data.MusicRepository.lyrics(t) }.getOrNull()
    }
    val synced = lyrics?.synced.orEmpty()
    if (synced.isEmpty()) return
    val line by produceState("", synced) {
        // Like the full lyrics: a small backward correction of the position never flicks back a line.
        var shown = -1L
        while (true) {
            val pos = PlayerConnection.position + com.dopdop.bopdop.data.lyrics.LyricOffsets.of(t.id) + 150
            shown = if (shown < 0 || pos > shown || shown - pos > 2_000) pos else shown
            value = synced.lastOrNull { it.timeMs <= shown }?.text?.trim().orEmpty().takeIf { it != "♪" }.orEmpty()
            delay(250)
        }
    }
    Box(Modifier.fillMaxWidth().height(46.dp).padding(bottom = 10.dp).bounceClick(0.98f, onClick = onOpen), contentAlignment = Alignment.BottomStart) {
        AnimatedContent(
            line,
            transitionSpec = { (fadeIn(tween(260)) + slideInVertically(tween(260)) { it / 3 }) togetherWith fadeOut(tween(160)) },
            label = "liveLyric",
        ) { text ->
            Text(
                text, style = BopType.BodyStrong.copy(fontSize = 15.sp, lineHeight = 18.sp).forScript(text).aligned(isRtl(text)), color = Bop.OnMedia,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

// --- Liquid transport: three glass droplets fused together ------------------------------

@Composable
private fun TransportCluster(playing: Boolean, buffering: Boolean, haze: HazeState, app: AppState) {
    val haptics = LocalHapticFeedback.current
    // Three near-equal droplets fused by overlap, like the reference: glass · white · glass.
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy((-12).dp)) {
        SideDrop(next = false, haze = haze,
            onLong = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); PlayerConnection.seekTo((PlayerConnection.position - 10_000).coerceAtLeast(0)); app.toast("−10 seconds") },
        ) { PlayerConnection.previous() }
        Box(Modifier.zIndex(1f).size(76.dp), contentAlignment = Alignment.Center) {
            if (Bop.halloween) com.dopdop.bopdop.ui.festive.HalloweenPlayMotes(playing, Modifier.requiredSize(112.dp))
            else if (Bop.diwali) com.dopdop.bopdop.ui.festive.DiwaliPlayMotes(playing, Modifier.requiredSize(112.dp))
        Box(
            Modifier.size(76.dp).bounceClick(0.9f) { PlayerConnection.toggle() }
                .softShadow(CircleShape, 16.dp, color = Color.Black, alpha = 0.16f, dy = 4.dp)
                .clip(CircleShape).background(Bop.MediaAccent),
            contentAlignment = Alignment.Center,
        ) {
            LinePlayPause(playing, Modifier.size(26.dp), color = Bop.Graphite, stroke = 2.4.dp)
            if (buffering) androidx.compose.material3.CircularProgressIndicator(Modifier.size(72.dp), color = Bop.Graphite.copy(alpha = 0.25f), strokeWidth = 1.5.dp)
        }
        }
        SideDrop(next = true, haze = haze,
            onLong = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); PlayerConnection.seekTo(PlayerConnection.position + 10_000); app.toast("+10 seconds") },
        ) { PlayerConnection.next() }
    }
}

@Composable
private fun SideDrop(next: Boolean, haze: HazeState, onLong: () -> Unit, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.size(70.dp).bounceClick(0.9f, onLongClick = onLong, interactionSource = press, onClick = onClick)
            .mediaGlass(CircleShape, haze, emphasis = 1.1f, interactionSource = press, strong = true)
            .drawBehind {
                // Inner hairline ring — the reference's double-rim droplet.
                drawCircle(Color.White.copy(alpha = 0.28f), radius = size.minDimension / 2f - 7.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
            },
        contentAlignment = Alignment.Center,
    ) { LineSkip(next, Modifier.size(24.dp), color = Color.White, stroke = 2.3.dp) }
}

// --- Seek & volume (see Sliders.kt) ---------------------------------------------------

@Composable
private fun ProgressPill(t: Track, q: StreamQuality?) {
    val pos by produceState(0L, t.id) { while (true) { value = PlayerConnection.position; delay(200) } }
    val playing by PlayerConnection.isPlaying.collectAsState()
    val video by PlayerConnection.video.collectAsState()
    val sleepAt by PlayerConnection.sleepAt.collectAsState()
    val app = com.dopdop.bopdop.ui.LocalApp.current
    SeekBar(
        positionMs = pos, durationMs = PlayerConnection.duration, playing = playing,
        onSeek = { PlayerConnection.seekTo(it) },
        seed = t.id.hashCode(),
        onLongPress = { app.sheet = Sheet.SeekBarLook },
        caption = if (video.active) {
            // A video plays with YouTube's own sound (Hi-Res comes back with the song), then the picture.
            val res = when { video.height >= 2160 -> "4K"; video.height >= 1440 -> "1440p"; video.height > 0 -> "${video.height}p"; else -> "Video" }
            "YouTube · $res"
        } else q?.let { if (it.hiRes) "Hi-Res · ${it.label}" else it.label }
            .let { cap -> LibraryStore.settings.let { st ->
                val tag = if (st.lofi) "Lo-fi" else st.playbackSpeed.takeIf { it != 1f }?.let { speedLabel(it) }
                if (tag == null) cap else listOfNotNull(tag, cap).joinToString(" · ")
            } }
            // The sleep timer lives in the ⋯ menu now; while it runs, the caption says so.
            .let { cap -> sleepLabel(sleepAt, pos)?.let { listOfNotNull(it, cap).joinToString(" · ") } ?: cap },
    )
}

// --- Small pieces ---------------------------------------------------------------------

/** "Sleep 12 min" / "Sleep after this song" while a timer runs; [tick] only re-reads the clock. */
internal fun sleepLabel(at: Long?, @Suppress("UNUSED_PARAMETER") tick: Long = 0): String? = when {
    at == null -> null
    at == Long.MAX_VALUE -> "Sleep after this song"
    else -> "Sleep " + ((at - System.currentTimeMillis()) / 60_000 + 1).coerceAtLeast(1) + " min"
}

/**
 * Where the sound is going, as one icon in the bottom row: phone, headphones, wired or USB. Lit
 * when it's not the phone's own speaker. Tap for the system's output picker.
 */
@Composable
private fun OutputToggle(haze: HazeState) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val flow = remember { com.dopdop.bopdop.playback.AudioPipeline.outputFlow(ctx.applicationContext) }
    val out by flow.collectAsState(remember { com.dopdop.bopdop.playback.AudioPipeline.output(ctx) })
    val icon = when (out.route) {
        "Bluetooth" -> Icons.Rounded.Headphones
        "Wired" -> Icons.Rounded.Headset
        "USB" -> Icons.Rounded.Usb
        else -> Icons.Rounded.PhoneAndroid
    }
    PageToggle(icon, if (out.route == "Speaker") "Playing on this phone" else "Playing on ${out.name}", out.route != "Speaker", haze) {
        com.dopdop.bopdop.playback.AudioPipeline.showOutputSwitcher(ctx)
    }
}

@Composable
private fun MediaCircle(icon: ImageVector, desc: String, haze: HazeState, size: Dp, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(size)
            .bounceClick(0.88f, interactionSource = press, onClick = onClick)
            .mediaGlass(CircleShape, haze, interactionSource = press, strong = true),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, desc, tint = Color.White, modifier = Modifier.size(size * 0.52f))
    }
}

@Composable
private fun CastToggle(haze: HazeState) {
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides Color.White.copy(alpha = 0.92f),
        ) {
            androidx.media3.cast.MediaRouteButton(Modifier.size(44.dp))
        }
    }
}

@Composable
private fun MediaChip(text: String, haze: HazeState) {
    Text(
        text, style = BopType.BodyStrong, color = Bop.OnMedia, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.mediaGlass(RoundedCornerShape(50), haze, emphasis = 1.2f).padding(horizontal = 18.dp, vertical = 10.dp),
    )
}

@Composable
private fun QualityChip(q: StreamQuality, haze: HazeState) {
    val shape = RoundedCornerShape(50)
    Text(
        if (q.hiRes) "Hi-Res · ${q.label}" else q.label, style = BopType.Caption.copy(fontWeight = androidx.compose.ui.text.font.FontWeight(650)),
        color = if (q.hiRes) Color(0xFF2A1F00) else Bop.OnMedia2, maxLines = 1,
        modifier = (if (q.hiRes) Modifier.clip(shape).background(Brush.linearGradient(listOf(Color(0xFFFFE08A), Color(0xFFFFB86B))))
        else Modifier.mediaGlass(shape, haze, emphasis = 0.8f)).padding(horizontal = 14.dp, vertical = 10.dp),
    )
}

@Composable
private fun LikeCircle(t: Track, liked: Boolean, haze: HazeState, app: AppState, size: Dp = 46.dp) {
    var pop by remember { mutableStateOf(false) }
    var bursts by remember { mutableStateOf(0) }
    val s by animateFloatAsState(if (pop) 1.35f else 1f, spring(dampingRatio = 0.35f, stiffness = 700f), finishedListener = { pop = false }, label = "pop")
    val press = remember { MutableInteractionSource() }
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(size).bounceClick(0.85f, interactionSource = press) {
                val now = LibraryStore.toggleLike(t)
                if (now) { pop = true; bursts++ }
                app.toast(if (now) "Added to Liked Songs" else "Removed from Liked Songs")
            }.mediaGlass(CircleShape, haze, interactionSource = press, strong = true),
            contentAlignment = Alignment.Center,
        ) {
            com.dopdop.bopdop.ui.festive.ThemedIcon(
                if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Like",
                tint = if (liked) Bop.Like else Color.White,
                modifier = Modifier.size(22.dp).graphicsLayer { scaleX = s; scaleY = s },
            )
        }
        // Hearts fly out when you like it; at Halloween, candy and embers; at Diwali, marigold petals.
        if (Bop.halloween) com.dopdop.bopdop.ui.festive.HalloweenLikeBurst(bursts, Modifier.requiredSize(120.dp))
        else if (Bop.diwali) com.dopdop.bopdop.ui.festive.DiwaliLikeBurst(bursts, Modifier.requiredSize(120.dp))
        else com.dopdop.bopdop.ui.components.Burst(bursts, Bop.Like, Modifier.requiredSize(120.dp))
    }
}

@Composable
private fun SmallToggle(icon: ImageVector, desc: String, on: Boolean, onClick: () -> Unit) {
    Column(Modifier.size(44.dp).clip(CircleShape).bounceClick(0.85f, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, desc, tint = if (on) Color.White else Color.White.copy(alpha = 0.5f), modifier = Modifier.size(21.dp))
        Box(Modifier.padding(top = 3.dp).size(4.dp).clip(CircleShape).background(if (on) Color.White else Color.Transparent))
    }
}

@Composable
private fun PageToggle(icon: ImageVector, desc: String, on: Boolean, haze: HazeState, onClick: () -> Unit) {
    // No clip before the glass: the glass draws its own circle and rim, and an early clip shaves the rim flat.
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.size(48.dp).bounceClick(0.85f, interactionSource = press, onClick = onClick)
            .then(if (on) Modifier.mediaGlass(CircleShape, haze, emphasis = 1.6f, interactionSource = press, strong = true) else Modifier.clip(CircleShape)),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, desc, tint = if (on) Bop.MediaAccent else Bop.OnMedia, modifier = Modifier.size(24.dp)) }
}

/** Compact "now playing" line shown above lyrics and the queue. */
@Composable
private fun SongHeader(t: Track, app: AppState, haze: HazeState) {
    val lib by LibraryStore.state.collectAsState()
    Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Artwork(t.artwork, Modifier.size(54.dp).bounceClick { app.nowPlayingPage = NowPlayingPage.ART }, corner = 14.dp, size = 300, elevation = 10.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            com.dopdop.bopdop.ui.components.MarqueeText(t.title, BopType.Headline, Bop.OnMedia)
            Text(t.artist, style = BopType.Body, color = Bop.OnMedia2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        // Same size and right edge as the lyrics toolbar buttons under it, so they form one column.
        LikeCircle(t, t.id in lib.likedIds, haze, app, size = 40.dp)
    }
}
