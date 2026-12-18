package app.quiet.launcher.controls

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Palette
import app.quiet.launcher.LauncherModel
import app.quiet.launcher.data.ThemeMode
import app.quiet.launcher.ui.Category
import app.quiet.launcher.ui.ToggleRow
import app.quiet.launcher.ui.ValueRow

private val DIM_OPTIONS = listOf(0, 1, 2, 5, 10)

fun appearance(m: LauncherModel): Category {
    val s = m.prefs.settings.value
    val themes = listOf(ThemeMode.Light, ThemeMode.Dark, ThemeMode.Automatic)
    return Category(
        id = "appearance",
        title = "Appearance",
        icon = Icons.Outlined.Palette,
        description = "How the launcher looks",
        rows = listOf(
            ValueRow(
                "Theme", s.theme.name,
                options = themes.map { it.name }, selected = themes.indexOf(s.theme),
                onPick = { i -> m.prefs.update { it.copy(theme = themes[i]) } },
            ),
            ToggleRow("Colour from what's on", s.colourFromWhatsOn, "A soft glow from the app, show or song you're on") {
                m.prefs.update { it.copy(colourFromWhatsOn = !it.colourFromWhatsOn) }
            },
            ValueRow(
                "Dim when idle", dimLabel(s.dimAfterMinutes),
                options = DIM_OPTIONS.map(::dimLabel), selected = DIM_OPTIONS.indexOf(s.dimAfterMinutes),
                onPick = { i -> m.prefs.update { it.copy(dimAfterMinutes = DIM_OPTIONS[i]) } },
            ),
        ),
    )
}

private fun dimLabel(min: Int) = if (min == 0) "Off" else "$min min"
