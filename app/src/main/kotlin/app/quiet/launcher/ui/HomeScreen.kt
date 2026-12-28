package app.quiet.launcher.ui

import android.content.Intent
import android.text.format.DateFormat
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import kotlin.math.roundToInt
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.quiet.launcher.LauncherModel
import app.quiet.launcher.Screen
import app.quiet.launcher.data.AppEntry
import app.quiet.launcher.data.ContinueItem
import app.quiet.launcher.data.degrees
import app.quiet.launcher.data.isFresh
import kotlinx.coroutines.delay
import java.util.Date
import java.util.Locale

enum class HomeRow { Favourites, Continue, Mini }

/** Home's focus and move mode. Pure state + key handling, no UI (testable). */
class HomeState(private val m: LauncherModel) {
    var row by mutableStateOf(HomeRow.Favourites)
    var favIndex by mutableIntStateOf(0)
    var contIndex by mutableIntStateOf(0)
    /**
     * The focused Continue item (app, title): focus follows it when the list re-sorts, newest first. State, so the
     * screen redraws when it changes: [focusedContIndex] reads only this while the item is in the list.
     */
    private var contKey by mutableStateOf<Pair<String, String>?>(null)
    /** Index being moved in move mode, or -1. */
    var moving by mutableIntStateOf(-1)

    /** Pinned favourites, or the first 5 apps until something is pinned; empty hides the row (DESIGN §10). */
    fun favourites(): List<AppEntry> {
        val all = m.apps.apps.value
        val pinned = m.prefs.settings.value.favourites ?: return all.take(5)
        val byPkg = all.associateBy { it.packageName }
        return pinned.mapNotNull { byPkg[it] }
    }

    /** Or the first Continue item while there are no favourites ([focusedRow]). */
    fun focusFirstFavourite() { row = HomeRow.Favourites; favIndex = 0; contIndex = 0; contKey = null; moving = -1 }

    /** [favIndex] within the favourites as they are now: removing one in Apps can shorten the row. */
    fun focusedFavIndex(): Int = favIndex.coerceIn(0, (favourites().size - 1).coerceAtLeast(0))

    /** Where the focused Continue item is now; if it's gone, [contIndex] within the list as it is now. */
    fun focusedContIndex(): Int {
        val cont = m.continueWatching.value
        val same = cont.indexOfFirst { (it.packageName to it.title) == contKey }
        return if (same >= 0) same else contIndex.coerceIn(0, (cont.size - 1).coerceAtLeast(0))
    }

    /**
     * [row], or where focus falls back to once that row is gone (playback stopped, Continue emptied, the last
     * favourite removed). With neither favourites nor Continue items it's Favourites, with nothing focused.
     */
    fun focusedRow(): HomeRow {
        val cont = m.continueWatching.value.isNotEmpty()
        return when {
            row == HomeRow.Mini && m.nowPlaying.value == null -> if (cont) HomeRow.Continue else HomeRow.Favourites
            row == HomeRow.Continue && !cont -> HomeRow.Favourites
            row == HomeRow.Favourites && cont && favourites().isEmpty() -> HomeRow.Continue
            else -> row
        }
    }

    fun onKey(d: Dpad) {
        val favs = favourites()
        val cont = m.continueWatching.value
        val mini = m.nowPlaying.value != null
        favIndex = focusedFavIndex()
        if (moving >= favs.size) moving = -1 // the app being moved is gone
        if (moving >= 0) { moveKey(d, favs); return }
        row = focusedRow()
        contIndex = focusedContIndex()
        when (row) {
            HomeRow.Favourites -> when (d) {
                Dpad.Left -> favIndex = (favIndex - 1).coerceAtLeast(0)
                Dpad.Right -> favIndex = (favIndex + 1).coerceAtMost((favs.size - 1).coerceAtLeast(0))
                Dpad.Up -> m.go(Screen.Controls)
                Dpad.Down -> if (cont.isNotEmpty()) {
                    row = HomeRow.Continue
                    contIndex = nearest(favIndex, favs.size, cont.size)
                } else m.go(Screen.Apps)
                Dpad.Ok -> favs.getOrNull(favIndex)?.let { m.apps.launch(it.packageName) }
                Dpad.LongOk -> if (favs.isNotEmpty()) {
                    // Nothing pinned yet: pin the apps shown, so the new order sticks.
                    if (m.prefs.settings.value.favourites == null) m.prefs.update { it.copy(favourites = favs.map { a -> a.packageName }) }
                    moving = favIndex
                }
                Dpad.Back -> Unit // Back on Home does nothing (DESIGN §3).
            }
            HomeRow.Continue -> when (d) {
                Dpad.Left -> contIndex = (contIndex - 1).coerceAtLeast(0)
                Dpad.Right -> if (contIndex < cont.size - 1) contIndex++ else if (mini) row = HomeRow.Mini
                Dpad.Up -> up(favs)
                Dpad.Down -> m.go(Screen.Apps)
                Dpad.Ok -> cont.getOrNull(contIndex)?.let(::resume)
                else -> Unit
            }
            HomeRow.Mini -> when (d) {
                Dpad.Left -> row = HomeRow.Continue
                Dpad.Ok -> m.playPause()
                Dpad.Up -> up(favs)
                Dpad.Down -> m.go(Screen.Apps)
                else -> Unit
            }
        }
        contKey = cont.getOrNull(contIndex)?.let { it.packageName to it.title }
    }

    /** Resume the item in its app; if the app no longer takes the item's intent, just open the app. */
    private fun resume(item: ContinueItem) {
        for (i in listOfNotNull(item.intent, m.apps.launchIntent(item.packageName))) {
            if (runCatching { m.context.startActivity(Intent(i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
        }
    }

    /** ↑ from Continue watching or the mini player: Favourites, or Controls while that row is hidden. */
    private fun up(favs: List<AppEntry>) { if (favs.isEmpty()) m.go(Screen.Controls) else row = HomeRow.Favourites }

    private fun moveKey(d: Dpad, favs: List<AppEntry>) {
        val list = favs.map { it.packageName }.toMutableList()
        when (d) {
            Dpad.Left, Dpad.Right -> {
                val to = if (d == Dpad.Left) moving - 1 else moving + 1
                if (to in list.indices) {
                    list.add(to, list.removeAt(moving))
                    m.prefs.update { it.copy(favourites = list) }
                    moving = to; favIndex = to
                }
            }
            Dpad.Ok, Dpad.Back -> moving = -1
            else -> Unit
        }
    }

    /** The item in the other row nearest horizontally (approximation by relative position). */
    private fun nearest(i: Int, from: Int, to: Int): Int =
        if (from <= 1 || to <= 1) 0 else ((i.toFloat() / (from - 1)) * (to - 1)).toInt().coerceIn(0, to - 1)
}

@Composable
fun HomeScreen(m: LauncherModel) {
    val c = LocalColors.current
    val apps by m.apps.apps.collectAsStateWithLifecycle()
    val settings by m.prefs.settings.collectAsStateWithLifecycle()
    val cont by m.continueWatching.collectAsStateWithLifecycle()
    val weather by m.weather.collectAsStateWithLifecycle()
    val playing by m.nowPlaying.collectAsStateWithLifecycle()
    val s = m.home
    @Suppress("UNUSED_EXPRESSION") apps; settings // recompose when either changes
    val favs = s.favourites()
    val row = s.focusedRow()
    val ci = s.focusedContIndex()
    val fi = s.focusedFavIndex()
    // Focus that fell back stays there, even if the mini player comes back.
    SideEffect { s.row = row; s.contIndex = ci; s.favIndex = fi }
    val now = rememberNow()
    val ctx = LocalContext.current

    Box(Modifier.fillMaxSize()) {
        // Header
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Space.SAFE_X.dp).offset(y = Space.HEADER_TOP.dp).height(Space.HEADER_HEIGHT.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EdgeHint("Controls", Chevron.Up)
            Spacer(Modifier.weight(1f))
            QText(formatDate(now), Type.date, c.textSecondary)
        }

        // Clock + weather
        Column(Modifier.offset(x = 112.dp, y = 176.dp)) {
            // Manrope's ascent/descent leave ~45 px above and below the digits at 248 px; trim them so the
            // digits sit where the design has them.
            QText(formatTime(ctx, now), Type.clock, c.textPrimary, Modifier.trimVertical(45.dp))
            val w = weather
            if (w != null && w.isFresh(now)) {
                Spacer(Modifier.height(10.dp))
                Row(Modifier.padding(start = 14.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    QText(degrees(w.temperature), Type.weather.copy(fontWeight = androidx.compose.ui.text.font.FontWeight(400)), c.textPrimary)
                    listOf(w.condition, w.city, "${degrees(w.tonightLow)} tonight").filter { it.isNotBlank() }
                        .flatMapIndexed { i, part -> if (i == 0) listOf(part) else listOf("·", part) }
                        .forEach { QText(it, Type.weather, c.textSecondary) }
                }
            }
        }

        // Favourites (hidden when empty)
        if (favs.isNotEmpty()) SectionLabel("Favourites", Modifier.offset(x = Space.SAFE_X.dp, y = 556.dp))
        // Every name sits on the focused name's baseline, so the row never bobs while a name grows or shrinks.
        val baseline = rememberTextMeasurer().measure("A", favouriteStyle(1f)).firstBaseline.roundToInt()
        Row(
            Modifier.offset(x = Space.SAFE_X.dp, y = (556 + 24 + 22).dp),
            horizontalArrangement = Arrangement.spacedBy(60.dp),
        ) {
            favs.forEachIndexed { i, app ->
                val focused = row == HomeRow.Favourites && fi == i
                val moving = s.moving == i
                FavouriteItem(app.label, focused, moving, left = moving && i > 0, right = moving && i < favs.lastIndex, Modifier.onBaseline(baseline).glowAnchor(m, Screen.Home, focused))
            }
        }

        // Continue watching (hidden when empty); scrolls sideways when it doesn't fit (DESIGN §10).
        if (cont.isNotEmpty()) {
            val scroll = rememberScrollState()
            val itemX = remember { mutableStateMapOf<Int, Pair<Int, Int>>() } // index -> (x, width) in px
            KeepInView(scroll, itemX[ci])
            Column(Modifier.offset(y = 762.dp)) {
                SectionLabel("Continue watching", Modifier.padding(start = Space.SAFE_X.dp))
                Spacer(Modifier.height(22.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = Space.SAFE_X.dp),
                    horizontalArrangement = Arrangement.spacedBy(72.dp),
                ) {
                    cont.forEachIndexed { i, item ->
                        val focused = row == HomeRow.Continue && ci == i
                        ContinueEntry(
                            item,
                            focused,
                            Modifier.onGloballyPositioned { itemX[i] = it.positionInParent().x.toInt() to it.size.width }
                                .glowAnchor(m, Screen.Home, focused),
                        )
                    }
                }
            }
        }

        // Footer
        Row(
            Modifier.fillMaxWidth().align(Alignment.BottomStart).padding(horizontal = Space.SAFE_X.dp).padding(bottom = Space.FOOTER_BOTTOM.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            // Move mode says so here, the only place it's spelled out.
            if (s.moving >= 0) KeyHints("← →" to "Move", "OK" to "Done") else EdgeHint("All apps", Chevron.Down)
            Spacer(Modifier.weight(1f))
            // Hidden with no session, or without access to sessions (DESIGN §10).
            playing?.let { p ->
                val focused = row == HomeRow.Mini
                MiniPlayer(p.sourceApp, p.title, p.artist, p.isPlaying, focused, Modifier.glowAnchor(m, Screen.Home, focused))
            }
        }
    }
}

/**
 * A favourite between unfocused (46 / 300) and focused (76 / 500, -0.02em), at [t] from 0 to 1. Size, weight and
 * spacing move together, so focus slides from one name to the next instead of jumping (DESIGN §5.4).
 */
private fun favouriteStyle(t: Float) = Type.favourite.copy(
    fontFamily = ManropeFocusWeights,
    fontSize = lerp(Type.favourite.fontSize.value, Type.favouriteFocused.fontSize.value, t).sp,
    fontWeight = FontWeight((300 + (200 * t / 20).roundToInt() * 20)),
    letterSpacing = (Type.favouriteFocused.letterSpacing.value * t).em,
)

/** Places this item so its first baseline is [y] px from the top. */
private fun Modifier.onBaseline(y: Int) = layout { measurable, constraints ->
    val p = measurable.measure(constraints)
    val top = (y - p[FirstBaseline]).coerceAtLeast(0)
    layout(p.width, p.height + top) { p.place(0, top) }
}

@Composable
private fun FavouriteItem(label: String, focused: Boolean, moving: Boolean, left: Boolean, right: Boolean, modifier: Modifier) {
    val c = LocalColors.current
    val t by animateFloatAsState(if (focused) 1f else 0f, tween(Motion.FOCUS_MS, easing = Motion.easing), label = "focus")
    Column(modifier) {
        // The 360 px cap (DESIGN §10) is for the unfocused size; it grows with the text, so a name that fits
        // unfocused isn't cut when it's focused.
        val style = favouriteStyle(t)
        val cap = 360 * style.fontSize.value / Type.favourite.fontSize.value
        Box(contentAlignment = Alignment.CenterStart) {
            QText(label, style, lerp(c.textSecondary, c.textStrong, t), Modifier.widthIn(max = cap.dp))
            // Move mode: chevrons in the gaps either side show which ways the app can still go (DESIGN §3.1).
            // Offsets don't take part in layout, so the row doesn't shift.
            if (left) ChevronIcon(Chevron.Left, c.textSecondary, 30.dp, Modifier.align(Alignment.CenterStart).offset(x = (-44).dp, y = 8.dp))
            if (right) ChevronIcon(Chevron.Right, c.textSecondary, 30.dp, Modifier.align(Alignment.CenterEnd).offset(x = 44.dp, y = 8.dp))
        }
        // In move mode the underline stays.
        FocusUnderline(56.dp, 4.dp, focused || moving, Modifier.alpha(if (moving) 1f else t))
    }
}

/** Title, then 8 px below it the progress ring and meta (DESIGN §6.1); focus as on the Apps grid (§5.4). */
@Composable
private fun ContinueEntry(item: ContinueItem, focused: Boolean, modifier: Modifier) {
    val c = LocalColors.current
    val color by animateColorAsState(if (focused) c.textStrong else c.textPrimary, tween(Motion.FOCUS_MS, easing = Motion.easing), label = "color")
    Column(modifier.widthIn(max = 420.dp).semantics(mergeDescendants = true) { selected = focused }) {
        Box {
            FocusText(item.title, Type.continueTitle.copy(fontWeight = FontWeight(400)), Type.continueTitle.copy(fontWeight = FontWeight(500)), focused, color)
            // In the gap under the title, so focus never moves the meta row.
            FocusUnderline(44.dp, 3.dp, focused, Modifier.align(Alignment.BottomStart).offset(y = 5.dp))
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProgressRing(item.progress)
            Spacer(Modifier.width(10.dp))
            QText(item.meta, Type.meta, c.textSecondary)
        }
    }
}

/** Footer, right: source app, "Track — Artist", then a 52 px play/pause button (DESIGN §6.1). */
@Composable
private fun MiniPlayer(source: String, title: String, artist: String, playing: Boolean, focused: Boolean, button: Modifier) {
    val c = LocalColors.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.widthIn(max = 760.dp), horizontalAlignment = Alignment.End) {
            QText(source.uppercase(), Type.miniLabel, c.textSecondary)
            Spacer(Modifier.height(2.dp))
            androidx.compose.foundation.text.BasicText(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = c.textPrimary)) { append(title) }
                    if (artist.isNotEmpty()) withStyle(SpanStyle(color = c.textSecondary)) { append(" — $artist") }
                },
                style = Type.track,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(20.dp))
        Box(
            button.size(52.dp)
                .semantics { contentDescription = if (playing) "Pause" else "Play" }
                .border(if (focused) 3.dp else 1.dp, if (focused) c.accent else c.border, CircleShape),
            contentAlignment = Alignment.Center,
        ) { PlayPauseGlyph(playing, c.textPrimary, 16.dp) }
    }
}

/** What time it is; the screenshots set their own. */
internal var wallClock: () -> Long = System::currentTimeMillis

/** Ticks once a minute, on the minute. */
@Composable
fun rememberNow(): Long {
    var now by remember { mutableLongStateOf(wallClock()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000 - wallClock() % 60_000)
            now = wallClock()
        }
    }
    return now
}

fun formatTime(ctx: android.content.Context, t: Long): String =
    DateFormat.getTimeFormat(ctx).format(Date(t)).replace(Regex("\\s?[AaPp]\\.?[Mm]\\.?"), "")

fun formatDate(t: Long): String {
    val pattern = DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM")
    return java.text.SimpleDateFormat(pattern, Locale.getDefault()).format(Date(t))
}

/** Reports [amount] less height at the top and bottom than measured (draws unchanged). */
fun Modifier.trimVertical(amount: androidx.compose.ui.unit.Dp): Modifier = layout { measurable, constraints ->
    val p = measurable.measure(constraints)
    val t = amount.roundToPx()
    layout(p.width, (p.height - 2 * t).coerceAtLeast(0)) { p.place(0, -t) }
}
