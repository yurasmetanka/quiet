package app.quiet.launcher.controls

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MusicNote
import app.quiet.launcher.LauncherModel
import app.quiet.launcher.ui.Category
import app.quiet.launcher.ui.MediaButtonsRow

/** Now playing (DESIGN §6.2 item 4). */
fun nowPlaying(m: LauncherModel): Category {
    val p = m.nowPlaying.value
    return Category(
        id = "playing",
        title = "Now playing",
        icon = Icons.Outlined.MusicNote,
        description = p?.sourceApp,
        rows = if (p == null) emptyList() else listOf(
            MediaButtonsRow(p.isPlaying, m.skipPrevious, m.playPause, m.skipNext),
        ),
    )
}
