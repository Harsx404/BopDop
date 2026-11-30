package com.dopdop.bopdop.ui.festive

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.dopdop.bopdop.data.ThemePack
import com.dopdop.bopdop.ui.theme.Bop
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * An applied theme pack's backdrop behind every screen: the window colour, then the picture
 * covering the screen, anchored to the bottom (where packs keep their scenery, leaving the middle
 * quiet for content). Pixel-art packs are scaled without smoothing.
 */
@Composable
fun PackBackground(pack: ThemePack, modifier: Modifier = Modifier, dark: Boolean = Bop.dark) {
    val file = pack.backdropFile(dark)
    val image = remember(file?.path, pack.version) { file?.let(ThemePack::decode) }
    val base = Bop.Pearl
    Canvas(modifier) {
        drawRect(base)
        val img = image ?: return@Canvas
        val s = max(size.width / img.width, size.height / img.height)
        val w = img.width * s; val h = img.height * s
        drawImage(img, dstOffset = IntOffset(((size.width - w) / 2).roundToInt(), (size.height - h).roundToInt()),
            dstSize = IntSize(w.roundToInt(), h.roundToInt()), filterQuality = if (pack.pixel) FilterQuality.None else FilterQuality.Low)
    }
}

/**
 * Now Playing's strip from a theme pack: its scenery standing across the bottom of the cover, the
 * art fading first into the strip's ground colour so the buildings have something to stand on.
 */
@Composable
fun PackPlayerHorizon(pack: ThemePack, modifier: Modifier = Modifier) {
    val file = pack.horizonFile()
    val strip = remember(file?.path, pack.version) { file?.let(ThemePack::decode) }
    val ground = pack.horizonGround ?: Color(0xFF15161B)
    Canvas(modifier) {
        val img = strip ?: return@Canvas
        val s = size.width / img.width
        val h = img.height * s
        val top = size.height - h
        drawRect(Brush.verticalGradient(0f to Color.Transparent, 1f to ground.copy(alpha = 0.92f), startY = top - h * 0.2f, endY = size.height),
            Offset(0f, top - h * 0.2f), Size(size.width, h * 1.2f))
        drawImage(img, dstOffset = IntOffset(0, top.roundToInt()), dstSize = IntSize(size.width.roundToInt(), h.roundToInt()),
            filterQuality = if (pack.pixel) FilterQuality.None else FilterQuality.Low)
    }
}
