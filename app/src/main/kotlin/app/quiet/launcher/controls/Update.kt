package app.quiet.launcher.controls

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdateAlt
import app.quiet.launcher.BuildConfig
import app.quiet.launcher.LauncherModel
import app.quiet.launcher.ui.Category
import app.quiet.launcher.ui.ValueRow

/** Only while there's a newer Quiet (DESIGN §6.4): where "Later" leaves it. */
fun update(m: LauncherModel): Category? {
    val r = m.updates.release.value ?: return null
    return Category(
        id = "update",
        title = "Update",
        icon = Icons.Outlined.SystemUpdateAlt,
        description = "A newer Quiet is out",
        rows = listOf(ValueRow("Quiet ${r.version}", "Install", sub = "You have ${BuildConfig.VERSION_NAME}", onOk = { m.update.open() })),
    )
}
