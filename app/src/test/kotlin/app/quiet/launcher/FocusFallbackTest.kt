package app.quiet.launcher

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.quiet.launcher.controls.LIVING_ROOM
import app.quiet.launcher.data.LivingRoom
import app.quiet.launcher.ui.Dpad
import app.quiet.launcher.ui.HomeRow
import app.quiet.launcher.ui.QuietRoot
import kotlinx.coroutines.MainScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Focus on something that goes away falls back, and stays there when it comes back (no key pressed). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-xhdpi")
class FocusFallbackTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var m: LauncherModel

    @Before fun setUp() {
        m = LauncherModel(ApplicationProvider.getApplicationContext(), MainScope())
        Fixtures.fill(m)
        // The clocks on screen tick forever: step time by hand instead of waiting for idle.
        rule.mainClock.autoAdvance = false
    }

    private fun settle() = rule.mainClock.advanceTimeBy(500)

    @Test fun nowPlayingButtons() {
        m.dispatch(Dpad.Up)
        m.controls.catIndex = m.controls.categories().indexOfFirst { it.id == "playing" }
        m.dispatch(Dpad.Right)
        rule.setContent { QuietRoot(m) }
        settle()
        assertTrue(m.controls.inDetail)

        m.nowPlaying.value = null
        settle()
        assertFalse(m.controls.inDetail)

        m.nowPlaying.value = Fixtures.playing
        settle()
        assertFalse(m.controls.inDetail)
    }

    @Test fun livingRoomRows() {
        m.dispatch(Dpad.Up)
        m.controls.catIndex = m.controls.categories().indexOfFirst { it.id == LIVING_ROOM }
        m.dispatch(Dpad.Right)
        rule.setContent { QuietRoot(m) }
        settle()
        assertTrue(m.controls.inDetail)

        m.livingRoom.value = LivingRoom.Unreachable // Home Assistant stopped answering
        settle()
        assertFalse(m.controls.inDetail)

        m.livingRoom.value = LivingRoom.Ready(Fixtures.room)
        settle()
        assertFalse(m.controls.inDetail)
    }

    @Test fun miniPlayer() {
        m.dispatch(Dpad.Down)
        repeat(10) { m.dispatch(Dpad.Right) }
        rule.setContent { QuietRoot(m) }
        settle()
        assertEquals(HomeRow.Mini, m.home.row)

        m.nowPlaying.value = null
        settle()
        assertEquals(HomeRow.Continue, m.home.row)

        m.nowPlaying.value = Fixtures.playing
        settle()
        assertEquals(HomeRow.Continue, m.home.row)
    }
}
