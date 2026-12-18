package app.quiet.launcher

import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import app.quiet.launcher.data.ThemeMode
import app.quiet.launcher.ui.Dpad
import app.quiet.launcher.ui.QuietRoot
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.MainScope
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders every screen at 1920x1080 into app/build/outputs/roborazzi/ so it can be compared side by side with
 * docs/design/screens/. Run: ./gradlew testDebugUnitTest --tests '*ScreenshotTest*'
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-xhdpi", sdk = [35])
class ScreenshotTest {
    @get:Rule val rule = createComposeRule()

    private fun shoot(name: String, theme: ThemeMode, setup: (LauncherModel) -> Unit = {}) {
        val m = LauncherModel(ApplicationProvider.getApplicationContext(), MainScope())
        Fixtures.fill(m)
        m.prefs.update { it.copy(theme = theme) }
        setup(m)
        rule.setContent { QuietRoot(m) }
        rule.mainClock.advanceTimeBy(2000)
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test fun darkHome() = shoot("dark-home", ThemeMode.Dark)
    @Test fun lightHome() = shoot("light-home", ThemeMode.Light)
    @Test fun darkApps() = shoot("dark-apps", ThemeMode.Dark) { it.dispatch(Dpad.Down); it.dispatch(Dpad.Down); it.appsScreen.index = 12 }
    @Test fun lightApps() = shoot("light-apps", ThemeMode.Light) { it.dispatch(Dpad.Down); it.dispatch(Dpad.Down); it.appsScreen.index = 12 }
    @Test fun darkControlsAppearance() = shoot("dark-controls-appearance", ThemeMode.Dark) {
        it.dispatch(Dpad.Up)
        it.controls.catIndex = it.controls.categories().indexOfFirst { c -> c.id == "appearance" }
    }
    @Test fun darkControlsSound() = shoot("dark-controls-sound-picture", ThemeMode.Dark) {
        it.dispatch(Dpad.Up); it.controls.catIndex = 0; it.dispatch(Dpad.Right)
    }

    @Suppress("unused") private val keep = KeyEvent.KEYCODE_DPAD_UP
}
