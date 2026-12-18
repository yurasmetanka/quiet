package app.quiet.launcher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.Image
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.quiet.launcher.LauncherModel
import app.quiet.launcher.Screen
import app.quiet.launcher.controls.LIVING_ROOM
import app.quiet.launcher.controls.allCategories
import kotlin.math.abs
import kotlin.math.roundToInt

/* ---------- Model: categories and the row types of DESIGN §6.2 ---------- */

sealed interface DetailRow {
    val label: String
    val sub: String?
    /** What focus follows when the rows change under it (e.g. a Home Assistant entity id). */
    val key: String get() = label
}

/** Value row. With [options], OK swaps the rows for a picker (DESIGN §6.2.1); otherwise OK runs [onOk]. */
data class ValueRow(
    override val label: String,
    val value: String,
    override val sub: String? = null,
    val options: List<String>? = null,
    val selected: Int = -1,
    val onPick: (Int) -> Unit = {},
    val onOk: (() -> Unit)? = null,
    val chevron: Boolean = true,
) : DetailRow

data class ToggleRow(
    override val label: String,
    val on: Boolean,
    override val sub: String? = null,
    override val key: String = label,
    val onToggle: () -> Unit,
) : DetailRow

/** Watch from input: status on the right, "Ready" in accent with a dot (DESIGN §6.2 item 2). [dim]: an empty port. */
data class StatusRow(
    override val label: String,
    override val sub: String?,
    val status: String,
    val ready: Boolean,
    val dim: Boolean = false,
    val onOk: () -> Unit,
) : DetailRow

/** ← → change by 10% (DESIGN §6.2). [value] is 0..1; [text] is shown on the right. OK runs [onOk], if any. */
data class SliderRow(
    override val label: String,
    val value: Float,
    val onChange: (Float) -> Unit,
    override val sub: String? = null,
    val text: String = "${(value * 100).roundToInt()}%",
    val onOk: (() -> Unit)? = null,
    override val key: String = label,
) : DetailRow

/** − and + around a value; ← → step (DESIGN §6.2). */
data class StepperRow(
    override val label: String,
    val value: String,
    val onStep: (Int) -> Unit,
    override val sub: String? = null,
    override val key: String = label,
) : DetailRow

/** "Scenes" pills, each focusable with ← →. */
data class PillsRow(
    override val label: String,
    val pills: List<String>,
    val onPick: (Int) -> Unit,
    override val sub: String? = null,
) : DetailRow

/** Previous / play-pause / next round buttons (Now playing). */
data class MediaButtonsRow(
    val playing: Boolean,
    val onPrevious: () -> Unit,
    val onPlayPause: () -> Unit,
    val onNext: () -> Unit,
    override val label: String = "",
    override val sub: String? = null,
) : DetailRow

data class Category(
    val id: String,
    val title: String,
    val icon: ImageVector,
    /** Line under the detail title. */
    val description: String?,
    val rows: List<DetailRow>,
    /** Custom content between the description and the rows (Now playing's title and progress). */
    val header: (@Composable () -> Unit)? = null,
    /** The detail panel's title, when it isn't [title] ("Nothing playing"). */
    val heading: String = title,
)

/* ---------- State + keys ---------- */

class ControlsState(private val m: LauncherModel) {
    var catIndex by mutableIntStateOf(-1)
    var inDetail by mutableStateOf(false)
    var rowIndex by mutableIntStateOf(0)
    /** Focused pill or media button inside a row. */
    var subIndex by mutableIntStateOf(0)
    /** The value row whose picker is open, the focused option, and the first option on screen. */
    var picker by mutableStateOf<ValueRow?>(null)
    var pickerIndex by mutableIntStateOf(0)
    var pickerTop by mutableIntStateOf(0)
    /** First detail row drawn: a long list (a whole house of lights) scrolls to keep the focused row in view. */
    var rowFirst by mutableIntStateOf(0)
    /** Key of the focused row: a refresh can add, drop or reorder rows, and focus stays on the same device. */
    private var rowKey by mutableStateOf<String?>(null)

    /** The focused row in [rows]: the one with the remembered key if it's still there (the nearest), else the same position. */
    fun focusedRow(rows: List<DetailRow>): Int {
        if (rows.isEmpty()) return 0
        val i = rowIndex.coerceIn(0, rows.size - 1)
        if (rows[i].key == rowKey) return i
        return rows.indices.filter { rows[it].key == rowKey }.minByOrNull { abs(it - i) } ?: i
    }

    /** Built fresh on every call from current data (categories live in the controls package). */
    fun categories(): List<Category> = allCategories(m)

    fun currentIndex(cats: List<Category>): Int {
        if (catIndex < 0) {
            val last = m.prefs.settings.value.lastCategory
            catIndex = cats.indexOfFirst { it.id == last }.coerceAtLeast(0)
        }
        return catIndex.coerceIn(0, (cats.size - 1).coerceAtLeast(0))
    }

    fun onKey(d: Dpad) {
        val cats = categories()
        if (cats.isEmpty()) { if (d == Dpad.Back || d == Dpad.Down) m.go(Screen.Home); return }
        val ci = currentIndex(cats)
        val cat = cats[ci]
        picker?.let { p -> pickerKey(d, p); return }
        // The rows went away under focus (e.g. playback stopped, Home Assistant unreachable): back on the category.
        inDetail = inDetail(cat)
        if (!inDetail) {
            when (d) {
                Dpad.Up -> if (ci > 0) selectCat(ci - 1, cats)
                Dpad.Down -> if (ci < cats.size - 1) selectCat(ci + 1, cats) else m.go(Screen.Home)
                Dpad.Right, Dpad.Ok -> if (cat.rows.isNotEmpty()) {
                    inDetail = true; rowIndex = 0; subIndex = cat.rows[0].firstSub(); rowFirst = 0; rowKey = cat.rows[0].key
                }
                Dpad.Back -> m.go(Screen.Home)
                else -> Unit
            }
            return
        }
        val rows = cat.rows
        rowIndex = focusedRow(rows)
        val row = rows[rowIndex]
        when (d) {
            Dpad.Up -> if (rowIndex > 0) { rowIndex--; subIndex = rows[rowIndex].firstSub() }
            Dpad.Down -> if (rowIndex < rows.size - 1) { rowIndex++; subIndex = rows[rowIndex].firstSub() }
            Dpad.Back -> inDetail = false
            Dpad.Left, Dpad.Right -> {
                val dir = if (d == Dpad.Left) -1 else 1
                val handled = when (row) {
                    is SliderRow -> { row.onChange((row.value + 0.1f * dir).coerceIn(0f, 1f)); true }
                    is StepperRow -> { row.onStep(dir); true }
                    is PillsRow -> moveSub(dir, row.pills.size)
                    is MediaButtonsRow -> moveSub(dir, 3)
                    else -> false
                }
                if (!handled && d == Dpad.Left) inDetail = false
            }
            Dpad.Ok, Dpad.LongOk -> when (row) {
                is ValueRow -> if (row.options != null) {
                    picker = row; pickerIndex = row.selected.coerceIn(0, (row.options.size - 1).coerceAtLeast(0))
                    pickerTop = (pickerIndex - PICKER_ROWS + 1).coerceAtLeast(0)
                } else row.onOk?.invoke()
                is ToggleRow -> row.onToggle()
                is StatusRow -> row.onOk()
                is SliderRow -> row.onOk?.invoke()
                is PillsRow -> row.onPick(subIndex.coerceAtMost(row.pills.size - 1))
                is MediaButtonsRow -> when (subIndex) { 0 -> row.onPrevious(); 1 -> row.onPlayPause(); else -> row.onNext() }
                else -> Unit
            }
        }
        rowKey = rows[rowIndex].key
        rowFirst = firstVisible(rows, rowIndex, rowFirst)
    }

    /** Whether focus is in [cat]'s detail list; false once the list is empty, whatever [inDetail] says. */
    fun inDetail(cat: Category?) = inDetail && !cat?.rows.isNullOrEmpty()

    /** Where focus lands inside a row: the media buttons start on play/pause, the main action. */
    private fun DetailRow.firstSub() = if (this is MediaButtonsRow) 1 else 0

    /** ← on the first pill/button leaves the list; returns whether the key was used inside the row. */
    private fun moveSub(dir: Int, n: Int): Boolean {
        val to = subIndex + dir
        if (to < 0) return false
        subIndex = to.coerceAtMost(n - 1)
        return true
    }

    private fun pickerKey(d: Dpad, p: ValueRow) {
        val n = p.options!!.size
        when (d) {
            Dpad.Up -> pickerIndex = (pickerIndex - 1).coerceAtLeast(0)
            Dpad.Down -> pickerIndex = (pickerIndex + 1).coerceIn(0, (n - 1).coerceAtLeast(0))
            Dpad.Ok -> { if (n > 0) p.onPick(pickerIndex); picker = null }
            Dpad.Back, Dpad.Left -> picker = null
            else -> Unit
        }
        // Long pickers (a TV's picture styles) show PICKER_ROWS options at a time and follow the focus.
        pickerTop = pickerTop.coerceIn((pickerIndex - PICKER_ROWS + 1).coerceAtLeast(0), pickerIndex)
    }

    companion object {
        /** As many picker options as fit between the detail title and the footer. */
        const val PICKER_ROWS = 6
    }

    private fun selectCat(i: Int, cats: List<Category>) {
        catIndex = i
        m.prefs.update { it.copy(lastCategory = cats[i].id) }
    }
}

/* ---------- UI ---------- */

@Composable
fun ControlsScreen(m: LauncherModel) {
    val c = LocalColors.current
    // Collect everything categories read, so the screen recomposes when it changes.
    m.prefs.settings.collectAsStateWithLifecycle().value
    m.nowPlaying.collectAsStateWithLifecycle().value
    m.mediaAccess.collectAsStateWithLifecycle().value
    m.controlsVersion.collectAsStateWithLifecycle().value
    m.tv.collectAsStateWithLifecycle().value
    m.inputs.collectAsStateWithLifecycle().value
    m.wifi.collectAsStateWithLifecycle().value
    m.livingRoom.collectAsStateWithLifecycle().value
    val s = m.controls
    val cats = s.categories()
    val ci = s.currentIndex(cats)
    val inDetail = s.inDetail(cats.getOrNull(ci))
    // Focus that fell back to the category stays there, even if the rows come back.
    SideEffect { if (!inDetail) s.inDetail = false }
    // Home Assistant is asked only while Living room is on screen.
    val livingShown = cats.getOrNull(ci)?.id == LIVING_ROOM
    DisposableEffect(livingShown) {
        m.livingRoomShown.value = livingShown
        onDispose { m.livingRoomShown.value = false }
    }
    val now = rememberNow()
    val ctx = androidx.compose.ui.platform.LocalContext.current

    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Space.SAFE_X.dp).offset(y = Space.HEADER_TOP.dp).height(Space.HEADER_HEIGHT.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            QText("Controls", Type.headerTitle, c.textStrong)
            Spacer(Modifier.weight(1f))
            QText(formatTime(ctx, now), Type.time, c.textStrong)
        }

        // Category list: boxes from x 92 to 628, top 176, 92 tall, 8 apart.
        Column(Modifier.offset(x = 92.dp, y = 176.dp).width(536.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            cats.forEachIndexed { i, cat ->
                val selected = i == ci
                val focused = selected && !inDetail && s.picker == null
                Slab(focused = focused, selected = selected && !focused, radius = 20) {
                    Row(Modifier.height(92.dp).padding(horizontal = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                        val fg = when { focused -> c.focusText; selected -> c.textStrong; else -> c.textSecondary }
                        Image(cat.icon, null, Modifier.size(30.dp), colorFilter = ColorFilter.tint(fg))
                        Spacer(Modifier.width(22.dp))
                        QText(cat.title, Type.menuItem.copy(fontWeight = FontWeight(if (selected) 600 else 400)), fg)
                    }
                }
            }
        }

        // Divider
        Box(Modifier.offset(x = 680.dp, y = 176.dp).width(1.dp).height(760.dp).background(c.hairline))

        // Detail panel
        cats.getOrNull(ci)?.let { cat -> DetailPanel(cat, s, inDetail) }

        Row(
            Modifier.align(Alignment.BottomStart).padding(start = Space.SAFE_X.dp, bottom = Space.FOOTER_BOTTOM.dp),
            horizontalArrangement = Arrangement.spacedBy(40.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EdgeHint("Home", Chevron.Down)
            KeyHints("↑ ↓" to "Category", "→" to "Into the list")
        }
    }
}

@Composable
private fun DetailPanel(cat: Category, s: ControlsState, inDetail: Boolean) {
    val c = LocalColors.current
    Column(Modifier.offset(x = 760.dp, y = 176.dp).width(1040.dp)) {
        val p = s.picker
        QText(p?.label ?: cat.heading, Type.detailTitle, c.textStrong, Modifier.cssLineHeight(52, 1.1f))
        val desc = if (p != null) null else cat.description
        if (desc != null) {
            Spacer(Modifier.height(8.dp))
            QText(desc, Type.description, c.textSecondary)
        }
        Spacer(Modifier.height(28.dp))
        if (p == null) cat.header?.invoke()
        if (p != null) {
            val options = p.options!!
            val top = s.pickerTop.coerceIn(0, (options.size - 1).coerceAtLeast(0))
            for (i in top until minOf(options.size, top + ControlsState.PICKER_ROWS)) {
                val focused = i == s.pickerIndex
                // The hairline under the last option on screen stays when more follow.
                RowFrame(focused, last = i == options.size - 1, height = 100) { fg, _ ->
                    QText(options[i], Type.rowLabel, fg, Modifier.weight(1f))
                    if (i == p.selected) Image(Icons.Outlined.Check, null, Modifier.size(28.dp), colorFilter = ColorFilter.tint(fg))
                }
            }
        } else {
            val focus = if (inDetail) s.focusedRow(cat.rows) else -1
            val first = if (focus < 0) 0 else firstVisible(cat.rows, focus, s.rowFirst)
            var used = 0
            for (i in first until cat.rows.size) {
                val row = cat.rows[i]
                used += rowHeight(row)
                if (i > first && used > ROWS_BUDGET) break
                val focused = i == focus
                if (row is MediaButtonsRow) MediaButtons(row, if (focused) s.subIndex else -1)
                else DetailRowView(row, focused, last = i == cat.rows.size - 1, sub = if (focused) s.subIndex else -1)
            }
        }
    }
}

/** A focus slab: focus.bg fill, radius, 6 px ring in focus.ring drawn outside the box (DESIGN §5.4). */
@Composable
fun Slab(focused: Boolean, selected: Boolean, radius: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val c = LocalColors.current
    val shape = RoundedCornerShape(radius.dp)
    val m = when {
        focused -> modifier.focusRing(c.focusRing, radius).background(c.focusBg, shape)
        selected -> modifier.background(c.selectedBg, shape)
        else -> modifier
    }
    Box(m.fillMaxWidth()) { content() }
}

/** 6 px ring outside the bounds; takes no layout space. */
fun Modifier.focusRing(color: Color, radius: Int): Modifier = drawBehind {
    val ring = 6.dp.toPx()
    drawRoundRect(
        color,
        topLeft = Offset(-ring / 2, -ring / 2),
        size = Size(size.width + ring, size.height + ring),
        cornerRadius = CornerRadius(radius.dp.toPx() + ring / 2),
        style = Stroke(ring),
    )
}

/** Detail rows' heights (DESIGN §6.2, the living-room reference HTML): sliders 112, scenes 32 + 58. */
internal fun rowHeight(row: DetailRow) = when {
    row is PillsRow -> 90
    row is SliderRow || row.sub != null -> 112
    else -> 100
}

/** Room for detail rows between the description and the bottom of the divider (y 300 to 936, less the ring). */
internal const val ROWS_BUDGET = 630

/**
 * The first row to draw so that [focus] fits in [budget] px, moving the window from [first] as little as possible, and
 * no further down than needed to fill it (after rows went away). Rows that don't fit aren't drawn: no half rows.
 */
internal fun firstVisible(rows: List<DetailRow>, focus: Int, first: Int, budget: Int = ROWS_BUDGET): Int {
    if (rows.isEmpty()) return 0
    val f = focus.coerceIn(0, rows.size - 1)
    var start = first.coerceIn(0, f)
    while (start < f && (start..f).sumOf { rowHeight(rows[it]) } > budget) start++
    while (start > 0 && (start - 1 until rows.size).sumOf { rowHeight(rows[it]) } <= budget) start--
    return start
}

/** Row container: slab extended 20 px past the row when focused, hairline under unfocused rows. */
@Composable
private fun RowFrame(
    focused: Boolean,
    last: Boolean,
    height: Int,
    top: Int = 0,
    content: @Composable androidx.compose.foundation.layout.RowScope.(fg: Color, fg2: Color) -> Unit,
) {
    val c = LocalColors.current
    // 20 px wider than the 1040 panel on each side (requiredWidth centres it), so the text still starts at x 760.
    Box(Modifier.requiredWidth(1080.dp)) {
        Box(
            Modifier.fillMaxWidth().height(height.dp)
                .then(if (focused) Modifier.focusRing(c.focusRing, 16).background(c.focusBg, RoundedCornerShape(16.dp)) else Modifier)
        ) {
            Row(Modifier.fillMaxSize().padding(start = 20.dp, end = 20.dp, top = top.dp), verticalAlignment = Alignment.CenterVertically) {
                content(if (focused) c.focusText else c.textPrimary, if (focused) c.focusTextSecondary else c.textSecondary)
            }
        }
        if (!last && !focused) Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = 20.dp).fillMaxWidth().height(1.dp).background(c.hairline))
    }
}

@Composable
private fun DetailRowView(row: DetailRow, focused: Boolean, last: Boolean, sub: Int) {
    val c = LocalColors.current
    // Scenes: each pill is focusable on its own, so the focused pill is the slab, not the row (DESIGN §5.4).
    val rowSlab = focused && row !is PillsRow
    RowFrame(rowSlab, last, height = rowHeight(row), top = if (row is PillsRow) 32 else 0) { fg, fg2 ->
        if (row !is MediaButtonsRow && row !is PillsRow) {
            Column(if (row is SliderRow) Modifier.width(240.dp) else Modifier.weight(1f)) {
                QText(row.label, Type.rowLabel, if (row is StatusRow && row.dim && !rowSlab) fg2 else fg)
                row.sub?.let { QText(it, Type.rowSub, fg2) }
            }
        }
        when (row) {
            is ValueRow -> {
                QText(row.value, Type.rowValue, fg2, Modifier.widthIn(max = 420.dp))
                if (row.chevron) { Spacer(Modifier.width(12.dp)); ChevronIcon(Chevron.Right, fg2) }
            }
            is ToggleRow -> Switch(row.on)
            is StatusRow -> {
                if (row.ready) {
                    Dot(9.dp, c.accent); Spacer(Modifier.width(10.dp))
                    QText(row.status, Type.rowValue, if (focused) fg else c.accent)
                } else QText(row.status, Type.rowValue, fg2)
            }
            is SliderRow -> {
                // Label 240, 32 gap, track, 32 gap, value right-aligned in at least 72 (reference HTML).
                Spacer(Modifier.width(32.dp))
                val track = if (focused) fg2.copy(alpha = 0.35f) else c.border
                Box(Modifier.weight(1f).height(6.dp).background(track, RoundedCornerShape(3.dp))) {
                    Box(Modifier.fillMaxWidth(row.value.coerceIn(0f, 1f)).fillMaxHeight().background(if (focused) fg else c.textPrimary, RoundedCornerShape(3.dp)))
                }
                Spacer(Modifier.width(32.dp))
                QText(row.text, quietText(28, tabular = true).copy(textAlign = TextAlign.End), fg, Modifier.widthIn(min = 72.dp))
            }
            is StepperRow -> {
                StepButton(plus = false, fg, if (focused) fg2 else c.border)
                Spacer(Modifier.width(16.dp))
                Box(Modifier.width(70.dp), contentAlignment = Alignment.Center) { QText(row.value, quietText(28, tabular = true), fg) }
                Spacer(Modifier.width(16.dp))
                StepButton(plus = true, fg, if (focused) fg2 else c.border)
            }
            is PillsRow -> {
                QText(row.label, Type.description, c.textSecondary)
                Spacer(Modifier.width(18.dp))
                // Many scenes scroll sideways to keep the focused one in view; 8 px inside so its ring isn't cut.
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    row.pills.forEachIndexed { i, pill ->
                        val on = i == sub.coerceAtMost(row.pills.size - 1)
                        val bring = remember { BringIntoViewRequester() }
                        if (on) LaunchedEffect(Unit) { bring.bringIntoView() }
                        Box(
                            Modifier.bringIntoViewRequester(bring).height(58.dp)
                                .then(
                                    if (on) Modifier.focusRing(c.focusRing, 29).background(c.focusBg, RoundedCornerShape(50))
                                    else Modifier.border(1.dp, c.border, RoundedCornerShape(50))
                                )
                                .padding(horizontal = 26.dp),
                            contentAlignment = Alignment.Center,
                        ) { QText(pill, quietText(23), if (on) c.focusText else c.textPrimary) }
                    }
                }
            }
            is MediaButtonsRow -> Unit // drawn by MediaButtons, without a row frame
        }
    }
}

/**
 * Previous / play-pause / next: 68 px round outline buttons 16 apart, no row frame (DESIGN §6.2 item 4,
 * reference/dark-controls-now-playing.html). The focused button is the slab, so no large bright bar appears (§9).
 */
@Composable
private fun MediaButtons(row: MediaButtonsRow, focused: Int) {
    val c = LocalColors.current
    val buttons = listOf(
        MediaGlyph.Previous to "Previous track",
        if (row.playing) MediaGlyph.Pause to "Pause" else MediaGlyph.Play to "Play",
        MediaGlyph.Next to "Next track",
    )
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        buttons.forEachIndexed { i, (glyph, label) ->
            val on = i == focused
            Box(
                Modifier.size(68.dp)
                    .semantics { contentDescription = label }
                    .then(if (on) Modifier.focusRing(c.focusRing, 34).background(c.focusBg, CircleShape) else Modifier.border(1.dp, c.border, CircleShape)),
                contentAlignment = Alignment.Center,
            ) { MediaIcon(glyph, if (on) c.focusText else c.textPrimary, 22.dp) }
        }
    }
}

/** Stepper's − / +: 50 px round outline button with an 18 px glyph, stroke 2 (reference HTML). */
@Composable
private fun StepButton(plus: Boolean, color: Color, border: Color) {
    Box(Modifier.size(50.dp).border(1.dp, border, CircleShape), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(18.dp)) {
            val w = size.width
            val stroke = 2.dp.toPx()
            drawLine(color, Offset(w * 5 / 24, w / 2), Offset(w * 19 / 24, w / 2), stroke, StrokeCap.Round)
            if (plus) drawLine(color, Offset(w / 2, w * 5 / 24), Offset(w / 2, w * 19 / 24), stroke, StrokeCap.Round)
        }
    }
}

/** 84x46 switch (DESIGN §6.2). Keeps its own colours inside a focused row. */
@Composable
fun Switch(on: Boolean) {
    val c = LocalColors.current
    Box(
        Modifier.size(84.dp, 46.dp)
            .then(if (on) Modifier.background(c.accent, RoundedCornerShape(50)) else Modifier.border(1.dp, c.border, RoundedCornerShape(50)))
            .padding(6.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(Modifier.size(34.dp).background(if (on) c.focusText else c.textSecondary, CircleShape))
    }
}
