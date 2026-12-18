package app.quiet.launcher

import android.content.Context
import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.quiet.launcher.data.AppsRepository
import app.quiet.launcher.data.ContinueItem
import app.quiet.launcher.data.NowPlaying
import app.quiet.launcher.data.Weather
import app.quiet.launcher.data.Prefs
import app.quiet.launcher.data.ThemeMode
import app.quiet.launcher.ui.AppsState
import app.quiet.launcher.ui.ControlsState
import app.quiet.launcher.ui.DarkColors
import app.quiet.launcher.ui.Dpad
import app.quiet.launcher.ui.DpadReader
import app.quiet.launcher.ui.HomeState
import app.quiet.launcher.ui.LightColors
import app.quiet.launcher.ui.QuietColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Calendar

/** The three screens, top to bottom (DESIGN §3). */
enum class Screen { Controls, Home, Apps }

/**
 * Everything the launcher knows, in one place. Lives as long as the activity's process; screens are plain
 * composables that read it. Each screen's focus lives in its own state object here, so it's remembered while the
 * launcher runs (DESIGN §3).
 */
class LauncherModel(val context: Context, val scope: CoroutineScope) {
    val prefs = Prefs(context)
    val apps = AppsRepository(context)

    private val _screen = MutableStateFlow(Screen.Home)
    val screen: StateFlow<Screen> = _screen.asStateFlow()

    val home = HomeState(this)
    val appsScreen = AppsState(this)
    val controls = ControlsState(this)

    /** Filled by features; null/empty hides the part of the UI (see data/Models.kt). */
    val weather = MutableStateFlow<Weather?>(null)
    val continueWatching = MutableStateFlow<List<ContinueItem>>(emptyList())
    val nowPlaying = MutableStateFlow<NowPlaying?>(null)

    /** Bump to make Controls re-read its categories (inputs changed, smart-home state arrived, ...). */
    val controlsVersion = MutableStateFlow(0)
    fun controlsChanged() { controlsVersion.value++ }

    /** Media actions; the media feature replaces these with real session controls. */
    var playPause: () -> Unit = {}
    var skipNext: () -> Unit = {}
    var skipPrevious: () -> Unit = {}

    /** Whole-UI offset for OLED pixel shift (DESIGN §9.5), in design px. */
    val pixelShift = MutableStateFlow(IntOffset.Zero)

    /** 0 = normal, up to 0.75 when dimmed (DESIGN §9.2). */
    val dim = MutableStateFlow(0f)

    /** Full black overlay, audio keeps playing (DESIGN §9.3). */
    val screenOff = MutableStateFlow(false)

    private val reader = DpadReader()

    fun start() = apps.start()
    fun stop() = apps.stop()

    fun go(s: Screen) { _screen.value = s }

    /** Home button: always Home, focus on the first favourite (DESIGN §3). */
    fun goHome() {
        screenOff.value = false
        dim.value = 0f
        home.focusFirstFavourite()
        _screen.value = Screen.Home
    }

    /** Called for every key the activity sees. Returns true when consumed. */
    fun onKey(e: KeyEvent): Boolean {
        val asleep = screenOff.value || dim.value > 0f
        onUserActivity()
        // The first key after dimming or screen-off only wakes the screen (DESIGN §9.2).
        if (asleep) {
            if (e.action == KeyEvent.ACTION_UP) {
                screenOff.value = false
                dim.value = 0f
            }
            return true
        }
        if (e.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && nowPlaying.value != null) {
            if (e.action == KeyEvent.ACTION_UP) playPause()
            return true
        }
        if (!DpadReader.handles(e.keyCode)) return false
        val d = reader.read(e) ?: return true
        when (_screen.value) {
            Screen.Home -> home.onKey(d)
            Screen.Apps -> appsScreen.onKey(d)
            Screen.Controls -> controls.onKey(d)
        }
        return true
    }

    /** Hook for the idle timer (dim when idle). */
    var onUserActivity: () -> Unit = {}

    /** Current colours. Automatic: dark from sunset to sunrise (approximated until the sun calculation lands). */
    @Composable
    fun colors(): QuietColors {
        val s by prefs.settings.collectAsStateWithLifecycle()
        return when (s.theme) {
            ThemeMode.Dark -> DarkColors
            ThemeMode.Light -> LightColors
            ThemeMode.Automatic -> {
                val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                if (h in 7 until 17) LightColors else DarkColors
            }
        }
    }

    /** Routes an action to the screen-level handler; used by tests. */
    fun dispatch(d: Dpad) = when (_screen.value) {
        Screen.Home -> home.onKey(d)
        Screen.Apps -> appsScreen.onKey(d)
        Screen.Controls -> controls.onKey(d)
    }
}
