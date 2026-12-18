package app.quiet.launcher

import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.font.FontWeight
import app.quiet.launcher.ui.FocusText
import app.quiet.launcher.ui.Type
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Focus turns a name heavier, but never moves what's next to it (Apps columns, Continue watching). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-xhdpi", sdk = [35])
class FocusTextTest {
    @get:Rule val rule = createComposeRule()

    @Test fun movingFocusDoesNotShiftTheNextItem() {
        var focus by mutableIntStateOf(-1)
        rule.setContent {
            Row {
                listOf("Netflix", "YouTube", "Spotify").forEachIndexed { i, name ->
                    FocusText(
                        name,
                        Type.appName.copy(fontWeight = FontWeight(300)),
                        Type.appName.copy(fontWeight = FontWeight(500)),
                        focus == i,
                        Color.White,
                        Modifier.testTag("item$i"),
                    )
                }
            }
        }
        val lefts = { (0..2).map { rule.onNodeWithTag("item$it").getBoundsInRoot().left } }
        val unfocused = lefts()
        for (f in 0..2) {
            focus = f
            rule.waitForIdle()
            assertEquals("focus on $f", unfocused, lefts())
        }
    }
}
