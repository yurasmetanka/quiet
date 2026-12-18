package app.quiet.launcher.controls

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Login
import app.quiet.launcher.LauncherModel
import app.quiet.launcher.data.InputStatus
import app.quiet.launcher.ui.Category
import app.quiet.launcher.ui.StatusRow

/**
 * Watch from: the TV's inputs (DESIGN §6.2 item 2, data/Inputs.kt). Hidden when the TV lists none. An empty port
 * has no "Name it": an app can't rename the TV's inputs; the TV's own Sources menu can.
 */
fun watchFrom(m: LauncherModel): Category? {
    val inputs = m.inputs.value
    if (inputs.isEmpty()) return null
    return Category(
        id = "inputs",
        title = "Watch from",
        icon = Icons.AutoMirrored.Outlined.Login,
        description = "Switch to something plugged into the TV",
        rows = inputs.map { i ->
            val empty = i.status == InputStatus.Empty
            StatusRow(
                label = i.name,
                sub = if (empty) "Nothing plugged in" else i.port.takeIf { it != i.name },
                status = when (i.status) {
                    InputStatus.Ready -> "Ready"
                    InputStatus.NoSignal -> "No signal"
                    InputStatus.Empty, null -> ""
                },
                ready = i.status == InputStatus.Ready,
                dim = empty,
                onOk = { m.switchInput(i) },
            )
        },
    )
}
