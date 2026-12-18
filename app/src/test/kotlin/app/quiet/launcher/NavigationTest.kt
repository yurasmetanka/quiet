package app.quiet.launcher

import android.view.KeyEvent
import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import app.quiet.launcher.ui.Dpad
import app.quiet.launcher.ui.DpadReader
import app.quiet.launcher.ui.HomeRow
import kotlinx.coroutines.MainScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/** D-pad map of DESIGN §3.1. */
@RunWith(RobolectricTestRunner::class)
class NavigationTest {
    private lateinit var m: LauncherModel

    @Before fun setUp() {
        m = LauncherModel(ApplicationProvider.getApplicationContext(), MainScope())
        Fixtures.fill(m)
    }

    @Test fun upFromFavouritesGoesToControls() {
        m.dispatch(Dpad.Up); assertEquals(Screen.Controls, m.screen.value)
    }

    @Test fun downGoesThroughContinueToApps() {
        m.dispatch(Dpad.Down); assertEquals(HomeRow.Continue, m.home.row)
        m.dispatch(Dpad.Down); assertEquals(Screen.Apps, m.screen.value)
    }

    @Test fun downSkipsHiddenContinue() {
        m.continueWatching.value = emptyList()
        m.dispatch(Dpad.Down); assertEquals(Screen.Apps, m.screen.value)
    }

    @Test fun backOnHomeDoesNothing() {
        m.dispatch(Dpad.Back); assertEquals(Screen.Home, m.screen.value)
    }

    @Test fun rightFromLastContinueReachesMiniPlayer() {
        m.dispatch(Dpad.Down)
        repeat(10) { m.dispatch(Dpad.Right) }
        assertEquals(HomeRow.Mini, m.home.row)
        m.dispatch(Dpad.Left); assertEquals(HomeRow.Continue, m.home.row)
    }

    @Test fun appsGridFillsColumnsFirst() {
        m.go(Screen.Apps)
        m.dispatch(Dpad.Right); assertEquals(6, m.appsScreen.index)
        m.dispatch(Dpad.Down); assertEquals(7, m.appsScreen.index)
        m.dispatch(Dpad.Left); assertEquals(1, m.appsScreen.index)
        m.dispatch(Dpad.Up); m.dispatch(Dpad.Up); assertEquals(Screen.Home, m.screen.value)
    }

    @Test fun holdOkInAppsTogglesFavourite() {
        m.go(Screen.Apps)
        val pkg = m.apps.apps.value[0].packageName
        val before = pkg in m.prefs.settings.value.favourites
        m.dispatch(Dpad.LongOk)
        assertEquals(!before, pkg in m.prefs.settings.value.favourites)
        assertTrue(m.appsScreen.toast != null)
    }

    @Test fun moveModeReorders() {
        val first = m.prefs.settings.value.favourites[0]
        m.dispatch(Dpad.LongOk); m.dispatch(Dpad.Right); m.dispatch(Dpad.Ok)
        assertEquals(first, m.prefs.settings.value.favourites[1])
    }

    @Test fun controlsCategoriesAndBack() {
        m.dispatch(Dpad.Up)
        m.controls.catIndex = 0
        m.dispatch(Dpad.Right); assertTrue(m.controls.inDetail)
        m.dispatch(Dpad.Left); assertTrue(!m.controls.inDetail)
        m.dispatch(Dpad.Back); assertEquals(Screen.Home, m.screen.value)
    }

    @Test fun firstKeyAfterDimOnlyWakes() {
        m.dim.value = 0.75f
        val t = SystemClock.uptimeMillis()
        m.onKey(KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP, 0))
        m.onKey(KeyEvent(t, t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_UP, 0))
        assertEquals(0f, m.dim.value)
        assertEquals(Screen.Home, m.screen.value)
    }

    private fun press(code: Int) {
        val t = SystemClock.uptimeMillis()
        m.onKey(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        m.onKey(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
    }

    private fun idleFor(d: Duration) = shadowOf(Looper.getMainLooper()).idleFor(d)

    @Test fun anyKeyWakesFromScreenOffWithoutActing() {
        m.screenOff.value = true
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertFalse(m.screenOff.value)
        assertEquals(Screen.Home, m.screen.value)
        assertEquals(HomeRow.Favourites, m.home.row)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(HomeRow.Continue, m.home.row)
    }

    @Test fun dimsWhenIdleOnlyWhileInFront() {
        m.resume()
        idleFor(Duration.ofSeconds(119))
        assertEquals(0f, m.dim.value)
        idleFor(Duration.ofSeconds(2))
        assertEquals(DIM_LEVEL, m.dim.value)
        // The waking key doesn't act (DESIGN §9.2).
        press(KeyEvent.KEYCODE_DPAD_UP)
        assertEquals(0f, m.dim.value)
        assertEquals(Screen.Home, m.screen.value)
        // Another app in front: never dims behind it.
        m.pause()
        idleFor(Duration.ofMinutes(10))
        assertEquals(0f, m.dim.value)
    }

    @Test fun homeKeyRestartsTheIdleTimer() {
        m.resume()
        idleFor(Duration.ofSeconds(100))
        m.goHome() // Home arrives as a new intent, not through onKey
        idleFor(Duration.ofSeconds(100))
        assertEquals(0f, m.dim.value)
        idleFor(Duration.ofSeconds(21))
        assertEquals(DIM_LEVEL, m.dim.value)
        // Woken by Home: dims again after another 2 idle minutes.
        m.goHome()
        assertEquals(0f, m.dim.value)
        idleFor(Duration.ofSeconds(119))
        assertEquals(0f, m.dim.value)
        idleFor(Duration.ofSeconds(2))
        assertEquals(DIM_LEVEL, m.dim.value)
        m.pause()
    }

    @Test fun systemMenuOverTheLauncherStopsDimming() {
        m.resume()
        m.focusChanged(false)
        idleFor(Duration.ofMinutes(10))
        assertEquals(0f, m.dim.value)
        m.focusChanged(true)
        idleFor(Duration.ofSeconds(119))
        assertEquals(0f, m.dim.value)
        idleFor(Duration.ofSeconds(2))
        assertEquals(DIM_LEVEL, m.dim.value)
        m.pause()
    }

    @Test fun comesBackToTheFrontAwake() {
        m.screenOff.value = true
        m.dim.value = DIM_LEVEL
        m.resume()
        assertFalse(m.screenOff.value)
        assertEquals(0f, m.dim.value)
        m.pause()
    }

    @Test fun dimOffSettingNeverDims() {
        m.prefs.update { it.copy(dimAfterMinutes = 0) }
        m.resume()
        idleFor(Duration.ofMinutes(30))
        assertEquals(0f, m.dim.value)
        m.pause()
    }

    @Test fun longOkFiresOnceAndSwallowsRelease() {
        val r = DpadReader(600)
        assertNull(r.read(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 0)))
        assertEquals(Dpad.LongOk, r.read(KeyEvent(0, 650, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 5)))
        assertNull(r.read(KeyEvent(0, 700, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 6)))
        assertNull(r.read(KeyEvent(0, 800, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER, 0)))
        assertNull(r.read(KeyEvent(0, 900, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 0)))
        assertEquals(Dpad.Ok, r.read(KeyEvent(0, 950, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER, 0)))
    }
}
