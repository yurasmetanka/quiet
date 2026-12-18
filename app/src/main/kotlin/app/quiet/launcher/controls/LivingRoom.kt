package app.quiet.launcher.controls

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import app.quiet.launcher.LauncherModel
import app.quiet.launcher.ui.Category

/** Living room (smart home, DESIGN §6.2 item 3). Backend: Home Assistant (see its ticket). */
fun livingRoom(m: LauncherModel): Category = Category(
    id = "living",
    title = "Living room",
    icon = Icons.Outlined.Home,
    description = "Can't reach the living room right now",
    rows = emptyList(),
)
