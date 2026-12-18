package app.quiet.launcher.controls

import android.content.Intent
import android.provider.Settings
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeDown
import app.quiet.launcher.LauncherModel
import app.quiet.launcher.data.TvSetting
import app.quiet.launcher.ui.Category
import app.quiet.launcher.ui.ValueRow

/**
 * Sound & picture (DESIGN §6.2 item 1). Values and pickers come from the TV's own API (data/TvSettings.kt) where it
 * works; otherwise Sound output and Picture mode open the TV's own settings page, and Ambilight and Sleep timer hide.
 */
fun soundAndPicture(m: LauncherModel): Category {
    val tv = m.tv.value
    fun row(label: String, setting: TvSetting, settingsPage: String? = null): ValueRow? {
        val c = tv[setting]
        return when {
            c != null && c.options.isNotEmpty() ->
                ValueRow(label, c.value, options = c.options.map { it.label }, selected = c.selected, onPick = { m.pickTv(setting, c.options[it]) })
            settingsPage != null -> ValueRow(label, c?.value.orEmpty(), onOk = { m.openSettings(settingsPage) })
            c != null -> ValueRow(label, c.value, chevron = false) // the TV shows it but won't let us change it
            else -> null
        }
    }
    return Category(
        id = "sound",
        title = "Sound & picture",
        icon = Icons.AutoMirrored.Outlined.VolumeDown, // a speaker with one wave, as drawn
        description = "How this TV looks and sounds",
        rows = listOfNotNull(
            row("Sound output", TvSetting.SoundOutput, Settings.ACTION_SOUND_SETTINGS),
            row("Picture mode", TvSetting.PictureMode, Settings.ACTION_DISPLAY_SETTINGS),
            row("Ambilight", TvSetting.Ambilight),
            row("Sleep timer", TvSetting.SleepTimer),
            ValueRow("Wi-Fi", m.wifi.value, onOk = { m.openSettings(Settings.ACTION_WIFI_SETTINGS) }),
            // The overlay of DESIGN §9.3. Ambilight follows the black screen by itself.
            ValueRow("Turn screen off", "Music keeps playing", chevron = false, onOk = { m.screenOff.value = true }),
        ),
    )
}

fun LauncherModel.openSettings(action: String) {
    runCatching { context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
}
