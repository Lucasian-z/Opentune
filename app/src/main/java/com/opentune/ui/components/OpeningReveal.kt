package com.opentune.ui.components

import android.graphics.drawable.AdaptiveIconDrawable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.exp
import kotlin.math.ln
import kotlinx.coroutines.delay

/** Plays once per launch of the app, not each time the screen is rebuilt. */
object Opening {
    var played = false
}

/** The splash's black, which the system splash screen and the icon use too. */
val OPENING_FIELD = Color.Black

/** The middle of the icon, in [MARK_VIEWPORT] units. */
private val MARK_CENTRE = Offset(MARK_VIEWPORT / 2f, MARK_VIEWPORT / 2f)

/**
 * The opening: the launcher icon that's chosen (Settings › App icon) takes over from the system
 * splash at the same size, settles with a glint of light across it, then the screen dives into
 * it: the icon, round as the splash draws it, turns into a window onto the app, outlined in the
 * icon's own light, and rushes toward you until the app fills the screen, as if flying through
 * the logo. The app behind the window never moves: it is simply revealed. [onDive] reports the
 * dive, 0 to 1, so the app behind can come forward as it's revealed. Its motion is driven by the
 * drawn frames themselves, each frame counting for at most a frame and a half of time: when the
 * app is busy and a frame comes late, the opening slows down instead of freezing and leaping — it
 * breathes through the busy moments at the app's start, and runs at full speed the rest of the
 * time. [onDone] removes this. [icon] is the chosen icon unless one is given.
 *
 * The icon is drawn from its own artwork (its layer bitmaps), never from a mark drawn in code, so
 * what the opening shows is the icon the launcher and the system splash show.
 */
@Composable
internal fun OpeningReveal(onDive: (Float) -> Unit, onDone: () -> Unit, icon: com.opentune.ui.settings.AppIcon? = null) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val disc = remember { Path().apply { addOval(Rect(MARK_CENTRE, DISC_RADIUS)) } }
    val look = remember(icon) {
        val chosen = icon ?: runCatching { com.opentune.ui.settings.AppIcon.selected(context) }.getOrDefault(com.opentune.ui.settings.AppIcon.Classic)
        runCatching { openingLook(context, chosen, with(density) { 240.dp.roundToPx() }) }.getOrNull()
    }
    val settle = remember { Animatable(0f) }
    val dive = remember { Animatable(0f) }
    val done by rememberUpdatedState(onDone)
    val report by rememberUpdatedState(onDive)
    LaunchedEffect(Unit) {
        runPhase(settle, SETTLE_MS, CubicBezierEasing(0.2f, 0f, 0f, 1f))
        delay(HOLD_MS)
        // Through the icon the camera gathers speed.
        runPhase(dive, DIVE_MS, CubicBezierEasing(0.6f, 0f, 0.85f, 0.35f)) { report(it) }
        report(1f)
        done()
    }
    Canvas(
        Modifier
            .fillMaxSize()
            // Its own layer, so the window cut through it shows the app below.
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
    ) {
        val d = dive.value
        val st = settle.value
        // The system splash draws the 108-unit icon 240dp across; start exactly there.
        val base = 240.dp.toPx() / MARK_VIEWPORT
        // The icon grows a touch as it settles and never comes back: the dive continues straight
        // from that size, so the whole opening is one motion with no false start in it.
        val breathe = 1f + 0.05f * st
        val s = base * breathe * exp(ln(ZOOM) * d * d)
        val window = smooth(0.04f, 0.28f, d)
        val fade = 1f - smooth(0.8f, 1f, d)
        // The icon's field gives way to the black field as it opens, so what's left around the
        // window is the dark the app comes out of.
        val discFade = 1f - smooth(0.2f, 0.6f, d)
        // The edge is in the icon's own light against its field, and turns white as the field
        // gives way to black.
        val rimColor = lerp(Color.White, look?.rim ?: Color.White, discFade)
        // An edge that stays the same width on screen however big the icon gets.
        val rim = Stroke(width = RIM.toPx() / s)

        drawRect(OPENING_FIELD, alpha = fade)
        translate(center.x - MARK_VIEWPORT / 2f * s, center.y - MARK_VIEWPORT / 2f * s) {
            scale(s, s, pivot = Offset.Zero) {
                val full = IntSize(MARK_VIEWPORT.toInt(), MARK_VIEWPORT.toInt())
                // The icon at the splash's size, round as the splash shows it: its field, then the
                // artwork, cropped to that same circle however far it goes on underneath.
                clipPath(disc) {
                    look?.background?.let { bg -> drawImage(bg, dstSize = full, alpha = discFade, filterQuality = FilterQuality.Medium) }
                    look?.foreground?.let { fg -> drawImage(fg, dstSize = full, alpha = 1f - window, filterQuality = FilterQuality.Medium) }
                    // A band of light that runs across the icon once as it settles.
                    if (st in 0.05f..0.98f && d == 0f) {
                        val x = -30f + 170f * st
                        drawRect(
                            Brush.linearGradient(
                                listOf(Color(0x00FFFFFF), Color(0xC0FFFFFF), Color(0x00FFFFFF)),
                                start = Offset(x - 7f, 40f),
                                end = Offset(x + 7f, 76f),
                            ),
                            size = Size(MARK_VIEWPORT, MARK_VIEWPORT),
                        )
                    }
                }
                // Then the icon becomes a window onto the app.
                if (window > 0f) {
                    drawCircle(Color.Black, DISC_RADIUS, center = MARK_CENTRE, alpha = window, blendMode = BlendMode.DstOut)
                }
                // Its edge outlines the window, so the way in shows even when the app behind is as
                // dark as the field around it.
                val rimAlpha = fade * smooth(0.02f, 0.2f, d)
                if (rimAlpha > 0f) {
                    drawCircle(rimColor, DISC_RADIUS, center = MARK_CENTRE, alpha = rimAlpha, style = rim)
                }
            }
        }
    }
}

/** The chosen icon as the opening draws it: its layers at the splash's size, and the colour of its edge. */
private class OpeningLook(
    val background: ImageBitmap?,
    val foreground: ImageBitmap,
    val rim: Color,
)

private fun openingLook(context: android.content.Context, icon: com.opentune.ui.settings.AppIcon, px: Int): OpeningLook? {
    fun layer(d: android.graphics.drawable.Drawable?): android.graphics.Bitmap? {
        if (d == null) return null
        val bitmap = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, px, px)
        d.draw(android.graphics.Canvas(bitmap))
        return bitmap
    }
    val drawable = context.resources.getDrawable(icon.resource, context.theme)
    val adaptive = drawable as? AdaptiveIconDrawable
    // A flat icon has no layers of its own: it is the whole icon.
    val foreground = layer(adaptive?.foreground ?: drawable) ?: return null
    return OpeningLook(
        background = layer(adaptive?.background)?.asImageBitmap(),
        foreground = foreground.asImageBitmap(),
        // The edge takes the colour of the artwork's light (the note and the glow on its orbit).
        rim = brightInk(foreground) ?: Color.White,
    )
}

/** The colour of the artwork's lit parts, sampled on a grid: the note, and the light on its orbit. */
private fun brightInk(bitmap: android.graphics.Bitmap): Color? {
    var r = 0L; var g = 0L; var b = 0L; var n = 0
    val step = (bitmap.width / 96).coerceAtLeast(1)
    for (y in 0 until bitmap.height step step) for (x in 0 until bitmap.width step step) {
        val p = bitmap.getPixel(x, y)
        if (android.graphics.Color.alpha(p) < 200) continue
        val red = android.graphics.Color.red(p); val green = android.graphics.Color.green(p); val blue = android.graphics.Color.blue(p)
        if (0.2126f * red + 0.7152f * green + 0.0722f * blue < 170f) continue
        r += red; g += green; b += blue; n++
    }
    return if (n == 0) null else Color((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
}

/**
 * Advances [target] over [ms] of counted frame time: each drawn frame
 * adds its real length, capped, so a late frame slows the phase instead
 * of skipping it forward.
 */
private suspend fun runPhase(target: Animatable<Float, AnimationVector1D>, ms: Int, easing: Easing, onProgress: (Float) -> Unit = {}) {
    var progress = 0f
    var last = -1L
    while (progress < 1f) {
        val t = withFrameNanos { it }
        if (last >= 0) progress += (t - last).coerceAtMost(25_000_000L).toFloat() / (ms * 1_000_000f)
        last = t
        target.snapTo(easing.transform(progress.coerceAtMost(1f)))
        onProgress(target.value)
    }
    target.snapTo(1f)
}

private fun smooth(from: Float, to: Float, x: Float): Float {
    val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** The width of the light around the icon. */
private val RIM = 2.5.dp
private const val SETTLE_MS = 620
private const val HOLD_MS = 60L
private const val DIVE_MS = 900
/** How many times its size the icon grows to by the end of the dive, enough for it to fill the screen. */
private const val ZOOM = 90f
/** The splash's round mask: 160dp of the 240dp icon, in [MARK_VIEWPORT] units. */
private const val DISC_RADIUS = 36f
