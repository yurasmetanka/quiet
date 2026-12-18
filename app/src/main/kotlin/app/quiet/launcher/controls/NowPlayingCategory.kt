package app.quiet.launcher.controls

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.quiet.launcher.LauncherModel
import app.quiet.launcher.data.NowPlaying
import app.quiet.launcher.ui.Category
import app.quiet.launcher.ui.LocalColors
import app.quiet.launcher.ui.MediaButtonsRow
import app.quiet.launcher.ui.QText
import app.quiet.launcher.ui.Type
import app.quiet.launcher.ui.cssLineHeight
import kotlinx.coroutines.delay
import java.util.Locale

/** Now playing (DESIGN §6.2 item 4). With no session: "Nothing playing" and nothing else (§10). */
fun nowPlaying(m: LauncherModel): Category {
    val p = m.nowPlaying.value
    val category = Category(id = "playing", title = "Now playing", icon = Icons.Outlined.MusicNote, description = null, rows = emptyList())
    if (p == null) return category.copy(
        heading = "Nothing playing",
        // Without access no session can ever show; say how to fix it.
        description = if (m.mediaAccess.value) null else "To show what's playing here, run ./install.sh again",
    )
    return category.copy(
        description = p.sourceApp,
        header = { NowPlayingHeader(p) },
        rows = listOf(MediaButtonsRow(p.isPlaying, m.skipPrevious, m.playPause, m.skipNext)),
    )
}

/** Title, artist and progress; the panel adds the media buttons under it (reference/dark-controls-now-playing.html). */
@Composable
private fun NowPlayingHeader(p: NowPlaying) {
    val c = LocalColors.current
    Spacer(Modifier.height(20.dp)) // 48 px under the source app here, not the panel's usual 28
    QText(p.title, Type.nowPlayingTitle, c.textStrong, Modifier.cssLineHeight(64, 1.1f))
    if (p.artist.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        QText(p.artist, Type.artist, c.textSecondary)
    }
    // No duration (live streams): no progress bar.
    if (p.durationMs > 0) {
        val position = p.positionAt(rememberElapsedRealtime(ticking = p.isPlaying && p.speed != 0f))
        Spacer(Modifier.height(40.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            QText(formatMediaTime(position), Type.mediaTime, c.textSecondary)
            Spacer(Modifier.width(18.dp))
            // A media scrubber, not a line under text: it doesn't clash with the focus underline (DESIGN §6.2).
            Box(Modifier.weight(1f).height(4.dp).background(c.border, RoundedCornerShape(2.dp))) {
                val f = (position.toFloat() / p.durationMs).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth(f).fillMaxHeight().background(c.textPrimary, RoundedCornerShape(2.dp)))
            }
            Spacer(Modifier.width(18.dp))
            QText(formatMediaTime(p.durationMs), Type.mediaTime, c.textSecondary)
        }
    }
    Spacer(Modifier.height(36.dp))
}

/**
 * Elapsed realtime, re-read once a second while [ticking]. Only composed while Controls › Now playing is on screen,
 * so that is the only time the position moves; the session's own callbacks cover seeks and track changes.
 */
@Composable
private fun rememberElapsedRealtime(ticking: Boolean): Long {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(ticking) {
        now = SystemClock.elapsedRealtime()
        // Composition outlives onStop (another app in front): stop ticking there too.
        if (ticking) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = SystemClock.elapsedRealtime()
                delay(1000)
            }
        }
    }
    return now
}

/** "1:48", "1:02:03". */
fun formatMediaTime(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    else String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
}
