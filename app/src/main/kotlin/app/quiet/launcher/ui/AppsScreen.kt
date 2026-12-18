package app.quiet.launcher.ui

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.quiet.launcher.LauncherModel
import app.quiet.launcher.Screen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

const val APP_ROWS = 6

/** Apps grid focus. Filled column by column: index i is row i % 6, column i / 6 (DESIGN §6.3). */
class AppsState(private val m: LauncherModel) {
    var index by mutableIntStateOf(0)
    /** "Added to Home" / "Removed from Home", shown for 2 s in the legend. */
    var toast by mutableStateOf<String?>(null)
    var toastId by mutableIntStateOf(0)

    fun onKey(d: Dpad) {
        val apps = m.apps.apps.value
        val n = apps.size
        if (n == 0) { if (d == Dpad.Up || d == Dpad.Back) m.go(Screen.Home); return }
        index = index.coerceIn(0, n - 1)
        val row = index % APP_ROWS
        when (d) {
            Dpad.Up -> if (row == 0) m.go(Screen.Home) else index--
            Dpad.Down -> if (row < APP_ROWS - 1 && index + 1 < n) index++
            Dpad.Left -> if (index - APP_ROWS >= 0) index -= APP_ROWS
            Dpad.Right -> if (index + APP_ROWS < n) index += APP_ROWS
                else if (index / APP_ROWS < (n - 1) / APP_ROWS) index = n - 1
            Dpad.Back -> m.go(Screen.Home)
            Dpad.Ok -> m.apps.launch(apps[index].packageName)
            Dpad.LongOk -> {
                val added = m.prefs.toggleFavourite(apps[index].packageName)
                toast = if (added) "Added to Home" else "Removed from Home"
                toastId++
            }
        }
    }
}

@Composable
fun AppsScreen(m: LauncherModel) {
    val c = LocalColors.current
    val apps by m.apps.apps.collectAsStateWithLifecycle()
    val settings by m.prefs.settings.collectAsStateWithLifecycle()
    val s = m.appsScreen
    val now = rememberNow()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scroll = rememberScrollState()
    val colX = remember { mutableStateMapOf<Int, Pair<Int, Int>>() } // column -> (x, width) in px
    val density = LocalDensity.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    LaunchedEffect(s.toastId) {
        if (s.toast != null) { delay(2000); s.toast = null }
    }
    // Keep the focused column at least 120 px from the edges.
    LaunchedEffect(s.index, colX.size) {
        val (x, w) = colX[s.index / APP_ROWS] ?: return@LaunchedEffect
        val margin = with(density) { 120.dp.toPx() }.toInt()
        val viewport = with(density) { (1920 - 2 * Space.SAFE_X).dp.toPx() }.toInt()
        val target = when {
            x - scroll.value < margin - with(density) { Space.SAFE_X.dp.toPx() }.toInt() -> x
            x + w - scroll.value > viewport -> x + w - viewport + margin
            else -> return@LaunchedEffect
        }
        scope.launch { scroll.animateScrollTo(target.coerceAtLeast(0)) }
    }

    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Space.SAFE_X.dp).offset(y = Space.HEADER_TOP.dp).height(Space.HEADER_HEIGHT.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EdgeHint("Home", Chevron.Up)
            Spacer(Modifier.weight(1f))
            QText(formatTime(ctx, now), Type.time, c.textPrimary)
        }

        Row(Modifier.offset(x = Space.SAFE_X.dp, y = 170.dp), verticalAlignment = Alignment.Bottom) {
            QText("Apps", Type.pageTitle, c.textStrong)
            Spacer(Modifier.width(32.dp))
            Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val legend = s.toast ?: "${apps.size}, A to Z · "
                QText(legend, Type.meta, c.textSecondary)
                if (s.toast == null) {
                    Dot(7.dp, c.accent)
                    Spacer(Modifier.width(8.dp))
                    QText("on Home", Type.meta, c.textSecondary)
                }
            }
        }

        Row(
            Modifier.offset(y = 290.dp).fillMaxWidth().horizontalScroll(scroll).padding(horizontal = Space.SAFE_X.dp),
            horizontalArrangement = Arrangement.spacedBy(96.dp),
        ) {
            apps.chunked(APP_ROWS).forEachIndexed { col, column ->
                Column(Modifier.onGloballyPositioned {
                    colX[col] = it.positionInParent().x.toInt() to it.size.width
                }) {
                    column.forEachIndexed { r, app ->
                        val i = col * APP_ROWS + r
                        val focused = i == s.index
                        Box(Modifier.height(64.dp)) {
                            Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically) {
                                QText(
                                    app.label,
                                    Type.appName.copy(fontWeight = FontWeight(if (focused) 500 else 300)),
                                    if (focused) c.textStrong else c.textSecondary,
                                    Modifier.widthIn(max = 360.dp),
                                )
                                if (app.packageName in settings.favourites) {
                                    Spacer(Modifier.width(12.dp))
                                    Dot(7.dp, c.accent)
                                }
                            }
                            FocusUnderline(44.dp, 3.dp, focused, Modifier.align(Alignment.BottomStart).padding(bottom = 6.dp))
                        }
                    }
                }
            }
        }

        KeyHints(
            "OK" to "Open", "Hold OK" to "Add to Home or remove", "Back" to "Home",
            modifier = Modifier.align(Alignment.BottomStart).padding(start = Space.SAFE_X.dp, bottom = Space.FOOTER_BOTTOM.dp),
        )
    }
}
