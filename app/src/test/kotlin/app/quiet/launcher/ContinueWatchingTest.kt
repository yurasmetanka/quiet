package app.quiet.launcher

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.media.tv.TvContract
import android.media.tv.TvContract.WatchNextPrograms
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.quiet.launcher.data.WatchNext
import app.quiet.launcher.data.WatchNextRow
import app.quiet.launcher.data.continueItems
import app.quiet.launcher.data.resumeIntent
import app.quiet.launcher.data.timeLeft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

private const val MIN = 60_000L

/** Continue watching from Watch Next (DESIGN §6.1, §10; docs/continue-watching.md). */
@RunWith(RobolectricTestRunner::class)
class ContinueWatchingTest {
    private val labels = mapOf("com.netflix.ninja" to "Netflix", "com.amazon.amazonvideo.livingroom" to "Prime Video")

    private fun row(
        title: String? = "The Long Winter",
        pkg: String = "com.netflix.ninja",
        next: Int = WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE,
        type: Int = WatchNextPrograms.TYPE_TV_EPISODE,
        season: String? = "2",
        episode: String? = "4",
        position: Long = 33 * MIN,
        duration: Long = 56 * MIN,
        engaged: Long = 0,
        episodeTitle: String? = null,
        browsable: Boolean = true,
    ) = WatchNextRow(pkg, next, type, title, episodeTitle, season, episode, position, duration, engaged, null, null, browsable)

    private fun one(r: WatchNextRow) = continueItems(listOf(r), labels).single()

    @Test fun itemAsInTheDesign() {
        val item = one(row())
        assertEquals("The Long Winter", item.title)
        assertEquals("23 min left · Netflix · S2 E4", item.meta)
        assertEquals(33f / 56f, item.progress, 0.001f)
        assertEquals("com.netflix.ninja", item.packageName)
    }

    @Test fun filmsAndNextUp() {
        val film = one(row(pkg = "com.amazon.amazonvideo.livingroom", type = WatchNextPrograms.TYPE_MOVIE, season = null, episode = null, position = 79 * MIN, duration = 100 * MIN))
        assertEquals("21 min left · Prime Video · Film", film.meta)
        val next = one(row(next = WatchNextPrograms.WATCH_NEXT_TYPE_NEXT, episode = "5", position = 0))
        assertEquals("Up next · Netflix · S2 E5", next.meta)
        assertEquals(0f, next.progress)
    }

    @Test fun timeLeftInWholeMinutesRoundedUp() {
        assertEquals("1 min left", timeLeft(10_000))
        assertEquals("23 min left", timeLeft(23 * MIN))
        assertEquals("24 min left", timeLeft(23 * MIN + 1))
        assertEquals("1 h left", timeLeft(60 * MIN))
        assertEquals("1 h 35 min left", timeLeft(95 * MIN))
        assertNull(timeLeft(0))
        assertNull(timeLeft(-5))
    }

    @Test fun unknownDurationShowsNoTimeAndAnEmptyRing() {
        val item = one(row(duration = 0))
        assertEquals("Netflix · S2 E4", item.meta)
        assertEquals(0f, item.progress)
        assertEquals(1f, one(row(position = 70 * MIN, duration = 56 * MIN)).progress)
    }

    @Test fun episodeNumbersThatArentNumbersAreLeftOut() {
        assertEquals("Netflix · E12", one(row(season = null, episode = "12", duration = 0)).meta)
        assertEquals("Netflix", one(row(season = "Season 2", episode = "four", duration = 0)).meta)
    }

    @Test fun onlyStartedAndNextUpItemsOfAppsOnTheTv() {
        val rows = listOf(
            row(title = "A"),
            row(title = "B", next = WatchNextPrograms.WATCH_NEXT_TYPE_NEW),
            row(title = "C", next = WatchNextPrograms.WATCH_NEXT_TYPE_WATCHLIST),
            row(title = "D", next = -1),
            row(title = "E", browsable = false),                   // removed by the user
            row(title = "F", pkg = "com.google.android.videos"),   // not launchable (turned off by install.sh)
            row(title = " "),                                      // nothing to show
            row(title = null, episodeTitle = "Pilot"),
        )
        assertEquals(listOf("A", "Pilot"), continueItems(rows, labels).map { it.title })
    }

    @Test fun newestFirstOnePerShowAtMostSix() {
        val rows = (1..9).map { row(title = "Show $it", engaged = it.toLong()) } + row(title = "Show 9", episode = "1", engaged = 0)
        val items = continueItems(rows, labels)
        assertEquals((9 downTo 4).map { "Show $it" }, items.map { it.title })
        assertTrue(items[0].meta.endsWith("S2 E4")) // the newer row of the show wins
    }

    @Test fun resumesWithTheRowsOwnIntent() {
        val i = resumeIntent("intent://watch/80123#Intent;scheme=nflx;package=com.netflix.ninja;launchFlags=0x43;end", "com.netflix.ninja")!!
        assertEquals("nflx://watch/80123", i.dataString)
        assertEquals("com.netflix.ninja", i.`package`)
        val grants = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        assertEquals(0, i.flags and grants) // parseUri drops them: never parse with URI_ALLOW_UNSAFE
        assertTrue(i.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test fun neverIntoAnotherApp() {
        val uninstall = "intent:#Intent;action=android.intent.action.DELETE;data=package:com.netflix.ninja;package=com.google.android.packageinstaller;end"
        assertNull(resumeIntent(uninstall, "com.evil.app"))
        assertNull(resumeIntent("intent:#Intent;component=com.other/.Player;end", "com.evil.app"))
        val own = resumeIntent("intent:#Intent;component=com.netflix.ninja/.Player;end", "com.netflix.ninja")!!
        assertEquals("com.netflix.ninja", own.`package`)
    }

    @Test fun aPlainLinkOpensInTheAppThatWroteIt() {
        val i = resumeIntent("https://www.netflix.com/watch/80123", "com.netflix.ninja")!!
        assertEquals(Intent.ACTION_VIEW, i.action)
        assertEquals("com.netflix.ninja", i.`package`)
    }

    @Test fun noSelectorNoGarbage() {
        val i = resumeIntent("intent:#Intent;action=android.intent.action.VIEW;SEL;component=other/.Grab;end", "com.netflix.ninja")!!
        assertNull(i.selector)
        assertEquals("com.netflix.ninja", i.`package`)
        assertNull(resumeIntent("intent:#Intent;action=x", "com.netflix.ninja")) // no end: doesn't parse
        assertNull(resumeIntent(null, "com.netflix.ninja"))
        assertNull(resumeIntent(" ", "com.netflix.ninja"))
    }

    // The TvProvider, as far as a third-party app sees it.

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before fun provider() {
        FakeTvProvider.rows = emptyList()
        FakeTvProvider.fail = false
        Robolectric.setupContentProvider(FakeTvProvider::class.java, TvContract.AUTHORITY)
    }

    @Test fun readsEveryColumnItUses() = runBlocking {
        FakeTvProvider.rows = listOf(
            mapOf(
                WatchNextPrograms.COLUMN_PACKAGE_NAME to "com.netflix.ninja",
                WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE to WatchNextPrograms.WATCH_NEXT_TYPE_NEXT,
                WatchNextPrograms.COLUMN_TYPE to WatchNextPrograms.TYPE_TV_EPISODE,
                WatchNextPrograms.COLUMN_TITLE to "The Long Winter",
                WatchNextPrograms.COLUMN_EPISODE_TITLE to "Thaw",
                WatchNextPrograms.COLUMN_SEASON_DISPLAY_NUMBER to "2",
                WatchNextPrograms.COLUMN_EPISODE_DISPLAY_NUMBER to "5",
                WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS to 1000L,
                WatchNextPrograms.COLUMN_DURATION_MILLIS to 2000L,
                WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS to 3000L,
                WatchNextPrograms.COLUMN_INTENT_URI to "nflx://watch/1",
                WatchNextPrograms.COLUMN_THUMBNAIL_URI to "https://art/1.jpg",
                WatchNextPrograms.COLUMN_BROWSABLE to 0,
            ),
            mapOf(WatchNextPrograms.COLUMN_PACKAGE_NAME to "x", WatchNextPrograms.COLUMN_TYPE to 0, WatchNextPrograms.COLUMN_BROWSABLE to 1),
        )
        val rows = WatchNext(context).rows().first()
        assertEquals(
            WatchNextRow(
                "com.netflix.ninja", WatchNextPrograms.WATCH_NEXT_TYPE_NEXT, WatchNextPrograms.TYPE_TV_EPISODE,
                "The Long Winter", "Thaw", "2", "5", 1000, 2000, 3000, "nflx://watch/1", "https://art/1.jpg", browsable = false,
            ),
            rows[0],
        )
        assertEquals(-1, rows[1].watchNextType) // empty is not "continue" (0)
        assertNull(FakeTvProvider.selection)    // the TvProvider refuses a selection from us
        assertNull(FakeTvProvider.sortOrder)
    }

    @Test fun refusedMeansHidden() = runBlocking {
        FakeTvProvider.fail = true
        assertEquals(emptyList<WatchNextRow>(), WatchNext(context).rows().first())
    }

    @Test fun readsAgainWhenAnAppChangesItsRows() = runBlocking {
        fun titled(t: String) = mapOf(WatchNextPrograms.COLUMN_PACKAGE_NAME to "p", WatchNextPrograms.COLUMN_TYPE to 0, WatchNextPrograms.COLUMN_TITLE to t, WatchNextPrograms.COLUMN_BROWSABLE to 1)
        FakeTvProvider.rows = listOf(titled("A"))
        val seen = Channel<List<WatchNextRow>>(Channel.UNLIMITED)
        val job = launch(Dispatchers.IO) { WatchNext(context).rows().collect { seen.send(it) } }
        assertEquals(listOf("A"), withTimeout(5000) { seen.receive() }.map { it.title })
        FakeTvProvider.rows = listOf(titled("A"), titled("B"))
        context.contentResolver.notifyChange(TvContract.buildWatchNextProgramUri(2), null)
        assertEquals(listOf("A", "B"), withTimeout(5000) { seen.receive() }.map { it.title })
        job.cancel()
    }
}

/** Answers like the TvProvider answers a third-party app: no selection allowed, only the rows it may see. */
class FakeTvProvider : ContentProvider() {
    companion object {
        @Volatile var rows: List<Map<String, Any?>> = emptyList()
        @Volatile var fail = false
        @Volatile var selection: String? = null
        @Volatile var sortOrder: String? = null
    }

    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sortOrder: String?): Cursor {
        FakeTvProvider.selection = selection
        FakeTvProvider.sortOrder = sortOrder
        if (fail) throw SecurityException("refused")
        if (!selection.isNullOrEmpty()) throw SecurityException("Selection not allowed for $uri")
        return MatrixCursor(projection!!).apply { rows.forEach { r -> addRow(projection.map { r[it] }) } }
    }
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}
