package app.quiet.launcher.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.database.Cursor
import android.media.tv.TvContract.WatchNextPrograms
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/*
 * Continue watching (DESIGN §6.1) from Android TV's Watch Next table: the rows apps write for the stock launcher's
 * "Play Next" row. READ_TV_LISTINGS is a runtime permission, so `pm grant` can give it to a sideloaded
 * app; with it the TvProvider also returns other apps' rows, unless an app marked its own `searchable = 0`.
 * A server-backed source later (Plex, Jellyfin) is another Flow<List<ContinueItem>> merged in LauncherModel.start().
 */

/** Lets the TvProvider show us other apps' Watch Next rows (a runtime permission; install.sh grants it). */
const val READ_TV_LISTINGS = "android.permission.READ_TV_LISTINGS"

/** Most items on Home. */
const val CONTINUE_MAX = 6

/** One Watch Next row: the columns Continue watching uses. */
data class WatchNextRow(
    val packageName: String,
    /** [WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE] etc.; -1 when the app left it empty. */
    val watchNextType: Int,
    /** [WatchNextPrograms.TYPE_MOVIE], [WatchNextPrograms.TYPE_TV_EPISODE], ... */
    val type: Int,
    val title: String?,
    val episodeTitle: String?,
    val season: String?,
    val episode: String?,
    val positionMs: Long,
    val durationMs: Long,
    val lastEngagementMs: Long,
    val intentUri: String?,
    val artUri: String?,
    /** False once the user removed it from the stock launcher's row. */
    val browsable: Boolean = true,
)

/**
 * Home's items from Watch Next [rows]: started or next-up only, of apps Quiet can open ([labels]: launchable package
 * -> name, as on the Apps screen), newest first, one per show, at most [CONTINUE_MAX].
 */
fun continueItems(rows: List<WatchNextRow>, labels: Map<String, String>): List<ContinueItem> = rows
    .filter { it.browsable && it.packageName in labels }
    .filter { it.watchNextType == WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE || it.watchNextType == WatchNextPrograms.WATCH_NEXT_TYPE_NEXT }
    .sortedByDescending { it.lastEngagementMs }
    .mapNotNull { continueItem(it, labels.getValue(it.packageName)) }
    .distinctBy { it.packageName to it.title }
    .take(CONTINUE_MAX)

private fun continueItem(r: WatchNextRow, app: String): ContinueItem? {
    val title = listOf(r.title, r.episodeTitle).firstOrNull { !it.isNullOrBlank() }?.trim() ?: return null
    val next = r.watchNextType == WatchNextPrograms.WATCH_NEXT_TYPE_NEXT
    val started = !next && r.durationMs > 0
    val left = if (next) "Up next" else if (started) timeLeft(r.durationMs - r.positionMs) else null
    return ContinueItem(
        title = title,
        meta = listOfNotNull(left, app, episodeLabel(r)).joinToString(" · "),
        progress = if (started) (r.positionMs.toFloat() / r.durationMs).coerceIn(0f, 1f) else 0f,
        packageName = r.packageName,
        intent = resumeIntent(r.intentUri, r.packageName),
        artworkUri = r.artUri,
    )
}

/** "23 min left", "1 h 35 min left"; null when nothing is left. Whole minutes, rounded up. */
fun timeLeft(ms: Long): String? {
    if (ms <= 0) return null
    val min = (ms + 59_999) / 60_000
    return when {
        min < 60 -> "$min min left"
        min % 60 == 0L -> "${min / 60} h left"
        else -> "${min / 60} h ${min % 60} min left"
    }
}

/** "S2 E4", "E12", "Film" (as in the design), or null. Display numbers that aren't numbers are left out. */
private fun episodeLabel(r: WatchNextRow): String? {
    fun num(s: String?) = s?.trim()?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
    val season = num(r.season)
    val episode = num(r.episode)
    return when {
        episode != null -> listOfNotNull(season?.let { "S$it" }, "E$episode").joinToString(" ")
        r.type == WatchNextPrograms.TYPE_MOVIE -> "Film"
        else -> null
    }
}

/**
 * The row's own intent (an `intent:` URI, or a plain one such as a https deep link), only ever into the app that
 * wrote the row [pkg]: an item shown as "Netflix" opens Netflix and nothing else. Null if it doesn't parse or names
 * another app (OK then just opens [pkg]). `parseUri` without `URI_ALLOW_UNSAFE` already drops URI-grant flags.
 */
fun resumeIntent(uri: String?, pkg: String): Intent? {
    if (uri.isNullOrBlank()) return null
    val i = runCatching { Intent.parseUri(uri, Intent.URI_INTENT_SCHEME) }.getOrNull() ?: return null
    if ((i.component?.packageName ?: i.`package` ?: pkg) != pkg) return null
    i.selector = null
    i.`package` = pkg
    return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

/** Reads the TvProvider's Watch Next table. */
class WatchNext(private val context: Context) {
    /**
     * The rows now, then again after every change, until the collector stops. Empty when Quiet may not read them or
     * the TV has no TvProvider: the section then stays hidden (DESIGN §10).
     */
    fun rows(): Flow<List<WatchNextRow>> = callbackFlow {
        val resolver = context.contentResolver
        val observer = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) { trySend(Unit) }
        }
        val observing = runCatching { resolver.registerContentObserver(WatchNextPrograms.CONTENT_URI, true, observer) }.isSuccess
        trySend(Unit)
        awaitClose { if (observing) resolver.unregisterContentObserver(observer) }
    }.conflate().map { read() }.flowOn(Dispatchers.IO)

    private fun read(): List<WatchNextRow> = try {
        // No selection: the TvProvider refuses one from an app without system access. Sorted in code.
        context.contentResolver.query(WatchNextPrograms.CONTENT_URI, COLUMNS, null, null, null)
            ?.use { c -> buildList { while (c.moveToNext()) add(c.row()) } }
            .orEmpty()
            .also {
                val allowed = context.checkSelfPermission(READ_TV_LISTINGS) == PackageManager.PERMISSION_GRANTED
                Log.i(TAG, "${it.size} Watch Next rows (READ_TV_LISTINGS ${if (allowed) "granted" else "not granted"})")
            }
    } catch (e: Exception) { // SecurityException, a firmware's own provider: hidden, not broken
        Log.w(TAG, "can't read Watch Next", e)
        emptyList()
    }

    private fun Cursor.row(): WatchNextRow {
        fun i(col: String) = getColumnIndexOrThrow(col)
        fun str(col: String) = getString(i(col))
        fun long(col: String) = getLong(i(col))
        return WatchNextRow(
            packageName = str(WatchNextPrograms.COLUMN_PACKAGE_NAME).orEmpty(),
            watchNextType = if (isNull(i(WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE))) -1 else getInt(i(WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE)),
            type = getInt(i(WatchNextPrograms.COLUMN_TYPE)),
            title = str(WatchNextPrograms.COLUMN_TITLE),
            episodeTitle = str(WatchNextPrograms.COLUMN_EPISODE_TITLE),
            season = str(WatchNextPrograms.COLUMN_SEASON_DISPLAY_NUMBER),
            episode = str(WatchNextPrograms.COLUMN_EPISODE_DISPLAY_NUMBER),
            positionMs = long(WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS),
            durationMs = long(WatchNextPrograms.COLUMN_DURATION_MILLIS),
            lastEngagementMs = long(WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS),
            intentUri = str(WatchNextPrograms.COLUMN_INTENT_URI),
            artUri = listOf(WatchNextPrograms.COLUMN_POSTER_ART_URI, WatchNextPrograms.COLUMN_THUMBNAIL_URI).map(::str).firstOrNull { !it.isNullOrBlank() },
            browsable = getInt(i(WatchNextPrograms.COLUMN_BROWSABLE)) != 0,
        )
    }

    companion object {
        private const val TAG = "QuietContinue"
        val COLUMNS = arrayOf(
            WatchNextPrograms.COLUMN_PACKAGE_NAME,
            WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE,
            WatchNextPrograms.COLUMN_TYPE,
            WatchNextPrograms.COLUMN_TITLE,
            WatchNextPrograms.COLUMN_EPISODE_TITLE,
            WatchNextPrograms.COLUMN_SEASON_DISPLAY_NUMBER,
            WatchNextPrograms.COLUMN_EPISODE_DISPLAY_NUMBER,
            WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS,
            WatchNextPrograms.COLUMN_DURATION_MILLIS,
            WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS,
            WatchNextPrograms.COLUMN_INTENT_URI,
            WatchNextPrograms.COLUMN_POSTER_ART_URI,
            WatchNextPrograms.COLUMN_THUMBNAIL_URI,
            WatchNextPrograms.COLUMN_BROWSABLE,
        )
    }
}
