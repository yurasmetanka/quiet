package app.quiet.launcher.data

import android.content.Intent
import android.graphics.Bitmap

/*
 * Plain data shown by the screens. Each feature fills one StateFlow on LauncherModel; a null or empty value hides
 * that part of the UI (DESIGN §10: hide a section rather than show a placeholder).
 */

/** Home's weather line (DESIGN §6.1). Hidden when null or older than 3 h. */
data class Weather(
    val temperatureC: Int,
    val condition: String,
    val city: String,
    val tonightLowC: Int,
    val fetchedAtMillis: Long,
)

/** One Continue watching item (DESIGN §6.1). */
data class ContinueItem(
    val title: String,
    /** e.g. "23 min left · Netflix · S2 E4" */
    val meta: String,
    /** 0..1 watched */
    val progress: Float,
    val packageName: String,
    val intent: Intent?,
    val artwork: Bitmap? = null,
)

/** The active media session (mini player, Now playing). */
data class NowPlaying(
    val sourceApp: String,
    val title: String,
    val artist: String,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val artwork: Bitmap? = null,
)
