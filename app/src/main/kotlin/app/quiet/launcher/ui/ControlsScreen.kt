package app.quiet.launcher.ui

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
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
import app.quiet.launcher.controls.allCategories

/* ---------- Model: categories and the row types of DESIGN §6.2 ---------- */

sealed interface DetailRow {
    val label: String
    val sub: String?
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
    val onToggle: () -> Unit,
) : DetailRow

/** Watch from input: status on the right, "Ready" in accent with a dot (DESIGN §6.2 item 2). */
data class StatusRow(
    override val label: String,
    override val sub: String?,
    val status: String,
    val ready: Boolean,
    val dim: Boolean = false,
    val onOk: () -> Unit,
) : DetailRow

/** ← → change by 10% (DESIGN §6.2). [value] is 0..1. */
data class SliderRow(
    override val label: String,
    val value: Float,
    val onChange: (Float) -> Unit,
    override val sub: String? = null,
) : DetailRow

/** − and + around a value; ← → step (DESIGN §6.2). */
data class StepperRow(
    override val label: String,
    val value: String,
    val onStep: (Int) -> Unit,
    override val sub: String? = null,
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
    /** The value row whose picker is open, and the focused option. */
    var picker by mutableStateOf<ValueRow?>(null)
    var pickerIndex by mutableIntStateOf(0)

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
        // The rows went away under focus (e.g. playback stopped): focus is back on the category.
        inDetail = inDetail(cat)
        if (!inDetail) {
            when (d) {
                Dpad.Up -> if (ci > 0) selectCat(ci - 1, cats)
                Dpad.Down -> if (ci < cats.size - 1) selectCat(ci + 1, cats) else m.go(Screen.Home)
                Dpad.Right, Dpad.Ok -> if (cat.rows.isNotEmpty()) { inDetail = true; rowIndex = 0; subIndex = cat.rows[0].firstSub() }
                Dpad.Back -> m.go(Screen.Home)
                else -> Unit
            }
            return
        }
        val rows = cat.rows
        rowIndex = rowIndex.coerceIn(0, rows.size - 1)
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
                    picker = row; pickerIndex = row.selected.coerceAtLeast(0)
                } else row.onOk?.invoke()
                is ToggleRow -> row.onToggle()
                is StatusRow -> row.onOk()
                is PillsRow -> row.onPick(subIndex)
                is MediaButtonsRow -> when (subIndex) { 0 -> row.onPrevious(); 1 -> row.onPlayPause(); else -> row.onNext() }
                else -> Unit
            }
        }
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
            Dpad.Down -> pickerIndex = (pickerIndex + 1).coerceAtMost(n - 1)
            Dpad.Ok -> { p.onPick(pickerIndex); picker = null }
            Dpad.Back, Dpad.Left -> picker = null
            else -> Unit
        }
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
    val s = m.controls
    val cats = s.categories()
    val ci = s.currentIndex(cats)
    val inDetail = s.inDetail(cats.getOrNull(ci))
    // Focus that fell back to the category stays there, even if the rows come back.
    SideEffect { if (!inDetail) s.inDetail = false }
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
            p.options!!.forEachIndexed { i, opt ->
                val focused = i == s.pickerIndex
                RowFrame(focused, last = i == p.options.size - 1, height = 100) { fg, _ ->
                    QText(opt, Type.rowLabel, fg, Modifier.weight(1f))
                    if (i == p.selected) Image(Icons.Outlined.Check, null, Modifier.size(28.dp), colorFilter = ColorFilter.tint(fg))
                }
            }
        } else {
            cat.rows.forEachIndexed { i, row ->
                val focused = inDetail && i == s.rowIndex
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

/** Row container: slab extended 20 px past the row when focused, hairline under unfocused rows. */
@Composable
private fun RowFrame(
    focused: Boolean,
    last: Boolean,
    height: Int,
    content: @Composable androidx.compose.foundation.layout.RowScope.(fg: Color, fg2: Color) -> Unit,
) {
    val c = LocalColors.current
    Box(Modifier.offset(x = (-20).dp).width(1080.dp)) {
        Box(
            Modifier.fillMaxWidth().height(height.dp)
                .then(if (focused) Modifier.focusRing(c.focusRing, 16).background(c.focusBg, RoundedCornerShape(16.dp)) else Modifier)
        ) {
            Row(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                content(if (focused) c.focusText else c.textPrimary, if (focused) c.focusTextSecondary else c.textSecondary)
            }
        }
        if (!last && !focused) Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = 20.dp).fillMaxWidth().height(1.dp).background(c.hairline))
    }
}

@Composable
private fun DetailRowView(row: DetailRow, focused: Boolean, last: Boolean, sub: Int) {
    val c = LocalColors.current
    val twoLine = row.sub != null
    RowFrame(focused, last, height = if (twoLine) 112 else 100) { fg, fg2 ->
        if (row !is PillsRow) {
            Column(Modifier.weight(1f, fill = row !is SliderRow && row !is StepperRow).then(if (row is SliderRow || row is StepperRow) Modifier.width(240.dp) else Modifier)) {
                QText(row.label, Type.rowLabel, fg)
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
                Box(Modifier.weight(1f).height(6.dp).background(c.border, RoundedCornerShape(3.dp))) {
                    Box(Modifier.fillMaxWidth(row.value.coerceIn(0f, 1f)).fillMaxHeight().background(if (focused) fg else c.textPrimary, RoundedCornerShape(3.dp)))
                }
                Spacer(Modifier.width(28.dp))
                QText("${(row.value * 100).toInt()}%", Type.rowValue.copy(fontSize = Type.time.fontSize, fontFeatureSettings = "tnum"), fg, Modifier.width(90.dp))
            }
            is StepperRow -> {
                Spacer(Modifier.weight(1f))
                RoundButton(50, fg) { QText("−", Type.rowLabel, fg) }
                Box(Modifier.width(70.dp), contentAlignment = Alignment.Center) { QText(row.value, Type.rowValue.copy(fontFeatureSettings = "tnum"), fg) }
                RoundButton(50, fg) { QText("+", Type.rowLabel, fg) }
            }
            is PillsRow -> {
                QText(row.label, Type.description, fg2)
                Spacer(Modifier.width(24.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.pills.forEachIndexed { i, pill ->
                        val on = i == sub
                        Box(
                            Modifier.height(58.dp)
                                .then(if (on) Modifier.background(c.focusText, RoundedCornerShape(50)) else Modifier.border(1.dp, if (focused) fg2 else c.border, RoundedCornerShape(50)))
                                .padding(horizontal = 26.dp),
                            contentAlignment = Alignment.Center,
                        ) { QText(pill, quietText(23), if (on) c.focusBg else fg) }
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

@Composable
private fun RoundButton(size: Int, border: Color, content: @Composable () -> Unit) {
    Box(Modifier.size(size.dp).border(1.dp, border.copy(alpha = 0.4f), CircleShape), contentAlignment = Alignment.Center) { content() }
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
