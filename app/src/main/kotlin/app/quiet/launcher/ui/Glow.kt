package app.quiet.launcher.ui

import android.content.Context
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.quiet.launcher.LauncherModel
import app.quiet.launcher.Screen
import app.quiet.launcher.data.GlowArt
import app.quiet.launcher.data.GlowColours
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.math.roundToInt

/* Colour from what's on (DESIGN §8): a soft glow from the bottom edge, tinted by what's focused. */

const val GLOW_HEIGHT = 680
/** Focus has to rest this long before the glow changes, so fast scrolling doesn't flicker. */
const val GLOW_WAIT_MS = 250L
const val GLOW_FADE_MS = 600
/** Controls has nothing with art of its own: the now-playing glow sits on the right. */
const val GLOW_X_CONTROLS = 0.72f
/** Under the focused item, but never closer to the sides than this. */
val GLOW_X_RANGE = 0.15f..0.85f

/** Peak alpha per theme. */
fun glowAlpha(dark: Boolean) = if (dark) 0.32f else 0.50f

/** The glow on screen: a clamped colour (opaque RGB) at [alpha], centred at [x] (0..1 of the width). */
data class Glow(val rgb: Int, val x: Float, val alpha: Float)

/** Below this spread between the strongest and weakest channel (of 255) a colour is a grey: no hue to show. */
private const val MIN_CHROMA = 16

/**
 * [rgb] clamped for the theme. Dark: saturation ≥ 45 %, lightness 30–45 %. Light: saturation ≥ 60 %, lightness
 * 72–82 %, so a light glow is never dark. Then, while text.secondary would read below 4.5:1 over the glow's peak
 * (DESIGN §11), the lightness moves toward the background within its range, then the saturation down to its minimum.
 * Null for a grey, which has no hue to clamp.
 */
fun clampGlow(rgb: Int, dark: Boolean): Int? {
    val ch = intArrayOf((rgb shr 16) and 0xFF, (rgb shr 8) and 0xFF, rgb and 0xFF)
    if (ch.max() - ch.min() < MIN_CHROMA) return null
    val hsl = FloatArray(3).also { ColorUtils.colorToHSL(rgb, it) }
    val sMin = if (dark) 0.45f else 0.60f
    val lMin = if (dark) 0.30f else 0.72f
    val lMax = if (dark) 0.45f else 0.82f
    val lSafe = if (dark) lMin else lMax
    var s = hsl[1].coerceAtLeast(sMin)
    var l = hsl[2].coerceIn(lMin, lMax)
    fun colour() = ColorUtils.HSLToColor(floatArrayOf(hsl[0], s, l))
    fun readable() = textContrastOver(colour(), dark) >= 4.5
    while (!readable() && l != lSafe) l = if (dark) (l - 0.01f).coerceAtLeast(lSafe) else (l + 0.01f).coerceAtMost(lSafe)
    while (!readable() && s > sMin) s = (s - 0.01f).coerceAtLeast(sMin)
    return colour()
}

/**
 * Contrast of text.secondary, the theme's faintest text, over [rgb] at the glow's peak on the background: mixed at the
 * exact alpha and rounded to 8 bits, as the screen shows it.
 */
fun textContrastOver(rgb: Int, dark: Boolean): Double {
    val theme = if (dark) DarkColors else LightColors
    val a = glowAlpha(dark)
    val bg = theme.background.toArgb()
    fun mix(shift: Int) = (((rgb shr shift) and 0xFF) * a + ((bg shr shift) and 0xFF) * (1 - a)).roundToInt()
    val over = (0xFF shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    return ColorUtils.calculateContrast(theme.textSecondary.toArgb(), over)
}

/** What the glow takes its colour from, and the focused slot it belongs to: any move restarts the wait. */
data class GlowSource(val art: GlowArt, val slot: String)

/**
 * DESIGN §8, in order: the focused item's art (a favourite's or an app's banner, a Continue item's artwork, else its
 * app's banner; the mini player's artwork), else on Controls the now-playing artwork, else nothing.
 */
fun glowSource(m: LauncherModel, screen: Screen = m.screen.value): GlowSource? = when (screen) {
    Screen.Home -> {
        val h = m.home
        when (h.focusedRow()) {
            HomeRow.Favourites -> h.focusedFavIndex().let { i ->
                h.favourites().getOrNull(i)?.let { GlowSource(GlowArt.App(it.packageName), "fav $i") }
            }
            HomeRow.Continue -> h.focusedContIndex().let { i ->
                m.continueWatching.value.getOrNull(i)?.let {
                    GlowSource(it.artworkUri?.let(GlowArt::Link) ?: GlowArt.App(it.packageName), "continue $i")
                }
            }
            HomeRow.Mini -> m.nowPlaying.value?.artwork?.let { GlowSource(GlowArt.Image(it), "mini") }
        }
    }
    Screen.Apps -> m.apps.apps.value.getOrNull(m.appsScreen.index)?.let { GlowSource(GlowArt.App(it.packageName), "app ${m.appsScreen.index}") }
    Screen.Update -> null
    Screen.Controls -> m.nowPlaying.value?.artwork?.let { GlowSource(GlowArt.Image(it), "playing") }
}

/** The glow's state; one per process, in [LauncherModel]. */
class GlowState(context: Context) {
    val colours = GlowColours(context)
    /** Where colours are extracted (package manager, content resolver, network, pixels); tests run it in place. */
    var work: CoroutineContext = Dispatchers.IO
    /** What's drawn; null = no glow. */
    var shown by mutableStateOf<Glow?>(null)

    /** The focused item on each screen (two are composed during a slide), and the layer, to place the glow under it. */
    internal val anchors = HashMap<Screen, LayoutCoordinates>()
    internal var layer: LayoutCoordinates? = null

    /** Where the glow goes on [screen], as a fraction of the width. */
    fun x(screen: Screen): Float {
        if (screen == Screen.Controls) return GLOW_X_CONTROLS
        val a = anchors[screen]?.takeIf { it.isAttached }
        val l = layer?.takeIf { it.isAttached && it.size.width > 0 }
        val x = if (a == null || l == null) 0.5f
            else runCatching { l.localBoundingBoxOf(a, clipBounds = false).center.x / l.size.width }.getOrDefault(0.5f)
        return x.coerceIn(GLOW_X_RANGE)
    }
}

/** Marks the focused item of [screen], so the glow sits under it. */
fun Modifier.glowAnchor(m: LauncherModel, screen: Screen, focused: Boolean): Modifier =
    if (focused) onGloballyPositioned { m.glow.anchors[screen] = it } else this

/**
 * The glow layer, behind all content (DESIGN §8): 680 px tall, pinned to the bottom. Off unless Controls › Appearance
 * › Colour from what's on is on. A change waits until focus rests for 250 ms, then crossfades over 600 ms.
 */
@Composable
fun GlowLayer(m: LauncherModel) {
    val g = m.glow
    val on = m.prefs.settings.collectAsStateWithLifecycle().value.colourFromWhatsOn
    val screen by m.screen.collectAsStateWithLifecycle()
    // Everything glowSource reads, so the source follows it (the focus state itself is Compose state).
    m.apps.apps.collectAsStateWithLifecycle().value
    m.continueWatching.collectAsStateWithLifecycle().value
    m.nowPlaying.collectAsStateWithLifecycle().value
    val dark = LocalColors.current.isDark
    val source = if (on) glowSource(m, screen) else null

    // The model outlives the activity: don't keep its layout nodes (and with them the activity) after it's gone.
    DisposableEffect(g) { onDispose { g.anchors.clear(); g.layer = null } }
    LaunchedEffect(source, dark) {
        delay(GLOW_WAIT_MS)
        val rgb = source?.let { withContext(g.work) { g.colours.of(it.art) } }
        g.shown = rgb?.let { clampGlow(it, dark) }?.let { Glow(it, g.x(screen), glowAlpha(dark)) }
    }

    Box(Modifier.fillMaxSize().onGloballyPositioned { g.layer = it }, contentAlignment = Alignment.BottomStart) {
        Crossfade(g.shown, Modifier.fillMaxWidth().height(GLOW_HEIGHT.dp), tween(GLOW_FADE_MS, easing = LinearEasing), label = "glow") { glow ->
            if (glow != null) Canvas(Modifier.fillMaxSize()) { drawGlow(glow) }
        }
    }
}

/** CSS `radial-gradient(70% 70% at x% 100%, colour@alpha, colour@0 72%)` over the whole layer. */
private fun DrawScope.drawGlow(g: Glow) {
    val rx = size.width * 0.7f
    val ry = size.height * 0.7f
    if (rx <= 0f || ry <= 0f) return
    val centre = Offset(size.width * g.x, size.height)
    val c = Color(g.rgb)
    val brush = Brush.radialGradient(0f to c.copy(alpha = g.alpha), 0.72f to c.copy(alpha = 0f), center = centre, radius = rx)
    // A circle of radius rx, squashed to the ellipse's height around the bottom edge.
    val k = rx / ry
    scale(1f, 1f / k, pivot = centre) {
        drawRect(brush, topLeft = Offset(0f, size.height * (1 - k)), size = Size(size.width, size.height * k))
    }
}
