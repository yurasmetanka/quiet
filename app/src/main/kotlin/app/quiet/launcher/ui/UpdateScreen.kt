package app.quiet.launcher.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.quiet.launcher.BuildConfig
import app.quiet.launcher.LauncherModel
import app.quiet.launcher.Screen
import app.quiet.launcher.data.UpdateStep

/** The question "Update Quiet?" (DESIGN §6.4): two answers, then the progress. */
class UpdateState(private val m: LauncherModel) {
    /** 0 = update, 1 = later. */
    var index by mutableIntStateOf(0)
    private var from = Screen.Home

    /** Asks about a new version by itself, until it gets an answer. Leaving with the Home button isn't one. */
    fun askIfNew() { if (m.updates.release.value != null && !m.updates.asked) open() }

    fun open() {
        if (m.screen.value == Screen.Update) return
        m.updates.cancel() // forget an old failure
        index = 0
        from = m.screen.value
        m.go(Screen.Update)
    }

    fun onKey(d: Dpad) {
        val step = m.updates.step.value
        when {
            d == Dpad.Back || m.updates.release.value == null -> close()
            step is UpdateStep.Downloading || step == UpdateStep.Installing -> Unit
            d == Dpad.Up -> index = 0
            d == Dpad.Down -> index = 1
            d == Dpad.Ok -> if (index == 0) { m.updates.asked = true; m.updates.install() } else close()
        }
    }

    private fun close() {
        m.updates.asked = true
        m.updates.cancel()
        m.go(from)
    }
}

@Composable
fun UpdateScreen(m: LauncherModel) {
    val c = LocalColors.current
    val release by m.updates.release.collectAsStateWithLifecycle()
    val step by m.updates.step.collectAsStateWithLifecycle()
    val version = release?.version
    val (title, text) = if (version == null) "Quiet is up to date" to "" else when (val s = step) {
        UpdateStep.Ask -> "Update Quiet to $version?" to "You have ${BuildConfig.VERSION_NAME}. Your favourites and settings stay."
        is UpdateStep.Downloading -> "Updating Quiet to $version" to "Downloading, ${s.percent}%"
        UpdateStep.Installing -> "Updating Quiet to $version" to "Installing. Quiet closes for a moment and comes back."
        is UpdateStep.Failed -> "Quiet wasn't updated" to s.why
    }
    val answers = when {
        version == null -> emptyList()
        step == UpdateStep.Ask -> listOf("Update now", "Later")
        step is UpdateStep.Failed -> listOf("Try again", "Later")
        else -> emptyList()
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.offset(x = Space.SAFE_X.dp, y = 330.dp).width(1040.dp)) {
            QText(title, Type.pageTitle, c.textStrong)
            Spacer(Modifier.height(8.dp))
            QText(text, Type.description, c.textSecondary)
            Spacer(Modifier.height(28.dp))
            answers.forEachIndexed { i, label ->
                val later = i == 1
                RowFrame(focused = i == m.update.index, last = later, height = if (later) 112 else 100) { fg, fg2 ->
                    Column {
                        QText(label, Type.rowLabel, fg)
                        if (later) QText("You'll find it in Controls", Type.rowSub, fg2)
                    }
                }
            }
        }
        Box(Modifier.align(Alignment.BottomStart).padding(start = Space.SAFE_X.dp, bottom = Space.FOOTER_BOTTOM.dp)) {
            if (answers.isNotEmpty()) KeyHints("OK" to "Choose", "Back" to "Later")
            else KeyHints("Back" to if (version == null) "Close" else "Cancel")
        }
    }
}
