package app.quiet.launcher

import android.content.Context
import android.provider.Settings
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import app.quiet.launcher.controls.LIVING_ROOM
import app.quiet.launcher.data.LivingRoom
import app.quiet.launcher.data.Release
import app.quiet.launcher.data.ThemeMode
import app.quiet.launcher.data.UpdateStep
import app.quiet.launcher.ui.Dpad
import app.quiet.launcher.ui.QuietRoot
import app.quiet.launcher.ui.wallClock
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.MainScope
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Renders every screen at 1920x1080 into app/build/outputs/roborazzi/. tools/screenshots.sh runs this and puts the
 * README's ones in docs/screenshots/.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-xhdpi", sdk = [35])
class ScreenshotTest {
    @get:Rule val rule = createComposeRule()

    @After fun realTime() { wallClock = System::currentTimeMillis }

    /** The model of the last [shoot], for checks after the picture. */
    private lateinit var shot: LauncherModel

    /** [setup] runs before the screen is drawn. */
    private fun shoot(name: String, theme: ThemeMode, setup: (LauncherModel) -> Unit = {}) = shoot(name, theme, emptyList(), setup)

    /** [keys] are pressed after the screen is drawn, as on the TV, so the drawn focus must follow them. */
    private fun shoot(name: String, theme: ThemeMode, keys: List<Dpad>, setup: (LauncherModel) -> Unit = {}) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, "24")
        val evening = LocalDateTime.of(2026, 11, 28, 20, 47).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        wallClock = { evening }
        val m = LauncherModel(context, MainScope())
        shot = m
        Fixtures.fill(m)
        m.prefs.update { it.copy(theme = theme) }
        setup(m)
        rule.setContent { QuietRoot(m) }
        keys.forEach { rule.runOnIdle { m.dispatch(it) }; rule.mainClock.advanceTimeBy(500) }
        rule.mainClock.advanceTimeBy(2000)
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    private fun livingRoom(m: LauncherModel) {
        m.dispatch(Dpad.Up)
        m.controls.catIndex = m.controls.categories().indexOfFirst { c -> c.id == LIVING_ROOM }
    }

    @Test fun darkHome() = shoot("dark-home", ThemeMode.Dark)
    @Test fun lightHome() = shoot("light-home", ThemeMode.Light)
    /** Focus on Continue watching (DESIGN §6.1: as on the Apps grid). */
    @Test fun darkHomeContinueFocused() {
        shoot("dark-home-continue-focused", ThemeMode.Dark, keys = listOf(Dpad.Down, Dpad.Right, Dpad.Right))
        // Keys pressed while Home is on screen move the drawn focus too (it once stayed on the first item).
        rule.onNodeWithText(Fixtures.cont[2].title).assertIsSelected()
        rule.onNodeWithText(Fixtures.cont[0].title).assertIsNotSelected()
    }
    @Test fun lightHomeContinueFocused() = shoot("light-home-continue-focused", ThemeMode.Light, keys = listOf(Dpad.Down, Dpad.Right))
    /** Six items with a long title (420 px, DESIGN §10), focus on the last: the row scrolls to keep it in view. */
    @Test fun darkHomeContinueScrolled() = shoot("dark-home-continue-scrolled", ThemeMode.Dark) {
        it.continueWatching.value = Fixtures.cont + Fixtures.cont.take(2).map { c -> c.copy(title = "${c.title}: The Extended Director's Cut, Part Two") }
        it.dispatch(Dpad.Down)
        repeat(5) { _ -> it.dispatch(Dpad.Right) }
    }
    /** Every favourite removed, so the row is hidden and focus is on Continue watching (DESIGN §10). */
    @Test fun darkHomeNoFavourites() {
        shoot("dark-home-no-favourites", ThemeMode.Dark)
        rule.onNodeWithText("Favourites", ignoreCase = true).assertExists()
        rule.runOnIdle { shot.prefs.update { s -> s.copy(favourites = emptyList()) } }
        rule.mainClock.advanceTimeBy(2000)
        rule.onNodeWithText("Favourites", ignoreCase = true).assertDoesNotExist()
        rule.onNodeWithText(Fixtures.cont[0].title).assertIsSelected()
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/dark-home-no-favourites.png")
    }
    @Test fun lightHomeNoFavourites() = shoot("light-home-no-favourites", ThemeMode.Light) { it.prefs.update { s -> s.copy(favourites = emptyList()) } }
    @Test fun darkHomeMoving() = shoot("dark-home-moving", ThemeMode.Dark, keys = listOf(Dpad.Right, Dpad.LongOk, Dpad.Right))
    @Test fun lightHomeMoving() = shoot("light-home-moving", ThemeMode.Light, keys = listOf(Dpad.Right, Dpad.LongOk, Dpad.Right))

    @Test fun darkApps() = shoot("dark-apps", ThemeMode.Dark) { it.dispatch(Dpad.Down); it.dispatch(Dpad.Down); it.appsScreen.index = 12 }
    /** Nothing pinned, so the first 5 apps are on Home and carry the dot (DESIGN §10). */
    @Test fun darkAppsNothingPinned() = shoot("dark-apps-nothing-pinned", ThemeMode.Dark) {
        it.prefs.update { s -> s.copy(favourites = null) }; it.dispatch(Dpad.Down); it.dispatch(Dpad.Down); it.appsScreen.index = 12
    }
    @Test fun lightApps() = shoot("light-apps", ThemeMode.Light) { it.dispatch(Dpad.Down); it.dispatch(Dpad.Down); it.appsScreen.index = 12 }
    @Test fun darkControlsAppearance() = shoot("dark-controls-appearance", ThemeMode.Dark) {
        it.dispatch(Dpad.Up)
        it.controls.catIndex = it.controls.categories().indexOfFirst { c -> c.id == "appearance" }
    }
    @Test fun darkControlsSound() = shoot("dark-controls-sound-picture", ThemeMode.Dark) {
        it.dispatch(Dpad.Up); it.controls.catIndex = 0; it.dispatch(Dpad.Right)
    }
    @Test fun lightControlsSound() = shoot("light-controls-sound-picture", ThemeMode.Light) { controls(it, "sound") }
    @Test fun darkControlsWatchFrom() = shoot("dark-controls-watch-from", ThemeMode.Dark) { controls(it, "inputs") }
    @Test fun lightControlsWatchFrom() = shoot("light-controls-watch-from", ThemeMode.Light) { controls(it, "inputs") }
    /** The Picture mode picker (DESIGN §6.2.1), scrolled to keep the current style in view. */
    @Test fun darkPicturePicker() = shoot("dark-controls-picture-picker", ThemeMode.Dark) {
        controls(it, "sound"); it.dispatch(Dpad.Right); it.dispatch(Dpad.Down); it.dispatch(Dpad.Ok)
    }

    private fun controls(m: LauncherModel, category: String) {
        m.dispatch(Dpad.Up)
        m.controls.catIndex = m.controls.categories().indexOfFirst { c -> c.id == category }
    }

    // Living room with the category focused, then focus inside: the slider, the stepper and a scene.
    @Test fun darkControlsLivingRoom() {
        shoot("dark-controls-living-room", ThemeMode.Dark, ::livingRoom)
        assertTrue(shot.livingRoomShown.value) // Home Assistant is asked only while it's on screen
    }
    @Test fun lightControlsLivingRoom() = shoot("light-controls-living-room", ThemeMode.Light, ::livingRoom)
    @Test fun darkControlsLivingRoomSlider() = shoot("dark-controls-living-room-slider", ThemeMode.Dark) {
        livingRoom(it); it.dispatch(Dpad.Right)
    }
    @Test fun darkControlsLivingRoomStepper() = shoot("dark-controls-living-room-stepper", ThemeMode.Dark) {
        livingRoom(it); it.dispatch(Dpad.Right); it.dispatch(Dpad.Down); it.dispatch(Dpad.Down)
    }
    @Test fun lightControlsLivingRoomScene() = shoot("light-controls-living-room-scene", ThemeMode.Light) {
        livingRoom(it); it.dispatch(Dpad.Right); repeat(3) { _ -> it.dispatch(Dpad.Down) }; it.dispatch(Dpad.Right)
    }
    @Test fun darkControlsLivingRoomUnreachable() = shoot("dark-controls-living-room-unreachable", ThemeMode.Dark) {
        it.livingRoom.value = LivingRoom.Unreachable; livingRoom(it)
    }

    private fun nowPlaying(m: LauncherModel) {
        m.dispatch(Dpad.Up)
        m.controls.catIndex = m.controls.categories().indexOfFirst { c -> c.id == "playing" }
    }
    @Test fun darkControlsNowPlaying() = shoot("dark-controls-now-playing", ThemeMode.Dark, ::nowPlaying)
    @Test fun lightControlsNowPlaying() = shoot("light-controls-now-playing", ThemeMode.Light, ::nowPlaying)
    /** Focus on the pause button (DESIGN §5.4 slab). */
    @Test fun darkControlsNowPlayingFocused() = shoot("dark-controls-now-playing-focused", ThemeMode.Dark) { nowPlaying(it); it.dispatch(Dpad.Right) }
    @Test fun lightControlsNowPlayingFocused() = shoot("light-controls-now-playing-focused", ThemeMode.Light) { nowPlaying(it); it.dispatch(Dpad.Right) }
    /** DESIGN §10 "No media session"; and without listener access, with the install.sh hint. */
    @Test fun darkControlsNothingPlaying() = shoot("dark-controls-nothing-playing", ThemeMode.Dark) { it.nowPlaying.value = null; nowPlaying(it) }
    @Test fun darkControlsNoMediaAccess() = shoot("dark-controls-no-media-access", ThemeMode.Dark) {
        it.nowPlaying.value = null; it.mediaAccess.value = false; nowPlaying(it)
    }

    /** The update question (DESIGN §6.4), its progress, a failure, and where "Later" leaves it. */
    private fun update(m: LauncherModel, step: UpdateStep = UpdateStep.Ask) {
        m.updates.release.value = Release("99.0.0", "", 1); m.update.open(); m.updates.step.value = step
    }
    @Test fun darkUpdate() = shoot("dark-update", ThemeMode.Dark) { update(it) }
    @Test fun lightUpdate() = shoot("light-update", ThemeMode.Light) { update(it) }
    @Test fun darkUpdateDownloading() = shoot("dark-update-downloading", ThemeMode.Dark) { update(it, UpdateStep.Downloading(42)) }
    @Test fun darkUpdateFailed() = shoot("dark-update-failed", ThemeMode.Dark) {
        update(it, UpdateStep.Failed("The download didn't finish. Is the TV online?")); it.dispatch(Dpad.Down)
    }
    @Test fun darkControlsUpdate() = shoot("dark-controls-update", ThemeMode.Dark) {
        it.updates.release.value = Release("99.0.0", "", 1); controls(it, "update"); it.dispatch(Dpad.Right)
    }

    /** Colour from what's on (DESIGN §8), with banners and an album of one colour. */
    private fun colour(m: LauncherModel) {
        m.prefs.update { it.copy(colourFromWhatsOn = true) }
        m.glow.work = EmptyCoroutineContext
        m.glow.colours.appArt = { pkg -> Fixtures.bannerColours[pkg]?.let(Fixtures::art) }
        m.nowPlaying.value = Fixtures.playing.copy(artwork = Fixtures.art(Fixtures.ALBUM_VIOLET))
    }
    private fun colourApps(m: LauncherModel) { colour(m); m.dispatch(Dpad.Down); m.dispatch(Dpad.Down); m.appsScreen.index = 13 } // Plex
    private fun colourAppearance(m: LauncherModel) {
        colour(m); m.dispatch(Dpad.Up)
        m.controls.catIndex = m.controls.categories().indexOfFirst { c -> c.id == "appearance" }
    }
    @Test fun darkColourHome() = shoot("dark-colour-home", ThemeMode.Dark, ::colour)
    @Test fun lightColourHome() = shoot("light-colour-home", ThemeMode.Light, ::colour)
    @Test fun darkColourApps() = shoot("dark-colour-apps", ThemeMode.Dark, ::colourApps)
    @Test fun lightColourApps() = shoot("light-colour-apps", ThemeMode.Light, ::colourApps)
    @Test fun darkColourControlsAppearance() = shoot("dark-colour-controls-appearance", ThemeMode.Dark, ::colourAppearance)
    @Test fun lightColourControlsAppearance() = shoot("light-colour-controls-appearance", ThemeMode.Light, ::colourAppearance)
}
