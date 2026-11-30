package com.dopdop.bopdop.ui.player

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.ManageSearch
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.rounded.Check
import com.dopdop.bopdop.ui.festive.ThemedIcon as Icon
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.derivedStateOf
import com.dopdop.bopdop.data.lyrics.LyricsTranslate
import com.dopdop.bopdop.data.lyrics.Romanize
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.isSpecified
import com.dopdop.bopdop.data.MusicRepository
import com.dopdop.bopdop.data.model.LyricLine
import com.dopdop.bopdop.data.model.Lyrics
import com.dopdop.bopdop.data.model.Track
import com.dopdop.bopdop.data.lyrics.LyricOffsets
import com.dopdop.bopdop.data.model.LyricWord
import com.dopdop.bopdop.playback.PlayerConnection
import com.dopdop.bopdop.ui.components.bounceClick
import com.dopdop.bopdop.ui.components.shimmer
import com.dopdop.bopdop.ui.glass.ArtPalette
import com.dopdop.bopdop.ui.glass.LocalReduceMotion
import com.dopdop.bopdop.ui.theme.Bop
import com.dopdop.bopdop.ui.theme.BopType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

private sealed interface LyricState {
    data object Loading : LyricState
    data object None : LyricState
    data class Ready(val l: Lyrics) : LyricState
}

// Rebuilt only when the app font changes, not on every access.
private var lyricFrom: androidx.compose.ui.text.TextStyle? = null
private var lyricStyle = androidx.compose.ui.text.TextStyle.Default
private val LyricStyle: androidx.compose.ui.text.TextStyle get() {
    val base = BopType.Lyric
    if (base !== lyricFrom) { lyricFrom = base; lyricStyle = base.copy(fontSize = 27.sp, lineHeight = 34.sp, fontWeight = FontWeight(760)) }
    return lyricStyle
}

/** Tight tracking suits Latin display type but makes Devanagari/Gurmukhi measure wide and wrap early, and breaks joined Arabic letters. */
internal fun androidx.compose.ui.text.TextStyle.forScript(text: String) = when {
    // Urdu in Nastaliq, its own style: it slants and stacks, so it needs far more room between lines.
    com.dopdop.bopdop.data.lyrics.UrduRoman.isUrdu(text) -> copy(
        fontFamily = com.dopdop.bopdop.ui.theme.Nastaliq, letterSpacing = 0.sp,
        fontWeight = if ((fontWeight?.weight ?: 400) >= 600) FontWeight(700) else FontWeight(400),
        lineHeight = if (fontSize.isSpecified) (fontSize.value * 2.1f).sp else lineHeight,
    )
    Romanize.hasIndic(text) || isRtl(text) -> copy(letterSpacing = 0.sp)
    else -> this
}

/** Urdu, Arabic, Hebrew, Persian…: the first letter with a direction decides. */
internal fun isRtl(text: String): Boolean {
    for (c in text) when (Character.getDirectionality(c)) {
        Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return true
        Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return false
    }
    return false
}

/**
 * Right-to-left lines read from the right edge; their translation sits under them on the same side.
 * Each text keeps its own direction, so an English translation's "?" stays at its end.
 */
internal fun androidx.compose.ui.text.TextStyle.aligned(rtl: Boolean) =
    copy(textAlign = if (rtl) TextAlign.Right else TextAlign.Left, textDirection = TextDirection.Content)

/** Soft fade at the top and bottom so lines dissolve instead of being cut. */
private fun Modifier.edgeFade(): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            Brush.verticalGradient(0f to Color.Transparent, 0.10f to Color.Black, 0.80f to Color.Black, 1f to Color.Transparent),
            blendMode = BlendMode.DstIn,
        )
    }

enum class LyricMode(val label: String) { ORIGINAL("Original"), ROMANIZED("Romanized") }

/**
 * How lyrics are shown; kept for the session so it carries across songs. The translation is its
 * own switch, so it can sit under the original or the romanized lines.
 */
/** Lyrics ink: white over the cover; at a pixel festival its cream, with its accent for the glow. */
private val LyricInk get() = if (Bop.pixel) Bop.OnMedia else Color.White
private val LyricGlow get() = if (Bop.pixel) Bop.MediaAccent else Color.White

object LyricPrefs {
    var mode by mutableStateOf(LyricMode.ORIGINAL)
    var translate by mutableStateOf(false)
}

@Composable
fun LyricsView(t: Track, palette: ArtPalette, modifier: Modifier = Modifier, immersive: Boolean = false) {
    val version by com.dopdop.bopdop.data.lyrics.LyricsApi.version.collectAsState()
    val app = com.dopdop.bopdop.ui.LocalApp.current
    val state by produceState<LyricState>(LyricState.Loading, t.id, version) {
        value = MusicRepository.lyrics(t)?.let { LyricState.Ready(it) } ?: LyricState.None
    }
    var selecting by remember(t.id) { mutableStateOf(false) }
    val selected = remember(t.id) { mutableStateListOf<Int>() }
    var card by remember(t.id) { mutableStateOf<List<String>?>(null) }
    var timing by remember(t.id) { mutableStateOf(false) }
    Box(modifier.fillMaxWidth()) {
        when (val s = state) {
            LyricState.Loading -> Column(Modifier.padding(horizontal = 26.dp, vertical = 30.dp)) {
                repeat(5) {
                    Box(Modifier.fillMaxWidth(0.45f + (it % 3) * 0.18f).height(28.dp).shimmer(10.dp))
                    Spacer(Modifier.height(20.dp))
                }
            }
            LyricState.None -> Column(Modifier.fillMaxSize().padding(30.dp), verticalArrangement = Arrangement.Center) {
                BreathingDots(active = true, modifier = Modifier.padding(bottom = 18.dp))
                Text("No lyrics for this one", style = LyricStyle.copy(fontSize = 26.sp), color = LyricInk.copy(alpha = 0.9f))
                Text("Just feel it.", style = BopType.Headline, color = LyricInk.copy(alpha = 0.55f))
                Text(
                    "Search lyrics", style = BopType.BodyStrong, color = Color(0xFF15161B),
                    modifier = Modifier.padding(top = 18.dp).clip(RoundedCornerShape(50)).background(LyricInk)
                        .bounceClick { app.sheet = com.dopdop.bopdop.ui.Sheet.LyricsSearch(t) }.padding(horizontal = 18.dp, vertical = 10.dp),
                )
            }
            is LyricState.Ready -> {
                val texts = remember(s.l) { if (s.l.isSynced) s.l.synced.map { it.text } else s.l.plain.orEmpty().trim().lines() }
                // Anything not already in Latin letters can be shown romanized: Hindi, Tamil, Korean, Japanese…
                val indic = remember(texts) { texts.any(Romanize::canRomanize) }
                val mode = LyricPrefs.mode.takeIf { it != LyricMode.ROMANIZED || indic } ?: LyricMode.ORIGINAL
                // Japanese reads properly (kanji, word breaks, particles) once the dictionary has run;
                // until then, and for every other script, the quick transliteration shows.
                val romanized by produceState(
                    remember(texts, indic) { if (!indic) texts else Romanize.isJapanese(texts).let { jp -> texts.map { Romanize.line(it, jp) } } },
                    texts, indic, mode,
                ) {
                    if (indic && mode == LyricMode.ROMANIZED && Romanize.isJapanese(texts)) {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { Romanize.japanese(texts) }?.let { value = it }
                    }
                }
                val translating = LyricPrefs.translate
                val translated by produceState<List<String?>>(emptyList(), t.id, translating) {
                    if (translating) value = runCatching { LyricsTranslate.translate(t.id, texts) }.getOrDefault(emptyList())
                }
                val main: (Int) -> String = { i -> if (mode == LyricMode.ROMANIZED) romanized[i] else texts[i] }
                val sub: (Int) -> String? = { i ->
                    if (!translating) null
                    else translated.getOrNull(i)?.takeIf { !it.equals(texts[i].trim(), ignoreCase = true) && !it.equals(romanized[i].trim(), ignoreCase = true) }
                }
                val toggle: (Int) -> Unit = { i -> if (i in selected) selected.remove(i) else if (selected.size < 5) selected.add(i) }
                Column(Modifier.fillMaxSize()) {
                    androidx.compose.animation.AnimatedVisibility(
                        !immersive || selecting || timing,
                        enter = androidx.compose.animation.expandVertically() + androidx.compose.animation.fadeIn(),
                        exit = androidx.compose.animation.shrinkVertically() + androidx.compose.animation.fadeOut(),
                    ) {
                        LyricControls(t.id, indic, mode, translating, selecting, timing && s.l.isSynced, s.l.isSynced, onTiming = { timing = !timing },
                            onSearch = { app.sheet = com.dopdop.bopdop.ui.Sheet.LyricsSearch(t) }) { selecting = !selecting; selected.clear() }
                    }
                    Box(Modifier.weight(1f)) {
                        if (s.l.isSynced) SyncedLyrics(s.l.synced, t, main, sub, selecting, selected, toggle, immersive = immersive && !selecting && !timing)
                        else PlainLyrics(texts, main, sub, "unsynced · drifts with the song", selecting, selected, toggle)
                    }
                    if (selecting) LyricShareBar(selected.size, onCancel = { selecting = false; selected.clear() }) {
                        card = selected.sorted().map(main)
                    }
                }
            }
        }
    }
    card?.let { lines -> LyricCardDialog(t, palette, lines) { card = null; selecting = false; selected.clear() } }
}

/**
 * One compact toolbar over the lyrics: a small segmented switch (Original / Romanized, only when
 * there is something to romanize) with translate, timing and share buttons on the right. Labels
 * never wrap: at large font sizes the switch scrolls sideways instead. Opening timing swaps the
 * switch for a stepper in the same row (− value +), so the lyrics never get pushed down.
 * "Wrong lyrics?" sits here too, not only after the last line: for each song it shows as a labelled
 * pill for a few seconds, then folds into a search button. With the Original / Romanized switch in
 * the row it is the button from the start, so the switch keeps its room.
 */
@Composable
private fun LyricControls(trackId: String, indic: Boolean, mode: LyricMode, translating: Boolean, selecting: Boolean, timing: Boolean, synced: Boolean,
                          onTiming: () -> Unit, onSearch: () -> Unit, onShare: () -> Unit) {
    var hint by remember(trackId) { mutableStateOf(true) }
    androidx.compose.runtime.LaunchedEffect(trackId) { kotlinx.coroutines.delay(6_000); hint = false }
    // Lined up under the song header: starts at its cover; the last button sits right under its heart.
    Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).padding(end = 10.dp)) {
            androidx.compose.animation.AnimatedContent(timing, label = "lyricBar") { t ->
                if (t) LyricTiming(trackId) else if (indic) Row(
                    Modifier.clip(RoundedCornerShape(50)).horizontalScroll(rememberScrollState())
                        .background(LyricInk.copy(alpha = 0.12f)).padding(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LyricMode.entries.forEach { m ->
                        val on = m == mode
                        Text(
                            m.label, style = BopType.Caption.copy(fontWeight = FontWeight(600)), color = if (on) Color(0xFF15161B) else LyricInk.copy(alpha = 0.85f),
                            maxLines = 1, softWrap = false,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) LyricInk else Color.Transparent)
                                .bounceClick { LyricPrefs.mode = m }.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }
        if (!timing) {
            androidx.compose.animation.AnimatedContent(hint && !indic, label = "wrongLyrics") { labelled ->
                if (labelled) Row(
                    Modifier.height(40.dp).clip(RoundedCornerShape(50)).background(LyricInk.copy(alpha = 0.12f))
                        .border(1.dp, LyricInk.copy(alpha = 0.16f), RoundedCornerShape(50)).bounceClick(onClick = onSearch).padding(start = 11.dp, end = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.ManageSearch, null, tint = LyricInk, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Wrong lyrics?", style = BopType.Caption.copy(fontWeight = FontWeight(600)), color = LyricInk, maxLines = 1, softWrap = false)
                }
                else BarIcon(Icons.Rounded.ManageSearch, "Wrong lyrics? Search", false, onSearch)
            }
            Spacer(Modifier.width(10.dp))
            BarIcon(Icons.Rounded.Translate, if (translating) "Hide translation" else "Translate lyrics", translating) { LyricPrefs.translate = !translating }
            Spacer(Modifier.width(10.dp))
        }
        if (synced) BarIcon(if (timing) Icons.Rounded.Check else Icons.Rounded.Timer, if (timing) "Done" else "Lyrics timing", timing, onTiming)
        Spacer(Modifier.width(10.dp))
        BarIcon(Icons.Rounded.IosShare, "Share lyrics", selecting, onShare)
    }
}

@Composable
private fun BarIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, on: Boolean, onClick: () -> Unit) = Box(
    Modifier.size(40.dp).clip(CircleShape).background(if (on) LyricInk else LyricInk.copy(alpha = 0.12f))
        .border(1.dp, LyricInk.copy(alpha = if (on) 0f else 0.16f), CircleShape).bounceClick(onClick = onClick),
    contentAlignment = Alignment.Center,
) { Icon(icon, desc, tint = if (on) Color(0xFF15161B) else LyricInk, modifier = Modifier.size(18.dp)) }

/**
 * Nudge this song's lyrics, in the toolbar: − when the words run ahead of the singing, + when
 * they lag. Saved for the song; tap the value to reset it.
 */
@Composable
private fun LyricTiming(trackId: String) {
    val off = LyricOffsets.of(trackId)
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(LyricInk.copy(alpha = 0.12f)).padding(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        @Composable
        fun Step(label: String, desc: String, onClick: () -> Unit) = Box(
            Modifier.size(28.dp).clip(CircleShape).background(LyricInk.copy(alpha = 0.14f)).bounceClick(onClick = onClick)
                .semantics { contentDescription = desc },
            contentAlignment = Alignment.Center,
        ) { Text(label, style = BopType.BodyStrong, color = LyricInk) }
        Step("−", "Lyrics later") { LyricOffsets.nudge(trackId, -LyricOffsets.STEP) }
        Text(
            LyricOffsets.label(off), style = BopType.Caption.copy(fontWeight = FontWeight(600)), color = LyricInk,
            modifier = Modifier.width(78.dp).bounceClick { LyricOffsets.set(trackId, 0) }, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Step("+", "Lyrics sooner") { LyricOffsets.nudge(trackId, LyricOffsets.STEP) }
    }
}

@Composable
private fun LyricShareBar(count: Int, onCancel: () -> Unit, onShare: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (count == 0) "Tap lines to share (up to 5)" else "$count selected", style = BopType.Body, color = LyricInk.copy(alpha = 0.8f), modifier = Modifier.weight(1f))
        Text("Cancel", style = BopType.BodyStrong, color = LyricInk.copy(alpha = 0.7f), modifier = Modifier.bounceClick(onClick = onCancel).padding(10.dp))
        Text(
            "Share card", style = BopType.BodyStrong, color = Color(0xFF15161B),
            modifier = Modifier.clip(RoundedCornerShape(50)).background(LyricInk.copy(alpha = if (count > 0) 1f else 0.4f))
                .bounceClick { if (count > 0) onShare() }.padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }
}

/** Unsynced lyrics drift down with the song's progress; a touch pauses the drift for a few seconds. */
@Composable
private fun PlainLyrics(
    lines: List<String>, main: (Int) -> String, sub: (Int) -> String?, source: String,
    selecting: Boolean, selected: List<Int>, onToggle: (Int) -> Unit,
) {
    val scroll = rememberScrollState()
    var touchedAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(scroll.isScrollInProgress) { if (scroll.isScrollInProgress) touchedAt = System.currentTimeMillis() }
    LaunchedEffect(Unit) {
        while (true) {
            delay(900)
            val d = PlayerConnection.duration
            if (d <= 0 || !PlayerConnection.isPlaying.value || System.currentTimeMillis() - touchedAt < 5000 || scroll.isScrollInProgress) continue
            val f = ((PlayerConnection.position.toFloat() / d - 0.08f) / 0.84f).coerceIn(0f, 1f)
            scroll.animateScrollTo((scroll.maxValue * f).toInt(), tween(900))
        }
    }
    Column(Modifier.fillMaxSize().edgeFade().verticalScroll(scroll).padding(horizontal = 26.dp, vertical = 40.dp)) {
        Text("LYRICS · $source", style = BopType.Micro, color = LyricInk.copy(alpha = 0.5f))
        Spacer(Modifier.height(16.dp))
        lines.forEachIndexed { i, line ->
            if (line.isBlank()) { Spacer(Modifier.height(24.dp)); return@forEachIndexed }
            val picked = i in selected
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(if (picked) LyricInk.copy(alpha = 0.18f) else Color.Transparent)
                    .then(if (selecting) Modifier.bounceClick(0.98f) { onToggle(i) } else Modifier)
                    .padding(vertical = 3.dp, horizontal = if (selecting) 8.dp else 0.dp),
            ) {
                val rtl = isRtl(main(i))
                Text(main(i), style = LyricStyle.copy(fontSize = 24.sp, lineHeight = 32.sp).forScript(main(i)).aligned(rtl), color = LyricInk.copy(alpha = 0.9f), modifier = Modifier.fillMaxWidth())
                sub(i)?.let { Text(it, style = BopType.Headline.forScript(it).aligned(rtl), color = LyricInk.copy(alpha = 0.55f), modifier = Modifier.fillMaxWidth()) }
            }
        }
        Spacer(Modifier.height(160.dp))
    }
}

/** One rendered row: a lyric, or an instrumental gap shown as breathing dots. */
private data class LyricRow(val start: Long, val end: Long, val text: String, val src: Int) {
    val isGap get() = text.isBlank() || text == "♪"
}

private fun rowsOf(lines: List<LyricLine>): List<LyricRow> {
    val out = mutableListOf<LyricRow>()
    val first = lines.firstOrNull()?.timeMs ?: 0
    if (first > 4000) out += LyricRow(0, first, "", -1)
    lines.forEachIndexed { i, l ->
        val end = lines.getOrNull(i + 1)?.timeMs ?: (l.timeMs + 6000)
        if (l.text.isBlank() && end - l.timeMs < 2500) return@forEachIndexed // too short to show dots
        out += LyricRow(l.timeMs, end, l.text, i)
    }
    return out
}

/**
 * Apple-style synced lyrics:
 * - the active line fills word by word as it is sung (glow on the sung words);
 * - lines glide with springs whose stiffness falls off below the active line,
 *   so the block "trails" like a ribbon;
 * - distance blur, past lines dimmer than upcoming ones;
 * - drag to browse, it settles back after a moment; tap any line to jump.
 *
 * Kept smooth by keeping per-frame work small: the lyric clock is read only where it's needed (the
 * line being sung and the instrumental dots), so the list itself recomposes only when the active line
 * changes; motion, fade, scale and blur all live in each row's graphics layer; lines well off screen
 * aren't drawn while the lyrics follow the song.
 */
@Composable
private fun SyncedLyrics(
    lines: List<LyricLine>, t: Track, main: (Int) -> String, sub: (Int) -> String?,
    selecting: Boolean, selected: List<Int>, onToggle: (Int) -> Unit, immersive: Boolean = false,
) {
    val rows = remember(lines) { rowsOf(lines) }
    // Full screen: bigger words, and the line being sung sits higher in the middle, for focus.
    val focus by animateFloatAsState(if (immersive) 1f else 0f, tween(700, easing = androidx.compose.animation.core.FastOutSlowInEasing), label = "lyricFocus")
    val reduce = LocalReduceMotion.current
    val playing by PlayerConnection.isPlaying.collectAsState()
    // The song's own lyric timing nudge moves everything (see LyricOffsets).
    val pos = produceState(0L, t.id, playing) {
        // The lyrics' own steady clock. The player's reported position is an estimate that gets
        // corrected in small jumps (and, while moving onto an add-on copy, the muted player seeks to
        // line up): followed directly, a small step back flicked the highlight to the line above for a
        // moment. This clock runs at the playback speed, drifts gently toward the reported position,
        // never steps back, and jumps only for a real seek or skip. Paused, it checks a few times a
        // second instead of every frame.
        var clock = -1L
        var lastFrame = 0L
        while (true) {
            if (!playing) {
                val raw = PlayerConnection.position + 150 + LyricOffsets.of(t.id)
                if (clock < 0 || kotlin.math.abs(raw - clock) > 40) clock = raw
                value = clock; lastFrame = 0L
                delay(200)
                continue
            }
            androidx.compose.runtime.withFrameMillis { now ->
                val raw = PlayerConnection.position + 150 + LyricOffsets.of(t.id)
                if (clock < 0 || kotlin.math.abs(raw - clock) > 2_000) clock = raw
                else {
                    val dt = if (lastFrame > 0) ((now - lastFrame).coerceIn(0, 100) * com.dopdop.bopdop.data.LibraryStore.settings.playbackSpeed).toLong() else 0L
                    val ahead = clock + dt
                    clock = maxOf(clock, ahead + ((raw - ahead) * 0.08f).toLong())
                }
                lastFrame = now
                value = clock
            }
        }
    }
    // Derived once for the list, so a line only redraws when these change, not on every frame of the clock.
    val active by remember(rows) { derivedStateOf { rows.indexOfLast { it.start <= pos.value }.coerceAtLeast(0) } }
    // The next line, in the half-second before it's sung (it warms up), else -1.
    val soonIndex by remember(rows) { derivedStateOf { (active + 1).takeIf { rows.getOrNull(it)?.let { r -> r.start - pos.value in 0..500 } == true } ?: -1 } }
    val tops = remember(rows) { mutableStateMapOf<Int, Float>() }
    val user = remember { Animatable(0f) }
    var lastDrag by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    // Browsing (dragging, or not yet settled back): every line sharp and drawn. Read in draw only.
    val browsing = remember { derivedStateOf { dragging || user.value != 0f } }
    val scope = rememberCoroutineScope()
    // Each row's direction, worked out once (instrumental dots follow the next sung line's side).
    val rtlRows = remember(rows, main) {
        val out = BooleanArray(rows.size)
        var next: Boolean? = null
        for (i in rows.indices.reversed()) {
            val r = rows[i]
            if (!r.isGap && r.src >= 0) next = isRtl(main(r.src))
            out[i] = next ?: false
        }
        // Dots after the last sung line take its side.
        val last = out.indices.lastOrNull { !rows[it].isGap }
        if (last != null) for (i in last + 1 until rows.size) out[i] = out[last]
        out
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    // One blur per distance, made once (blurs are only drawn on Android 12+).
    val blurs = remember(density) {
        if (Build.VERSION.SDK_INT >= 31) Array(5) { d -> if (d == 0) null else with(density) { (d * 0.7f).dp.toPx() }.let { r -> BlurEffect(r, r, TileMode.Clamp) } }
        else arrayOfNulls<BlurEffect>(5)
    }

    LaunchedEffect(lastDrag, dragging) {
        if (dragging || lastDrag == 0L) return@LaunchedEffect
        delay(2800)
        user.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 120f))
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().clipToBounds().edgeFade()
            .pointerInput(rows) {
                detectVerticalDragGestures(
                    onDragStart = { dragging = true },
                    onDragEnd = { dragging = false; lastDrag = System.currentTimeMillis() },
                    onDragCancel = { dragging = false; lastDrag = System.currentTimeMillis() },
                ) { change, d -> change.consume(); scope.launch { user.snapTo(user.value + d) } }
            },
    ) {
        val viewH = constraints.maxHeight.toFloat()
        val anchor = constraints.maxHeight * (0.26f + 0.08f * focus)
        val target = anchor - (tops[active] ?: 0f)
        Column(
            Modifier.fillMaxWidth().wrapContentHeight(align = Alignment.Top, unbounded = true).padding(horizontal = 24.dp),
        ) {
            rows.forEachIndexed { i, row ->
                val dist = i - active
                // Lines below the active one respond a little later — a ribbon, not a slab.
                val stiffness = if (reduce) 1000f else (230f - dist.coerceIn(0, 8) * 18f)
                val y = animateFloatAsState(target, spring(dampingRatio = 0.84f, stiffness = stiffness), label = "ly$i")
                val on = i == active
                // The next line warms up in the half-second before it's sung, so the eye gets there in time.
                val soon = i == soonIndex
                val alpha = animateFloatAsState(
                    when { on -> 1f; soon -> 0.78f; dist < 0 -> 0.32f; else -> (0.55f - dist * 0.06f).coerceAtLeast(0.26f) }, tween(420), label = "la$i",
                )
                val scale = animateFloatAsState(
                    when { on -> 1f; dist < 0 -> 0.94f; else -> 0.955f },
                    if (reduce) spring(stiffness = 1000f) else spring(dampingRatio = if (on) 0.5f else 0.8f, stiffness = if (on) 320f else 220f), label = "ls$i",
                )
                val blur = if (on) null else blurs[abs(dist).coerceAtMost(4)]
                // Off screen right now (by where it actually is, moving or not): not drawn, nor blurred.
                val rtl = rtlRows[i]
                Box(
                    Modifier
                        .fillMaxWidth()
                        // Layout position only (before the layer's own movement), written when it changes.
                        .onPlaced { val top = it.positionInParent().y; if (tops[i] != top) tops[i] = top }
                        .graphicsLayer {
                            translationY = y.value + user.value
                            scaleX = scale.value; scaleY = scale.value
                            transformOrigin = TransformOrigin(if (rtl) 1f else 0f, 0.5f)
                            val still = !browsing.value
                            val top = (tops[i] ?: 0f) + y.value + user.value; val off = top + size.height < 0f || top > viewH; this.alpha = if (off) 0f else alpha.value; if (off) { renderEffect = null; clip = false; return@graphicsLayer }
                            renderEffect = if (still) blur else null
                            clip = still && blur != null
                        }
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (row.src in selected) LyricInk.copy(alpha = 0.18f) else Color.Transparent)
                        .bounceClick(0.98f) {
                            if (selecting) { if (!row.isGap) onToggle(row.src) }
                            else { scope.launch { user.snapTo(0f) }; PlayerConnection.seekTo((row.start - LyricOffsets.of(t.id)).coerceAtLeast(0)) }
                        }
                        .padding(vertical = if (row.isGap) 14.dp else 10.dp),
                ) {
                    if (row.isGap) Box(Modifier.fillMaxWidth(), contentAlignment = if (rtl) Alignment.CenterEnd else Alignment.CenterStart) {
                        BreathingDots(active = on, progress = { ((pos.value - row.start).toFloat() / (row.end - row.start).coerceAtLeast(1)).coerceIn(0f, 1f) }, rtl = rtl)
                    }
                    else Column(Modifier.fillMaxWidth().padding(horizontal = if (selecting) 8.dp else 0.dp)) {
                        val text = main(row.src)
                        val style = remember(text, rtl, immersive, on, LyricStyle) {
                            LyricStyle.forScript(text).aligned(rtl).copy(
                                shadow = if (on) Shadow(LyricGlow.copy(alpha = 0.45f), Offset.Zero, 22f) else null,
                                // One step up when full screen starts (an animated size would re-measure every line, every frame).
                                fontSize = LyricStyle.fontSize * (if (immersive) 1.14f else 1f), lineHeight = LyricStyle.lineHeight * (if (immersive) 1.14f else 1f),
                            )
                        }
                        if (on && !selecting) SungLine(text, lines.getOrNull(row.src)?.words.orEmpty(), row, pos, style, lift = !reduce)
                        else Text(text, style = style, color = LyricInk, modifier = Modifier.fillMaxWidth())
                        sub(row.src)?.let {
                            Text(
                                it, style = BopType.Headline.copy(fontWeight = FontWeight(560)).forScript(it).aligned(rtl), color = LyricInk.copy(alpha = 0.6f),
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
            val app = com.dopdop.bopdop.ui.LocalApp.current
            Text((if (lines.any { it.words.isNotEmpty() }) "Word-synced lyrics" else "Synced lyrics") + " · Wrong lyrics? Search", style = BopType.Caption, color = LyricInk.copy(alpha = 0.45f),
                modifier = Modifier.graphicsLayer { translationY = target + user.value }.bounceClick { app.sheet = com.dopdop.bopdop.ui.Sheet.LyricsSearch(t) }.padding(vertical = 6.dp))
            Spacer(Modifier.height(420.dp))
        }
    }
}

/** The line being sung: the only text that follows the clock frame by frame. */
@Composable
private fun SungLine(text: String, words: List<LyricWord>, row: LyricRow, pos: androidx.compose.runtime.State<Long>, style: androidx.compose.ui.text.TextStyle, lift: Boolean) {
    // Word-timed and shown as written: each word lights up when it's sung.
    val wordTimed = remember(words, text) { words.isNotEmpty() && words.joinToString("") { it.text } == text }
    val p = pos.value
    Text(
        if (wordTimed) karaokeWords(words, p, row.end, lift)
        else karaoke(text, ((p - row.start).toFloat() / (row.end - row.start).coerceIn(600, 9000)).coerceIn(0f, 1f), lift),
        style = style, color = LyricInk, modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * How a word looks at fill [p] (0 → 1): it brightens, rises a touch and glows while it's being
 * sung, then settles a little lower once it's done, so the line ripples along with the voice.
 */
private fun sungWord(p: Float, lift: Boolean): SpanStyle {
    val singing = if (p <= 0f || p >= 1f) 0f else kotlin.math.sin(p * Math.PI.toFloat())
    return SpanStyle(
        // At a festival the word being sung glows in its gold (or pumpkin) and settles back to cream.
        color = if (Bop.pixel) androidx.compose.ui.graphics.lerp(LyricInk.copy(alpha = 0.42f + 0.58f * p), Bop.MediaAccent, singing)
            else LyricInk.copy(alpha = 0.42f + 0.58f * p),
        baselineShift = if (lift) androidx.compose.ui.text.style.BaselineShift(0.035f * p + 0.03f * singing) else null,
        shadow = if (singing > 0.05f) Shadow(LyricGlow.copy(alpha = 0.55f * singing), Offset.Zero, 26f * singing) else null,
    )
}

/** Word-timed lines: each word fills over its own sung span, from its start to the next word's. */
private fun karaokeWords(words: List<LyricWord>, pos: Long, lineEnd: Long, lift: Boolean): AnnotatedString = buildAnnotatedString {
    words.forEachIndexed { i, w ->
        val end = words.getOrNull(i + 1)?.timeMs ?: minOf(lineEnd, w.timeMs + 1200)
        val p = ((pos - w.timeMs).toFloat() / (end - w.timeMs).coerceAtLeast(120)).coerceIn(0f, 1f)
        fillWord(w.text, p, lift)
    }
}

/**
 * Scripts whose letters stand alone (Latin, Cyrillic, Greek). Devanagari, Arabic, Thai and the like
 * join letters and marks into one shape; coloured piece by piece they fall apart (च◌ा◌ँद), so those
 * words light up whole.
 */
private fun letterByLetter(word: String): Boolean = word.all { ch ->
    if (ch.isWhitespace() || !ch.isLetter() && Character.getType(ch) != Character.NON_SPACING_MARK.toInt() && Character.getType(ch) != Character.COMBINING_SPACING_MARK.toInt()) true
    else when (Character.UnicodeScript.of(ch.code)) {
        Character.UnicodeScript.LATIN, Character.UnicodeScript.CYRILLIC, Character.UnicodeScript.GREEK -> Character.getType(ch) != Character.NON_SPACING_MARK.toInt()
        else -> false
    }
}

/**
 * One word at fill [p]: done and not-yet words in one style each, the word being sung lit letter by
 * letter (a soft edge a couple of letters wide), so the light sweeps through it with the voice.
 */
private fun AnnotatedString.Builder.fillWord(word: String, p: Float, lift: Boolean) {
    if (p <= 0f || p >= 1f || word.length <= 1 || !letterByLetter(word)) { withStyle(sungWord(p, lift)) { append(word) }; return }
    val letters = word.trimEnd().length.coerceAtLeast(1)
    val edge = p * (letters + 2) - 1f
    word.forEachIndexed { k, ch ->
        val lp = (edge - k).coerceIn(0f, 1f)
        // Each letter brightens on its own; the word's lift and glow follow the word as a whole.
        withStyle(sungWord(p, lift).copy(color = sungWord(if (k < letters) lp else p, lift).color)) { append(ch) }
    }
}

private val WORD = Regex("\\S+\\s*")

/** Words light up in sequence; the word being sung ramps from dim to full. */
private fun karaoke(text: String, frac: Float, lift: Boolean): AnnotatedString = buildAnnotatedString {
    val total = text.length.coerceAtLeast(1)
    // Lines are usually sung a bit faster than their slot — finish the sweep at 85%.
    val sung = (frac / 0.85f).coerceAtMost(1f) * total
    var i = 0
    WORD.findAll(text).forEach { m ->
        val start = m.range.first; val end = m.range.last + 1
        if (start > i) append(text.substring(i, start))
        val p = ((sung - start) / (end - start).coerceAtLeast(1)).coerceIn(0f, 1f)
        fillWord(m.value, p, lift)
        i = end
    }
    if (i < text.length) append(text.substring(i))
}

/** Three dots that breathe; during an instrumental gap they fill one by one. Only the active set animates. */
@Composable
private fun BreathingDots(active: Boolean, modifier: Modifier = Modifier, progress: () -> Float = { 0f }, rtl: Boolean = false) {
    val breath = if (active) rememberInfiniteTransition(label = "dots")
        .animateFloat(0.88f, 1.12f, infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Reverse), label = "b") else null
    Row(modifier.graphicsLayer { val sc = breath?.value ?: 1f; scaleX = sc; scaleY = sc; transformOrigin = TransformOrigin(if (rtl) 1f else 0f, 0.5f) }, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        // Right-to-left songs fill their dots from the right, like their words.
        (if (rtl) (2 downTo 0) else (0..2)).forEach { k ->
            // Read while drawing: the fill moves every frame without recomposing anything.
            Box(Modifier.size(13.dp).clip(CircleShape).drawBehind {
                val fill = if (active) ((progress() * 3f) - k).coerceIn(0f, 1f) else 0f
                drawRect(LyricInk.copy(alpha = if (active) 0.35f + 0.65f * fill else 0.3f))
            })
        }
    }
}
