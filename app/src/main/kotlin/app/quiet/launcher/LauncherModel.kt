package app.quiet.launcher

import android.content.Context
import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.quiet.launcher.data.AppsRepository
import app.quiet.launcher.data.ContinueItem
import app.quiet.launcher.data.HomeAssistant
import app.quiet.launcher.data.InputsRepository
import app.quiet.launcher.data.JointSpace
import app.quiet.launcher.data.LivingRoom
import app.quiet.launcher.data.NowPlaying
import app.quiet.launcher.data.Updates
import app.quiet.launcher.data.Weather
import app.quiet.launcher.data.Prefs
import app.quiet.launcher.data.ThemeMode
import app.quiet.launcher.data.TvInput
import app.quiet.launcher.data.TvOption
import app.quiet.launcher.data.TvSetting
import app.quiet.launcher.data.TvSettings
import app.quiet.launcher.data.TvSettingsRepository
import app.quiet.launcher.data.WatchNext
import app.quiet.launcher.data.WeatherRepository
import app.quiet.launcher.data.continueItems
import app.quiet.launcher.data.isDaytime
import app.quiet.launcher.data.networkName
import app.quiet.launcher.media.Media
import app.quiet.launcher.ui.AppsState
import app.quiet.launcher.ui.ControlsState
import app.quiet.launcher.ui.DarkColors
import app.quiet.launcher.ui.Dpad
import app.quiet.launcher.ui.DpadReader
import app.quiet.launcher.ui.GlowState
import app.quiet.launcher.ui.HomeState
import app.quiet.launcher.ui.LightColors
import app.quiet.launcher.ui.QuietColors
import app.quiet.launcher.ui.UpdateState
import app.quiet.launcher.ui.animateColors
import app.quiet.launcher.ui.rememberNow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/** The three screens, top to bottom (DESIGN §3), and above them the question about an update (§6.4). */
enum class Screen { Update, Controls, Home, Apps }

/**
 * Everything the launcher knows, in one place. Lives as long as the activity's process; screens are plain
 * composables that read it. Each screen's focus lives in its own state object here, so it's remembered while the
 * launcher runs (DESIGN §3).
 */
class LauncherModel(val context: Context, val scope: CoroutineScope) {
    val prefs = Prefs(context)
    val apps = AppsRepository(context)
    private val forecast = WeatherRepository(context)
    private val watchNext = WatchNext(context)
    private val jointSpace = JointSpace(context)
    private val tvSettings = TvSettingsRepository(jointSpace)
    private val tvInputs = InputsRepository(context, jointSpace)

    /** Where the weather and the sun are for; null until it's known (see WeatherRepository). */
    val place get() = forecast.place

    private val _screen = MutableStateFlow(Screen.Home)
    val screen: StateFlow<Screen> = _screen.asStateFlow()

    val home = HomeState(this)
    val appsScreen = AppsState(this)
    val controls = ControlsState(this)
    val updates = Updates(context, scope)
    val update = UpdateState(this)

    /** Filled by features; null/empty hides the part of the UI (see data/Models.kt). */
    val weather = MutableStateFlow<Weather?>(null)
    val continueWatching = MutableStateFlow<List<ContinueItem>>(emptyList())
    val nowPlaying = MutableStateFlow<NowPlaying?>(null)
    /** False when Quiet may not read media sessions (install.sh grants it): Now playing then says so. */
    val mediaAccess = MutableStateFlow(true)
    /** Sound & picture from the TV's own API; a missing setting opens the TV's settings page or hides. */
    val tv = MutableStateFlow<TvSettings>(emptyMap())
    /** Watch from; empty hides it. */
    val inputs = MutableStateFlow<List<TvInput>>(emptyList())
    /** The Wi-Fi row's value. */
    val wifi = MutableStateFlow("")
    val livingRoom = MutableStateFlow<LivingRoom>(LivingRoom.Loading)

    /** Controls › Living room's backend. Polled only while [livingRoomShown] and the launcher is in front. */
    val homeAssistant = HomeAssistant(context, scope, livingRoom)
    /** Set by ControlsScreen while the Living room category is on screen. */
    val livingRoomShown = MutableStateFlow(false)

    /** Bump to make Controls re-read its categories (inputs changed, smart-home state arrived, ...). */
    val controlsVersion = MutableStateFlow(0)
    fun controlsChanged() { controlsVersion.value++ }

    /** Media actions; the media feature replaces these with real session controls. */
    var playPause: () -> Unit = {}
    var skipNext: () -> Unit = {}
    var skipPrevious: () -> Unit = {}
    private val media = Media(this) // after the hooks it fills

    /** Colour from what's on (DESIGN §8): extracted colours, the focused item's place, the glow on screen. */
    val glow = GlowState(context).also { g -> apps.onPackageChanged = g.colours::forget }

    /** Whole-UI offset for OLED pixel shift (DESIGN §9.5), in design px. */
    val pixelShift = MutableStateFlow(IntOffset.Zero)

    /** 0 = normal, up to 0.75 when dimmed (DESIGN §9.2). */
    val dim = MutableStateFlow(0f)

    /** Full black overlay, audio keeps playing (DESIGN §9.3). */
    val screenOff = MutableStateFlow(false)

    private val reader = DpadReader()
    private var mediaKeyOurs = false
    private val idle = IdleDimmer()
    private var whileStarted: Job? = null
    private var whileInFront: Job? = null
    private var polling: Job? = null

    /**
     * The launcher is visible (activity onStart): refresh weather every 30 min, shift pixels, follow media, the TV's
     * inputs and Continue watching, read the TV's settings once (they only change in the TV's own menus, which come to
     * the front over us).
     */
    fun start() {
        apps.start()
        media.start()
        tvInputs.start(inputs)
        wifi.value = networkName(context)
        whileStarted?.cancel()
        whileStarted = scope.launch {
            launch { forecast.keepFresh(weather) }
            launch { shiftPixels { pixelShift.value = it } }
            launch {
                watchNext.rows().combine(apps.apps) { rows, list -> continueItems(rows, list.associate { it.packageName to it.label }) }
                    .collect { continueWatching.value = it }
            }
            launch { tvSettings.refresh(tv) }
            launch { updates.keepChecking() }
        }
        // Asked only when the launcher appears, so it never opens under a key you're pressing.
        update.askIfNew()
    }

    fun stop() {
        whileStarted?.cancel()
        whileStarted = null
        media.stop()
        apps.stop()
        tvInputs.stop()
        controls.picker = null // its options may be stale by the time the launcher is back
    }

    /**
     * Picks [option] of a TV setting (the one the picker showed, even if the TV's list changed since): shown at once,
     * sent to the TV; read back from the TV if it didn't take it.
     */
    fun pickTv(setting: TvSetting, option: TvOption) {
        tv.value[setting]?.let { c ->
            tv.value = tv.value + (setting to c.copy(value = option.label, selected = c.options.indexOfFirst { it.label == option.label }))
        }
        // Undispatched: apply counts the write before any refresh under way can show what it read before it.
        scope.launch(start = CoroutineStart.UNDISPATCHED) { if (!tvSettings.apply(option)) tvSettings.refresh(tv) }
    }

    /** OK on a Watch from row (DESIGN §6.2 item 2). */
    fun switchInput(input: TvInput) {
        scope.launch { tvInputs.switchTo(input) }
    }

    /**
     * The launcher is in front (activity onResume): it comes back awake, and dims after the idle time (DESIGN §9.2).
     * Living room refreshes only now, and only while it's on screen.
     */
    fun resume() {
        screenOff.value = false
        dim.value = 0f
        inFront()
    }

    /** Another app, the system screensaver or a system menu is in front: nothing dims behind it. */
    fun pause() {
        whileInFront?.cancel()
        whileInFront = null
        polling?.cancel()
        polling = null
    }

    /** Window focus: a system menu shown over the launcher takes it without pausing the activity. */
    fun focusChanged(focused: Boolean) = if (focused) inFront() else pause()

    private fun inFront() {
        idle.touch()
        whileInFront?.cancel()
        whileInFront = scope.launch { idle.run(prefs.settings.map { it.dimAfterMinutes }, dim) }
        // onResume and the window focus that follows both land here: keep the poll that's already running.
        if (polling?.isActive != true) polling = scope.launch { homeAssistant.pollWhile(livingRoomShown) }
    }

    fun go(s: Screen) { _screen.value = s }

    /**
     * Home button: always Home, focus on the first favourite (DESIGN §3). Pressed in another app ([inFront] false), it
     * leaves the update question that [start] has just opened on screen.
     */
    fun goHome(inFront: Boolean = true) {
        screenOff.value = false
        dim.value = 0f
        idle.touch() // the Home key never reaches onKey
        home.focusFirstFavourite()
        controls.picker = null
        updates.cancel() // or its question in another window would go on without us
        if (inFront || _screen.value != Screen.Update) _screen.value = Screen.Home
        if (!inFront) update.askIfNew() // over a side panel (the TV's settings) the launcher never stopped, so no start()
    }

    /** Called for every key the activity sees. Returns true when consumed. */
    fun onKey(e: KeyEvent): Boolean {
        val asleep = screenOff.value || dim.value > 0f
        idle.touch()
        onUserActivity()
        // The first key after dimming or screen-off only wakes the screen (DESIGN §9.2).
        if (asleep) {
            if (e.action == KeyEvent.ACTION_UP) {
                screenOff.value = false
                dim.value = 0f
            }
            return true
        }
        if (e.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            // Ours if we show a session when it goes down; otherwise the system routes the whole press to
            // whatever is playing. Never split a press between the two.
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) mediaKeyOurs = nowPlaying.value != null
            if (!mediaKeyOurs) return false
            if (e.action == KeyEvent.ACTION_UP) playPause()
            return true
        }
        if (!DpadReader.handles(e.keyCode)) return false
        val d = reader.read(e) ?: return true
        when (_screen.value) {
            Screen.Home -> home.onKey(d)
            Screen.Apps -> appsScreen.onKey(d)
            Screen.Controls -> controls.onKey(d)
            Screen.Update -> update.onKey(d)
        }
        return true
    }

    /** Called on every key, for features that care about activity (dim when idle is wired in directly). */
    var onUserActivity: () -> Unit = {}

    /**
     * Current colours. Automatic: light from sunrise to sunset where the TV is, checked every minute (DESIGN §9.7);
     * 7:00 to 19:00 while the place isn't known yet.
     * Any change crossfades over 1 s.
     */
    @Composable
    fun colors(): QuietColors {
        val s by prefs.settings.collectAsStateWithLifecycle()
        val target = when (s.theme) {
            ThemeMode.Dark -> DarkColors
            ThemeMode.Light -> LightColors
            ThemeMode.Automatic -> {
                val p by place.collectAsStateWithLifecycle()
                val now = rememberNow()
                val day = p?.let { isDaytime(now, it.lat, it.lon) } ?: (Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).hour in 7..18)
                if (day) LightColors else DarkColors
            }
        }
        return animateColors(target)
    }

    /** Routes an action to the screen-level handler; used by tests. */
    fun dispatch(d: Dpad) = when (_screen.value) {
        Screen.Home -> home.onKey(d)
        Screen.Apps -> appsScreen.onKey(d)
        Screen.Controls -> controls.onKey(d)
        Screen.Update -> update.onKey(d)
    }
}
