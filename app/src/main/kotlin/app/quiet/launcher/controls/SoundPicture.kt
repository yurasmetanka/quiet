package app.quiet.launcher.controls

import android.content.Intent
import android.provider.Settings
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Tune
import app.quiet.launcher.LauncherModel
import app.quiet.launcher.ui.Category
import app.quiet.launcher.ui.ValueRow

/** Sound & picture (DESIGN §6.2 item 1). Rows without a public API open the TV's own settings page. */
fun soundAndPicture(m: LauncherModel): Category = Category(
    id = "sound",
    title = "Sound & picture",
    icon = Icons.Outlined.Tune,
    description = "This TV",
    rows = listOf(
        ValueRow("Sound output", "", onOk = { m.openSettings(Settings.ACTION_SOUND_SETTINGS) }),
        ValueRow("Picture mode", "", onOk = { m.openSettings(Settings.ACTION_DISPLAY_SETTINGS) }),
        ValueRow("Wi-Fi", "", onOk = { m.openSettings(Settings.ACTION_WIFI_SETTINGS) }),
        ValueRow("Turn screen off", "Music keeps playing", chevron = false, onOk = { m.screenOff.value = true }),
    ),
)

fun LauncherModel.openSettings(action: String) {
    runCatching { context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
}
