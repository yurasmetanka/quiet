package app.quiet.launcher.data

import android.content.Intent
import android.graphics.Bitmap

/*
 * Plain data shown by the screens. Each feature fills one StateFlow on LauncherModel; a null or empty value hides
 * that part of the UI (DESIGN §10: hide a section rather than show a placeholder).
 */

/** Home's weather line (DESIGN §6.1), in the TV's temperature unit. Hidden when null or older than 3 h. */
data class Weather(
    val temperature: Int,
    val condition: String,
    val city: String,
    val tonightLow: Int,
    val fetchedAtMillis: Long,
)

/** One Continue watching item (DESIGN §6.1). Filled by data/ContinueWatching.kt. */
data class ContinueItem(
    val title: String,
    /** e.g. "23 min left · Netflix · S2 E4" */
    val meta: String,
    /** 0..1 watched */
    val progress: Float,
    val packageName: String,
    /** Resumes the item in its app; null opens the app. */
    val intent: Intent?,
    /** Poster or thumbnail as the app gave it (content:// or https://), for the glow (DESIGN §8); not loaded here. */
    val artworkUri: String? = null,
)

/** The active media session (mini player, Now playing). Filled by media/Media.kt. */
data class NowPlaying(
    val sourceApp: String,
    val title: String,
    /** May be empty. */
    val artist: String,
    val isPlaying: Boolean,
    /** Position at [readAt]. */
    val positionMs: Long,
    /** 0 when unknown (live streams): no progress bar then. */
    val durationMs: Long,
    val artwork: Bitmap? = null,
    /** `SystemClock.elapsedRealtime()` when [positionMs] was read; 0 = a fixed position that doesn't advance. */
    val readAt: Long = 0,
    val speed: Float = 1f,
) {
    /** The position at [now] (elapsed realtime): advances from [positionMs] while playing, within 0..duration. */
    fun positionAt(now: Long): Long {
        val p = if (isPlaying && readAt > 0) positionMs + ((now - readAt).coerceAtLeast(0) * speed).toLong() else positionMs
        return if (durationMs > 0) p.coerceIn(0, durationMs) else p.coerceAtLeast(0)
    }
}
