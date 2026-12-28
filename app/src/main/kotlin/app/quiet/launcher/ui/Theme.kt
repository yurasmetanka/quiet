package app.quiet.launcher.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.quiet.launcher.R

/*
 * Design tokens: every colour, type size, spacing value and timing (docs/DESIGN.md says what each is for).
 *
 * Units: the whole UI runs with a Density where 1.dp == 1 design px on the 1920x1080 canvas
 * (see QuietCanvas in QuietRoot.kt), so every number here is copied straight from the spec.
 */

@Immutable
data class QuietColors(
    val isDark: Boolean,
    val background: Color,
    val textPrimary: Color,
    val textStrong: Color,
    val textSecondary: Color,
    val hairline: Color,
    val border: Color,
    val selectedBg: Color,
    val focusBg: Color,
    val focusText: Color,
    val focusTextSecondary: Color,
    val focusRing: Color,
    val accent: Color,
)

val DarkColors = QuietColors(
    isDark = true,
    background = Color(0xFF000000),
    textPrimary = Color(0xFFEDEDED),
    textStrong = Color(0xFFFFFFFF),
    textSecondary = Color(0xFF8C8C8C),
    hairline = Color(0xFF262626),
    border = Color(0xFF3A3A3A),
    selectedBg = Color(0xFF161616),
    focusBg = Color(0xFFEEEEEE),
    focusText = Color(0xFF0A0A0A),
    focusTextSecondary = Color(0xFF4A4A4A),
    focusRing = Color(237, 237, 237, (0.18f * 255).toInt()),
    accent = Color(0xFFA8C7BF),
)

val LightColors = QuietColors(
    isDark = false,
    background = Color(0xFFE7E3DA),
    textPrimary = Color(0xFF1D1B18),
    textStrong = Color(0xFF12110F),
    textSecondary = Color(0xFF5C5850),
    hairline = Color(0xFFD3CEC4),
    border = Color(0xFFBDB7AC),
    selectedBg = Color(0xFFDAD5CB),
    focusBg = Color(0xFF1D1B18),
    focusText = Color(0xFFF2EFE9),
    focusTextSecondary = Color(0xFFB3ADA3),
    focusRing = Color(29, 27, 24, (0.14f * 255).toInt()),
    accent = Color(0xFF2F6457),
)

val LocalColors = staticCompositionLocalOf { DarkColors }

/** [target], with every colour crossfading over [Motion.THEME_MS] when the theme changes (DESIGN §9.7). */
@Composable
fun animateColors(target: QuietColors): QuietColors = target.copy(
    background = target.background.crossfade(),
    textPrimary = target.textPrimary.crossfade(),
    textStrong = target.textStrong.crossfade(),
    textSecondary = target.textSecondary.crossfade(),
    hairline = target.hairline.crossfade(),
    border = target.border.crossfade(),
    selectedBg = target.selectedBg.crossfade(),
    focusBg = target.focusBg.crossfade(),
    focusText = target.focusText.crossfade(),
    focusTextSecondary = target.focusTextSecondary.crossfade(),
    focusRing = target.focusRing.crossfade(),
    accent = target.accent.crossfade(),
)

@Composable
private fun Color.crossfade(): Color =
    animateColorAsState(this, tween(Motion.THEME_MS, easing = LinearEasing), label = "theme").value

/** Manrope variable font (OFL), one Font entry per weight the design uses. */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val Manrope = FontFamily(
    listOf(200, 300, 400, 500, 600).map { w ->
        Font(
            R.font.manrope,
            weight = FontWeight(w),
            variationSettings = FontVariation.Settings(FontVariation.weight(w)),
        )
    }
)

/** Weights 300..500 in steps of 20, so a favourite's weight can move with its size on focus (DESIGN §5.4). */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val ManropeFocusWeights = FontFamily(
    (300..500 step 20).map { w ->
        Font(R.font.manrope, weight = FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
    }
)

fun quietText(
    size: Int,
    weight: Int = 400,
    tracking: TextUnit = TextUnit.Unspecified,
    tabular: Boolean = false,
    lineHeight: Float? = null,
) = TextStyle(
    fontFamily = Manrope,
    fontSize = size.sp,
    fontWeight = FontWeight(weight),
    letterSpacing = tracking,
    fontFeatureSettings = if (tabular) "tnum" else null,
    lineHeight = lineHeight?.let { (size * it).sp } ?: TextUnit.Unspecified,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = if (lineHeight != null) LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both) else null,
)

/** Type scale (DESIGN §5.2). */
object Type {
    val clock = quietText(248, 200, (-0.045).em, tabular = true, lineHeight = 1.0f)
    val pageTitle = quietText(56, 300, (-0.02).em, lineHeight = 1.1f)
    val detailTitle = quietText(52, 300, (-0.02).em, lineHeight = 1.1f)
    val nowPlayingTitle = quietText(64, 300, (-0.02).em, lineHeight = 1.1f)
    val artist = quietText(30, 300)
    val mediaTime = quietText(21, 400, tabular = true)
    val favouriteFocused = quietText(76, 500, (-0.02).em, lineHeight = 1.0f)
    val favourite = quietText(46, 300, lineHeight = 1.0f)
    val weather = quietText(32, 300)
    val menuItem = quietText(32, 400)
    val rowLabel = quietText(30, 400)
    val appName = quietText(30, 300)
    val continueTitle = quietText(30, 400)
    val headerTitle = quietText(30, 500)
    val time = quietText(30, 500, tabular = true)
    val rowValue = quietText(26, 400)
    val track = quietText(24, 400)
    val date = quietText(24, 400)
    val description = quietText(22, 400)
    val hint = quietText(22, 400)
    val meta = quietText(21, 400)
    val keyHint = quietText(21, 400)
    val rowSub = quietText(20, 400)
    val sectionLabel = quietText(20, 500, 0.16.em)
    val keycap = quietText(17, 400)
    val miniLabel = quietText(16, 500, 0.16.em)
}

/** Motion. Kept short on purpose: motion only where it explains a change. */
object Motion {
    val easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    const val SCREEN_MS = 320
    const val FOCUS_MS = 140
    const val THEME_MS = 1000
    const val DIM_MS = 2000
    /** Pixel shift: slow enough to go unnoticed (DESIGN §9.5). */
    const val SHIFT_MS = 2000
}

/** Layout constants (DESIGN §4), in design px == dp. */
object Space {
    const val SAFE_X = 120
    const val HEADER_TOP = 56
    const val FOOTER_BOTTOM = 56
    const val HEADER_HEIGHT = 52
}
