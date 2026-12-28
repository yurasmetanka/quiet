package app.quiet.launcher

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.media.tv.TvContract
import android.net.Uri
import android.view.KeyEvent
import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import app.quiet.launcher.controls.LIVING_ROOM
import app.quiet.launcher.data.HaApi
import app.quiet.launcher.data.LivingRoom
import app.quiet.launcher.data.Prefs
import app.quiet.launcher.data.TvChoice
import app.quiet.launcher.data.TvSetting
import app.quiet.launcher.ui.Dpad
import app.quiet.launcher.ui.DpadReader
import app.quiet.launcher.ui.HomeRow
import app.quiet.launcher.ui.ROWS_BUDGET
import app.quiet.launcher.ui.SliderRow
import app.quiet.launcher.ui.ToggleRow
import app.quiet.launcher.ui.firstVisible
import app.quiet.launcher.ui.glowSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.json.JSONObject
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

    @Test fun continueFocusStaysOnTheListWhenItShrinks() {
        m.dispatch(Dpad.Down)
        repeat(3) { m.dispatch(Dpad.Right) }
        assertEquals(3, m.home.contIndex)
        m.continueWatching.value = Fixtures.cont.take(2) // an app removed items while we were away
        assertEquals(1, m.home.focusedContIndex())
        m.dispatch(Dpad.Left); assertEquals(0, m.home.contIndex)
    }

    @Test fun continueFocusFollowsTheItemWhenTheListResorts() {
        m.dispatch(Dpad.Down)
        repeat(2) { m.dispatch(Dpad.Right) } // Dune: Part Two
        val c = Fixtures.cont
        m.continueWatching.value = listOf(c[2], c[0], c[1], c[3]) // resumed and back: now the newest
        assertEquals(0, m.home.focusedContIndex())
        m.dispatch(Dpad.Right); assertEquals(1, m.home.contIndex)
    }

    @Test fun okOnContinueResumesTheItemElseOpensItsApp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val launcher = ComponentName("pkg.netflix", "pkg.netflix.Main")
        shadowOf(app.packageManager).apply {
            addActivityIfNotPresent(launcher)
            addIntentFilterForActivity(launcher, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER) })
        }
        val resume = Intent(Intent.ACTION_VIEW, Uri.parse("nflx://watch/1")).setPackage("pkg.netflix")
        m.continueWatching.value = listOf(Fixtures.cont[0].copy(packageName = "pkg.netflix", intent = resume))
        m.dispatch(Dpad.Down); m.dispatch(Dpad.Ok)
        assertEquals("nflx://watch/1", shadowOf(app).nextStartedActivity.dataString)
        // The app no longer takes the item's intent: open the app instead.
        shadowOf(app).checkActivities(true)
        m.dispatch(Dpad.Ok)
        assertEquals(launcher, shadowOf(app).nextStartedActivity.component)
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
        val before = pkg in m.prefs.settings.value.favourites!!
        m.dispatch(Dpad.LongOk)
        assertEquals(!before, pkg in m.prefs.settings.value.favourites!!)
        assertTrue(m.appsScreen.toast != null)
    }

    @Test fun holdOkWithNothingPinnedKeepsTheShownFavourites() {
        m.prefs.update { it.copy(favourites = null) }
        val shown = m.home.favourites().map { it.packageName }
        assertEquals(5, shown.size)
        m.go(Screen.Apps)
        m.dispatch(Dpad.Right) // index 6: not one of the first 5
        val pkg = m.apps.apps.value[6].packageName
        m.dispatch(Dpad.LongOk)
        assertEquals(shown + pkg, m.prefs.settings.value.favourites)
        assertEquals("Added to Home", m.appsScreen.toast)
    }

    @Test fun holdOkWithNothingPinnedRemovesOneOfTheShownFavourites() {
        m.prefs.update { it.copy(favourites = null) }
        val shown = m.home.favourites().map { it.packageName }
        m.go(Screen.Apps)
        m.dispatch(Dpad.Down); m.dispatch(Dpad.Down) // index 2: one of the first 5
        val pkg = m.apps.apps.value[2].packageName
        m.dispatch(Dpad.LongOk)
        assertEquals(shown - pkg, m.prefs.settings.value.favourites)
        assertEquals("Removed from Home", m.appsScreen.toast)
    }

    @Test fun homeFocusFollowsAShorterFavouritesRow() {
        m.continueWatching.value = emptyList()
        m.prefs.update { it.copy(favourites = null) }
        repeat(4) { m.dispatch(Dpad.Right) } // the 5th favourite
        m.dispatch(Dpad.Down); assertEquals(Screen.Apps, m.screen.value)
        m.dispatch(Dpad.LongOk) // removes the 1st app from Home: 4 left
        m.dispatch(Dpad.Back)
        val favs = m.prefs.settings.value.favourites!!
        assertEquals(4, favs.size)
        assertEquals(3, m.home.focusedFavIndex())
        m.dispatch(Dpad.LongOk); m.dispatch(Dpad.Left); m.dispatch(Dpad.Ok) // move mode on the last one, no crash
        assertEquals(listOf(favs[0], favs[1], favs[3], favs[2]), m.prefs.settings.value.favourites)
    }

    /** Hold OK in Apps on the only app on Home, as a user would. */
    private fun removeTheLastFavourite(index: Int) {
        m.prefs.update { it.copy(favourites = listOf(m.apps.apps.value[index].packageName)) }
        m.go(Screen.Apps)
        m.appsScreen.index = index
        m.dispatch(Dpad.LongOk)
        assertEquals("Removed from Home", m.appsScreen.toast)
    }

    @Test fun removingTheLastFavouriteLeavesHomeWithoutFavourites() {
        for (index in listOf(0, 12)) { // one of the first 5 apps, and one that isn't
            removeTheLastFavourite(index)
            assertTrue(m.home.favourites().isEmpty())
            // Still so after a restart.
            assertEquals(emptyList<String>(), Prefs(m.context).settings.value.favourites)
        }
        m.dispatch(Dpad.LongOk) // and back: only that app
        assertEquals("Added to Home", m.appsScreen.toast)
        assertEquals(listOf(m.apps.apps.value[12]), m.home.favourites())
    }

    @Test fun nothingPinnedYetSurvivesARestart() {
        m.prefs.update { it.copy(favourites = null) }
        assertNull(Prefs(m.context).settings.value.favourites)
        // What older versions stored for it.
        m.context.getSharedPreferences("quiet", Context.MODE_PRIVATE).edit().putString("favourites", "").commit()
        assertNull(Prefs(m.context).settings.value.favourites)
        m.context.getSharedPreferences("quiet", Context.MODE_PRIVATE).edit().putString("favourites", "pkg.b,pkg.a").commit()
        assertEquals(listOf("pkg.b", "pkg.a"), Prefs(m.context).settings.value.favourites)
    }

    @Test fun withoutFavouritesHomeStartsOnContinueWatching() {
        removeTheLastFavourite(0)
        m.dispatch(Dpad.Back)
        assertEquals(HomeRow.Continue, m.home.focusedRow())
        m.dispatch(Dpad.Right); assertEquals(1, m.home.focusedContIndex())
        m.goHome() // the Home button: the first item
        assertEquals(HomeRow.Continue, m.home.focusedRow()); assertEquals(0, m.home.focusedContIndex())
        repeat(10) { m.dispatch(Dpad.Right) }
        assertEquals(HomeRow.Mini, m.home.row)
        m.dispatch(Dpad.Up); assertEquals(Screen.Controls, m.screen.value)
        m.dispatch(Dpad.Back); m.dispatch(Dpad.Left); assertEquals(HomeRow.Continue, m.home.row)
        m.dispatch(Dpad.Up); assertEquals(Screen.Controls, m.screen.value)
        m.dispatch(Dpad.Back); m.dispatch(Dpad.Down); assertEquals(Screen.Apps, m.screen.value)
    }

    @Test fun withoutFavouritesOrContinueUpAndDownStillWork() {
        m.continueWatching.value = emptyList()
        removeTheLastFavourite(0)
        m.dispatch(Dpad.Back)
        for (d in listOf(Dpad.Left, Dpad.Right, Dpad.Ok, Dpad.LongOk, Dpad.Back)) {
            m.dispatch(d)
            assertEquals(Screen.Home, m.screen.value); assertEquals(-1, m.home.moving)
        }
        assertNull(glowSource(m))
        m.dispatch(Dpad.Up); assertEquals(Screen.Controls, m.screen.value)
        m.dispatch(Dpad.Back); m.dispatch(Dpad.Down); assertEquals(Screen.Apps, m.screen.value)
        m.dispatch(Dpad.Back)
        m.continueWatching.value = Fixtures.cont // something to continue: focus lands on it
        assertEquals(HomeRow.Continue, m.home.focusedRow())
    }

    @Test fun moveModeReorders() {
        val first = m.prefs.settings.value.favourites!![0]
        m.dispatch(Dpad.LongOk); m.dispatch(Dpad.Right); m.dispatch(Dpad.Ok)
        assertEquals(first, m.prefs.settings.value.favourites!![1])
    }

    @Test fun moveModeWithNothingPinnedPinsTheShownAppsInTheNewOrder() {
        m.prefs.update { it.copy(favourites = null) }
        val shown = m.home.favourites().map { it.packageName }
        m.dispatch(Dpad.LongOk); assertEquals(0, m.home.moving)
        m.dispatch(Dpad.Right); m.dispatch(Dpad.Back)
        assertEquals(-1, m.home.moving)
        assertEquals(listOf(shown[1], shown[0]) + shown.drop(2), m.prefs.settings.value.favourites)
    }

    @Test fun controlsCategoriesAndBack() {
        m.dispatch(Dpad.Up)
        m.controls.catIndex = 0
        m.dispatch(Dpad.Right); assertTrue(m.controls.inDetail)
        m.dispatch(Dpad.Left); assertTrue(!m.controls.inDetail)
        m.dispatch(Dpad.Back); assertEquals(Screen.Home, m.screen.value)
    }

    private fun into(category: String) {
        m.dispatch(Dpad.Up)
        m.controls.catIndex = m.controls.categories().indexOfFirst { it.id == category }
        m.dispatch(Dpad.Right)
    }

    @Test fun soundAndPictureRows() {
        val rows = { m.controls.categories().first { it.id == "sound" }.rows.map { it.label } }
        assertEquals(listOf("Sound output", "Picture mode", "Ambilight", "Sleep timer", "Wi-Fi", "Turn screen off"), rows())
        // Without the TV's API: Sound output and Picture mode open the TV's settings; Ambilight and Sleep timer hide.
        m.tv.value = emptyMap()
        assertEquals(listOf("Sound output", "Picture mode", "Wi-Fi", "Turn screen off"), rows())
    }

    @Test fun longPickerFollowsFocusAndPicks() {
        into("sound")
        m.dispatch(Dpad.Down) // Picture mode
        m.dispatch(Dpad.Ok)
        val c = m.controls
        assertEquals("Picture mode", c.picker?.label)
        assertEquals(6, c.pickerIndex) // the current style, Filmmaker
        assertEquals(1, c.pickerTop) // six options on screen, the current one at the bottom
        repeat(4) { m.dispatch(Dpad.Down) }
        assertEquals(10, c.pickerIndex)
        assertEquals(5, c.pickerTop)
        m.dispatch(Dpad.Down)
        assertEquals(10, c.pickerIndex) // the last option stays
        repeat(6) { m.dispatch(Dpad.Up) }
        assertEquals(4, c.pickerIndex)
        assertEquals(4, c.pickerTop)
        m.dispatch(Dpad.Ok)
        assertNull(c.picker)
        assertTrue(c.inDetail)
        assertEquals(1, c.rowIndex)
        assertEquals(TvChoice("Standard", Fixtures.tv.getValue(TvSetting.PictureMode).options, 4), m.tv.value[TvSetting.PictureMode])
    }

    @Test fun backLeavesAPickerWithoutPicking() {
        into("sound")
        m.dispatch(Dpad.Down); m.dispatch(Dpad.Down) // Ambilight
        m.dispatch(Dpad.Ok)
        assertEquals("Ambilight", m.controls.picker?.label)
        m.dispatch(Dpad.Up)
        m.dispatch(Dpad.Back)
        assertNull(m.controls.picker)
        assertEquals(Fixtures.tv[TvSetting.Ambilight], m.tv.value[TvSetting.Ambilight])
    }

    @Test fun aPickerPicksWhatItShows() {
        into("sound")
        m.dispatch(Dpad.Down) // Picture mode
        m.dispatch(Dpad.Ok)
        val shown = m.controls.picker!!.options!![m.controls.pickerIndex]
        // The TV's list changes while the picker is open (HDR content starts): the first option goes.
        val c = m.tv.value.getValue(TvSetting.PictureMode)
        m.tv.value = m.tv.value + (TvSetting.PictureMode to c.copy(options = c.options.drop(1), selected = c.selected - 1))
        m.dispatch(Dpad.Ok)
        assertEquals(shown, m.tv.value.getValue(TvSetting.PictureMode).value)
        assertEquals(c.selected - 1, m.tv.value.getValue(TvSetting.PictureMode).selected)
    }

    @Test fun homeOrLeavingClosesAnOpenPicker() {
        into("sound")
        m.dispatch(Dpad.Down) // Picture mode
        m.dispatch(Dpad.Ok)
        assertEquals("Picture mode", m.controls.picker?.label)
        m.stop() // another app comes to the front; the TV's lists are read again on the way back
        assertNull(m.controls.picker)
        m.dispatch(Dpad.Ok)
        assertEquals("Picture mode", m.controls.picker?.label)
        m.goHome()
        assertNull(m.controls.picker)
        assertEquals(Fixtures.tv[TvSetting.PictureMode], m.tv.value[TvSetting.PictureMode])
    }

    @Test fun okOnAnInputSwitchesTheTvToIt() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val view = Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput("hdmi2"))
        val tvApp = ResolveInfo().apply { activityInfo = ActivityInfo().apply { packageName = "org.droidtv.playtv"; name = "PlayTvActivity" } }
        shadowOf(app.packageManager).addResolveInfoForIntent(view, tvApp)
        into("inputs")
        m.dispatch(Dpad.Down) // Desk PC, HDMI 2
        m.dispatch(Dpad.Ok)
        shadowOf(Looper.getMainLooper()).idle()
        val started = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals("content://android.media.tv/passthrough/hdmi2", started.dataString)
    }

    @Test fun watchFromHidesWithoutInputs() {
        assertTrue(m.controls.categories().any { it.id == "inputs" })
        m.inputs.value = emptyList()
        assertTrue(m.controls.categories().none { it.id == "inputs" })
    }

    private fun openNowPlaying() {
        m.dispatch(Dpad.Up)
        m.controls.catIndex = m.controls.categories().indexOfFirst { it.id == "playing" }
    }

    @Test fun nowPlayingButtonsStartOnPlayPause() {
        var calls = ""
        m.playPause = { calls += "p" }; m.skipNext = { calls += "n" }; m.skipPrevious = { calls += "b" }
        openNowPlaying()
        m.dispatch(Dpad.Right)
        assertTrue(m.controls.inDetail); assertEquals(1, m.controls.subIndex)
        m.dispatch(Dpad.Ok)
        m.dispatch(Dpad.Right); m.dispatch(Dpad.Right); assertEquals(2, m.controls.subIndex)
        m.dispatch(Dpad.Ok)
        m.dispatch(Dpad.Left); m.dispatch(Dpad.Left); assertEquals(0, m.controls.subIndex)
        m.dispatch(Dpad.Ok)
        assertEquals("pnb", calls)
        m.dispatch(Dpad.Left); assertTrue(!m.controls.inDetail) // ← on the first button leaves the list
    }

    @Test fun nothingPlayingHasNoList() {
        m.nowPlaying.value = null
        openNowPlaying()
        assertEquals("Nothing playing", m.controls.categories().first { it.id == "playing" }.heading)
        m.dispatch(Dpad.Right); assertTrue(!m.controls.inDetail)
    }

    @Test fun noMediaAccessSaysHowToFixIt() {
        m.nowPlaying.value = null
        m.mediaAccess.value = false
        val cat = m.controls.categories().first { it.id == "playing" }
        assertEquals("Nothing playing", cat.heading)
        assertTrue(cat.description!!.contains("./install.sh"))
        assertTrue(cat.rows.isEmpty())
    }

    @Test fun playbackStoppingUnderFocusReturnsToCategory() {
        openNowPlaying()
        val ci = m.controls.catIndex
        m.dispatch(Dpad.Right); assertTrue(m.controls.inDetail)
        m.nowPlaying.value = null
        assertTrue(!m.controls.inDetail(m.controls.categories()[ci])) // drawn on the category at once
        m.dispatch(Dpad.Up) // and the next key acts there
        assertTrue(!m.controls.inDetail); assertEquals(ci - 1, m.controls.catIndex)
    }

    @Test fun miniPlayerFocusFallsBackWhenPlaybackStops() {
        m.dispatch(Dpad.Down)
        repeat(10) { m.dispatch(Dpad.Right) }
        assertEquals(HomeRow.Mini, m.home.row)
        m.nowPlaying.value = null
        assertEquals(HomeRow.Continue, m.home.focusedRow())
        m.dispatch(Dpad.Left)
        assertEquals(HomeRow.Continue, m.home.row); assertEquals(Fixtures.cont.size - 2, m.home.contIndex)
    }

    @Test fun mediaKeyControlsTheSessionOrPassesThrough() {
        var calls = 0
        m.playPause = { calls++ }
        val t = SystemClock.uptimeMillis()
        val down = KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0)
        val up = KeyEvent(t, t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0)
        assertTrue(m.onKey(down)); assertTrue(m.onKey(up))
        assertEquals(1, calls)
        // No session we can see: the system routes the key to whatever is playing.
        m.nowPlaying.value = null
        assertTrue(!m.onKey(down)); assertTrue(!m.onKey(up))
        assertEquals(1, calls)
    }

    @Test fun mediaKeyPressIsNeverSplit() {
        var calls = 0
        m.playPause = { calls++ }
        val t = SystemClock.uptimeMillis()
        val down = KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0)
        val up = KeyEvent(t, t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0)
        // The system's down resumes a session we didn't show; its up must go to the system too.
        m.nowPlaying.value = null
        assertTrue(!m.onKey(down))
        m.nowPlaying.value = Fixtures.playing
        assertTrue(!m.onKey(up))
        assertEquals(0, calls)
        // And the other way round: a press that started as ours ends as ours.
        assertTrue(m.onKey(down))
        m.nowPlaying.value = null
        assertTrue(m.onKey(up))
        assertEquals(1, calls)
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

    /* ---------- Controls › Living room (DESIGN §6.2 row types) ---------- */

    private val sent = mutableListOf<String>()

    private fun openLivingRoom() {
        m.homeAssistant.io = Dispatchers.Unconfined
        m.homeAssistant.connect = {
            object : HaApi {
                override fun states() = throw java.io.IOException("not in this test")
                override fun template(template: String) = throw java.io.IOException("not in this test")
                override fun call(domain: String, service: String, data: JSONObject) { sent += "$domain.$service $data" }
            }
        }
        m.dispatch(Dpad.Up)
        m.controls.catIndex = m.controls.categories().indexOfFirst { it.id == LIVING_ROOM }
    }

    private fun entity(id: String) = (m.livingRoom.value as LivingRoom.Ready).room.entities.first { it.id == id }

    @Test fun livingRoomRows() {
        openLivingRoom()
        m.dispatch(Dpad.Right)                             // into the list: Ceiling lights, 40%
        assertTrue(m.controls.inDetail)
        m.dispatch(Dpad.Right)                             // → +10%, shown at once
        assertEquals(0.5f, entity("light.ceiling").level, 0.003f)
        m.dispatch(Dpad.Left); m.dispatch(Dpad.Left)       // ← −10% twice; ← doesn't leave a slider
        assertEquals(0.3f, entity("light.ceiling").level, 0.003f)
        assertTrue(m.controls.inDetail)
        m.dispatch(Dpad.Ok)                                // OK: off
        assertFalse(entity("light.ceiling").isOn)
        m.dispatch(Dpad.Down); m.dispatch(Dpad.Ok)         // Desk lamp: toggles off
        assertFalse(entity("light.desk_lamp").isOn)
        m.dispatch(Dpad.Down); m.dispatch(Dpad.Right)      // Heater: +0.5°
        assertEquals(21.5, entity("climate.heater").target!!, 0.0)
        m.dispatch(Dpad.Down)                              // Scenes: first pill
        m.dispatch(Dpad.Right); m.dispatch(Dpad.Right); m.dispatch(Dpad.Right)
        assertEquals(2, m.controls.subIndex)               // stops at the last pill
        m.dispatch(Dpad.Left); m.dispatch(Dpad.Ok)         // Evening
        m.dispatch(Dpad.Left); m.dispatch(Dpad.Left)       // ← on the first pill leaves the list
        assertFalse(m.controls.inDetail)
        shadowOf(Looper.getMainLooper()).idle()
        // Keys faster than HA answers: each device gets only its latest change.
        assertEquals(
            listOf(
                """light.turn_off {"entity_id":"light.ceiling"}""",
                """light.turn_off {"entity_id":"light.desk_lamp"}""",
                """climate.set_temperature {"entity_id":"climate.heater","temperature":21.5}""",
                """scene.turn_on {"entity_id":"scene.evening"}""",
            ),
            sent,
        )
    }

    @Test fun livingRoomRowTypes() {
        val rows = m.controls.categories().first { it.id == LIVING_ROOM }.rows
        assertEquals("40%", (rows[0] as SliderRow).text)
        assertTrue(rows[1] is ToggleRow)
        m.livingRoom.value = LivingRoom.Ready(Fixtures.room.copy(entities = Fixtures.room.entities.map { it.copy(state = "off") }))
        assertEquals("Off", (m.controls.categories().first { it.id == LIVING_ROOM }.rows[0] as SliderRow).text)
    }

    @Test fun cantReachShowsTheLineAndNoRows() {
        m.livingRoom.value = LivingRoom.Unreachable
        val cat = m.controls.categories().first { it.id == LIVING_ROOM }
        assertEquals("Can't reach the living room right now", cat.description)
        assertTrue(cat.rows.isEmpty())
        openLivingRoom()
        m.dispatch(Dpad.Right)
        assertFalse(m.controls.inDetail)
    }

    @Test fun rowsGoingAwayPutFocusBackOnTheCategory() {
        openLivingRoom()
        m.dispatch(Dpad.Right); m.dispatch(Dpad.Down)
        val living = m.controls.catIndex
        m.livingRoom.value = LivingRoom.Unreachable        // HA stopped answering while focus was in its rows
        m.dispatch(Dpad.Down)                              // acts on the categories again
        assertFalse(m.controls.inDetail)
        assertEquals(living + 1, m.controls.catIndex)
    }

    @Test fun focusStaysOnTheDeviceWhenRowsChange() {
        openLivingRoom()
        m.dispatch(Dpad.Right); m.dispatch(Dpad.Down)      // Desk lamp
        // A refresh: the ceiling light went unavailable, so everything moved up a row.
        m.livingRoom.value = LivingRoom.Ready(Fixtures.room.copy(entities = Fixtures.room.entities.drop(1)))
        val rows = m.controls.categories().first { it.id == LIVING_ROOM }.rows
        assertEquals(0, m.controls.focusedRow(rows))
        m.dispatch(Dpad.Ok)                                // still the desk lamp, not the heater
        assertFalse(entity("light.desk_lamp").isOn)
        assertEquals(21.0, entity("climate.heater").target!!, 0.0)
        m.dispatch(Dpad.Down)
        assertEquals(1, m.controls.rowIndex)               // the heater, the row under it now
    }

    @Test fun focusFollowsTheDeviceNotItsName() {
        openLivingRoom()
        val lamp = Fixtures.room.entities[1]
        val two = listOf(lamp.copy(id = "light.l1", name = "Lamp"), lamp.copy(id = "light.l2", name = "Lamp"))
        m.livingRoom.value = LivingRoom.Ready(Fixtures.room.copy(entities = two))
        m.dispatch(Dpad.Right); m.dispatch(Dpad.Down)      // the second "Lamp"
        m.livingRoom.value = LivingRoom.Ready(Fixtures.room.copy(entities = listOf(Fixtures.room.entities[0]) + two))
        m.dispatch(Dpad.Ok)
        assertTrue(entity("light.l1").isOn)
        assertFalse(entity("light.l2").isOn)
    }

    @Test fun aVeryDimLightCanStillBeTurnedOff() {
        openLivingRoom()
        m.livingRoom.value = LivingRoom.Ready(
            Fixtures.room.copy(entities = listOf(Fixtures.room.entities[0].copy(brightness = 2))),
        )
        assertEquals("1%", (m.controls.categories().first { it.id == LIVING_ROOM }.rows[0] as SliderRow).text)
        m.dispatch(Dpad.Right); m.dispatch(Dpad.Left)
        assertFalse(entity("light.ceiling").isOn)
    }

    @Test fun longListsKeepTheFocusedRowInView() {
        val rows = List(10) { i -> ToggleRow("Light $i", false) {} }
        assertEquals(630, ROWS_BUDGET)
        assertEquals(0, firstVisible(rows, 5, 0))        // rows 0..5 fit (600 px)
        assertEquals(1, firstVisible(rows, 6, 0))        // ↓ past the bottom: one row moves out at the top
        assertEquals(4, firstVisible(rows, 9, 1))
        assertEquals(4, firstVisible(rows, 5, 4))        // ↑ within the window: it stays
        assertEquals(3, firstVisible(rows, 3, 4))        // ↑ past the top
        assertEquals(0, firstVisible(rows.take(3), 2, 6)) // rows went away: the window fills up again
        openLivingRoom()
        m.livingRoom.value = LivingRoom.Ready(
            Fixtures.room.copy(entities = List(12) { Fixtures.room.entities[1].copy(id = "light.l$it", name = "Lamp $it") }),
        )
        m.dispatch(Dpad.Right)
        repeat(11) { m.dispatch(Dpad.Down) }
        assertEquals(11, m.controls.rowIndex)
        assertEquals(6, m.controls.rowFirst)
        repeat(3) { m.dispatch(Dpad.Up) }
        assertEquals(6, m.controls.rowFirst)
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
