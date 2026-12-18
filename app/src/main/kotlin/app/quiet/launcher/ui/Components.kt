package app.quiet.launcher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Plain text in the Quiet type system. One-line with ellipsis by default (DESIGN §10 truncation). */
@Composable
fun QText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
) {
    BasicText(
        text = text,
        style = style.copy(color = color),
        modifier = modifier,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        softWrap = maxLines > 1,
    )
}

/** UPPERCASE section label, 20/500, tracking 0.16em, secondary. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    QText(text.uppercase(), Type.sectionLabel, LocalColors.current.textSecondary, modifier)
}

enum class Chevron { Up, Down, Left, Right }

/** Outline chevron drawn with a 1.8 px stroke in [color]. */
@Composable
fun ChevronIcon(dir: Chevron, color: Color, size: Dp = 22.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val s = w * 0.28f
        val c = Offset(w / 2, w / 2)
        val pts = when (dir) {
            Chevron.Up -> listOf(Offset(c.x - s, c.y + s / 2), c.copy(y = c.y - s / 2), Offset(c.x + s, c.y + s / 2))
            Chevron.Down -> listOf(Offset(c.x - s, c.y - s / 2), c.copy(y = c.y + s / 2), Offset(c.x + s, c.y - s / 2))
            Chevron.Left -> listOf(Offset(c.x + s / 2, c.y - s), c.copy(x = c.x - s / 2), Offset(c.x + s / 2, c.y + s))
            Chevron.Right -> listOf(Offset(c.x - s / 2, c.y - s), c.copy(x = c.x + s / 2), Offset(c.x - s / 2, c.y + s))
        }
        val stroke = 1.8.dp.toPx()
        drawLine(color, pts[0], pts[1], stroke, StrokeCap.Round)
        drawLine(color, pts[1], pts[2], stroke, StrokeCap.Round)
    }
}

/** Edge hint: "^ Controls", "v All apps" (DESIGN §7.2). Never focusable. */
@Composable
fun EdgeHint(text: String, dir: Chevron, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        ChevronIcon(dir, c.textSecondary)
        Spacer(Modifier.width(10.dp))
        QText(text, Type.hint, c.textSecondary)
    }
}

/** Keycap + label (DESIGN §7.1). */
@Composable
fun KeyHint(key: String, label: String) {
    val c = LocalColors.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .border(1.dp, c.border, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 2.dp)
        ) { QText(key, Type.keycap, c.textPrimary) }
        Spacer(Modifier.width(12.dp))
        QText(label, Type.keyHint, c.textSecondary)
    }
}

@Composable
fun KeyHints(vararg hints: Pair<String, String>, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(40.dp), verticalAlignment = Alignment.CenterVertically) {
        hints.forEach { (k, l) -> KeyHint(k, l) }
    }
}

/** The focus underline: the only short line under text anywhere in the UI (DESIGN §5.4). */
@Composable
fun FocusUnderline(width: Dp, height: Dp, visible: Boolean, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    Box(
        modifier
            .size(width, height)
            .background(if (visible) c.accent else Color.Transparent, RoundedCornerShape(2.dp))
    )
}

/** Continue-watching progress ring: 20x20, r 8, stroke 2.5, from 12 o'clock clockwise (DESIGN §6.1). */
@Composable
fun ProgressRing(fraction: Float, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    Canvas(modifier.size(20.dp)) {
        val stroke = 2.5.dp.toPx()
        val r = 8.dp.toPx()
        val tl = Offset(center.x - r, center.y - r)
        val sz = Size(r * 2, r * 2)
        drawArc(c.border, 0f, 360f, false, tl, sz, style = Stroke(stroke))
        drawArc(c.textSecondary, -90f, 360f * fraction.coerceIn(0f, 1f), false, tl, sz, style = Stroke(stroke, cap = StrokeCap.Round))
    }
}

/** A small accent dot (apps on Home, "Ready" inputs). */
@Composable
fun Dot(size: Dp, color: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(size).background(color, RoundedCornerShape(50)))
}

/** Filled media glyphs (the only filled icons, DESIGN §5.3). */
enum class MediaGlyph { Play, Pause, Previous, Next }

@Composable
fun MediaIcon(glyph: MediaGlyph, color: Color, size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        fun tri(x0: Float, x1: Float) = androidx.compose.ui.graphics.Path().apply {
            moveTo(x0, 0f); lineTo(x1, h / 2); lineTo(x0, h); close()
        }
        fun triLeft(x0: Float, x1: Float) = androidx.compose.ui.graphics.Path().apply {
            moveTo(x1, 0f); lineTo(x0, h / 2); lineTo(x1, h); close()
        }
        when (glyph) {
            MediaGlyph.Play -> drawPath(tri(w * 0.15f, w * 0.95f), color)
            MediaGlyph.Pause -> {
                drawRect(color, Offset(w * 0.18f, 0f), Size(w * 0.22f, h))
                drawRect(color, Offset(w * 0.60f, 0f), Size(w * 0.22f, h))
            }
            MediaGlyph.Next -> {
                drawPath(tri(0f, w * 0.78f), color)
                drawRect(color, Offset(w * 0.8f, 0f), Size(w * 0.16f, h))
            }
            MediaGlyph.Previous -> {
                drawRect(color, Offset(w * 0.04f, 0f), Size(w * 0.16f, h))
                drawPath(triLeft(w * 0.22f, w), color)
            }
        }
    }
}

@Composable
fun PlayPauseGlyph(playing: Boolean, color: Color, size: Dp) =
    MediaIcon(if (playing) MediaGlyph.Pause else MediaGlyph.Play, color, size)
