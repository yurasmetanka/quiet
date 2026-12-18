package app.quiet.launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.quiet.launcher.data.JointSpace
import app.quiet.launcher.data.TvChoice
import app.quiet.launcher.data.TvOption
import app.quiet.launcher.data.TvSetting
import app.quiet.launcher.data.TvSettings
import app.quiet.launcher.data.TvSettingsRepository
import app.quiet.launcher.data.TvWrite
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Sound & picture's repository against a fake TV: what it asks again, and what it doesn't show. */
@RunWith(RobolectricTestRunner::class)
class TvSettingsRepositoryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var server: HttpServer
    private val seen: MutableList<String> = Collections.synchronizedList(mutableListOf())
    /** The TV's answers by path; no answer = HTTP 404, "500" = HTTP 500. */
    private val answers = ConcurrentHashMap<String, String>()
    /** The TV holds its answers to [holdPath] until [release]; [arrived] when the first such request is in. */
    @Volatile private var holdPath: String? = null
    private val arrived = CountDownLatch(1)
    private val release = CountDownLatch(1)

    private val into = MutableStateFlow<TvSettings>(emptyMap())

    @Before fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/6/") { ex ->
            ex.requestBody.readBytes()
            val path = ex.requestURI.path.removePrefix("/6/")
            seen += path
            if (path == holdPath) {
                arrived.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
            if (path == "menuitems/settings/update") answers["menuitems/settings/current"] = current(picture = 4) // Standard
            val a = answers[path]
            val code = when (a) { null -> 404; "500" -> 500; else -> 200 }
            val bytes = (if (code == 200) a.orEmpty() else "").toByteArray()
            ex.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        context.getSharedPreferences("quiet_secrets", Context.MODE_PRIVATE).edit()
            .putString("JOINTSPACE_USER", "quiet").putString("JOINTSPACE_PASSWORD", "s3cret").commit()
    }

    @After fun tearDown() = server.stop(0)

    private val repo by lazy { TvSettingsRepository(JointSpace(context, "http://127.0.0.1:${server.address.port}/6/")) }

    /** A Philips 65OLED855's menu (test resources); Picture mode is Movie (5), Ambilight follows video. */
    private fun aWorkingTv() {
        answers["menuitems/settings/structure"] = javaClass.getResource("/jointspace/menu-structure-65oled855.json")!!.readText()
        answers["menuitems/settings/current"] = current(picture = 5)
        answers["strings"] = """{"translations":[{"string_id":"org.droidtv.ui.strings.R.string.MAIN_MOVIE","string_translation":"Film"}]}"""
        answers["ambilight/power"] = """{"power":"On"}"""
    }

    private fun current(picture: Int) =
        """{"values":[
            {"value":{"Nodeid":2131230858,"Controllable":true,"Available":true,"data":{"selected_item":$picture}}},
            {"value":{"Nodeid":2131230766,"Controllable":true,"Available":true,"data":{"activenode_id":2131230768}}}
        ]}"""

    private fun refresh() = runBlocking { repo.refresh(into) }
    private fun value(s: TvSetting) = into.value[s]?.value
    private fun asked(path: String) = seen.count { it == path }

    @Test fun readsTheTvsSettings() {
        aWorkingTv()
        refresh()
        assertEquals("Film", value(TvSetting.PictureMode))
        assertEquals("Follow video", value(TvSetting.Ambilight))
        assertEquals(listOf("menuitems/settings/structure", "menuitems/settings/current", "ambilight/power", "strings"), seen)
        refresh() // the menu and its names are kept
        assertEquals(1, asked("menuitems/settings/structure"))
        assertEquals(1, asked("strings"))
        assertEquals(2, asked("menuitems/settings/current"))
    }

    @Test fun anEmptyMenuIsAskedForAgain() {
        answers["menuitems/settings/structure"] = "" // the TV's server starting up
        refresh()
        assertTrue(into.value.isEmpty())
        aWorkingTv()
        refresh()
        assertEquals(2, asked("menuitems/settings/structure"))
        assertEquals("Film", value(TvSetting.PictureMode))
    }

    @Test fun namesTheTvCouldNotGiveAreAskedForAgain() {
        aWorkingTv()
        answers["strings"] = "500"
        refresh()
        assertEquals("Movie", value(TvSetting.PictureMode)) // a readable form of its id
        aWorkingTv()
        refresh()
        assertEquals("Film", value(TvSetting.PictureMode))
        assertEquals(2, asked("strings"))
    }

    @Test fun ambilightSwitchedOffThroughItsPower() {
        aWorkingTv()
        answers["ambilight/power"] = """{"power":"Off"}"""
        refresh()
        assertEquals("Off", value(TvSetting.Ambilight))
        answers.remove("ambilight/power") // a TV without the endpoint: the menu's style
        refresh()
        assertEquals("Follow video", value(TvSetting.Ambilight))
    }

    @Test fun aReadUnderWayWhenOnePicksShowsThePick() = runBlocking {
        aWorkingTv()
        holdPath = "menuitems/settings/current"
        val reading = launch { repo.refresh(into) }
        withContext(Dispatchers.IO) { arrived.await(10, TimeUnit.SECONDS) }
        // You picks Standard while the TV is still answering the read; LauncherModel.pickTv shows it at once.
        into.value = mapOf(TvSetting.PictureMode to TvChoice("Standard", emptyList(), -1))
        val picking = launch(start = CoroutineStart.UNDISPATCHED) { repo.apply(standard) }
        release.countDown()
        joinAll(reading, picking)
        // The read saw Movie, from before the pick: it isn't shown, and a second read sees the TV after the pick.
        assertEquals("Standard", value(TvSetting.PictureMode))
        assertEquals(2, asked("menuitems/settings/current"))
    }

    @Test fun aReadDuringATwoStepPickWaitsForItsEnd() = runBlocking {
        aWorkingTv()
        repo.refresh(into) // the menu is known
        holdPath = "ambilight/power"
        val twoSteps = TvOption("Follow video", listOf(TvWrite("ambilight/power", """{"power":"On"}"""), TvWrite("menuitems/settings/update", "{}")))
        val picking = launch { repo.apply(twoSteps) }
        withContext(Dispatchers.IO) { arrived.await(10, TimeUnit.SECONDS) }
        // A read starts between the pick's two requests (onStart while the TV takes the first): it waits its turn.
        val reading = launch(start = CoroutineStart.UNDISPATCHED) { repo.refresh(into) }
        release.countDown()
        joinAll(reading, picking)
        assertEquals("Standard", value(TvSetting.PictureMode))
        assertEquals(3, asked("menuitems/settings/current"))
    }

    private val standard = TvOption("Standard", listOf(TvWrite("menuitems/settings/update", "{}")))
}
