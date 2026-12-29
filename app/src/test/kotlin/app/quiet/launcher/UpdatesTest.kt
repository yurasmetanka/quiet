package app.quiet.launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.quiet.launcher.data.Release
import app.quiet.launcher.data.UpdateStep
import app.quiet.launcher.data.UpdatedReceiver
import app.quiet.launcher.data.Updates
import app.quiet.launcher.data.isNewer
import app.quiet.launcher.data.parseRelease
import app.quiet.launcher.ui.Dpad
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.net.InetSocketAddress

/** Updating from the TV (DESIGN §6.4). tools/test-tv.sh does the real thing on emulators. */
@RunWith(RobolectricTestRunner::class)
class UpdatesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = MainScope()
    private val m = LauncherModel(context, scope)
    private val next = Release("99.0.0", "http://localhost/quiet.apk", 10)
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val url get() = "http://127.0.0.1:${server.address.port}"
    private var requests = 0

    @Before fun setUp() { Fixtures.fill(m); server.start() }
    @After fun tearDown() { scope.cancel(); server.stop(0) }

    private fun serve(path: String, body: ByteArray) = server.createContext(path) { x ->
        requests++
        assertEquals("Quiet", x.requestHeaders.getFirst("User-Agent"))
        x.sendResponseHeaders(200, body.size.toLong())
        x.responseBody.use { it.write(body) }
    }

    private fun answer(tag: String, name: String = "quiet.apk", size: Int = 10) =
        """{"tag_name":"$tag","assets":[{"name":"$name","size":$size,"browser_download_url":"$url/$name"}]}"""

    /** Runs the main thread until [done]: the network is on another one. */
    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!done()) {
            assertTrue("timed out: $what", System.nanoTime() < end)
            shadowOf(context.mainLooper).idle()
            Thread.sleep(10)
        }
    }

    // What's a newer release

    @Test fun comparesVersionsAsNumbers() {
        assertTrue(isNewer("1.10.0", "1.9.9"))
        assertTrue(isNewer("1.1", "1.0.9"))
        assertFalse(isNewer("1.1.0", "1.1.0"))
        assertFalse(isNewer("1.1", "1.1.0"))
        assertFalse(isNewer("1.0.9", "1.1.0"))
        assertFalse(isNewer("2.0-beta", "1.0.0"))
    }

    @Test fun readsARelease() {
        assertEquals(Release("1.2.3", "$url/quiet.apk", 10), parseRelease(JSONObject(answer("v1.2.3"))))
        assertNull(parseRelease(JSONObject(answer("v1.2.3", name = "notes.txt"))))
    }

    // Checking

    @Test fun checksOnceADayAndRemembers() {
        serve("/latest", answer("v99.0.0").toByteArray())
        val u = Updates(context, scope, "$url/latest")
        val job = scope.launch { u.keepChecking() }
        waitFor("a release") { u.release.value != null }
        assertEquals("99.0.0", u.release.value?.version)
        job.cancel()
        // The launcher restarts the same day.
        val again = Updates(context, scope, "$url/latest")
        assertEquals("99.0.0", again.release.value?.version)
        scope.launch { again.keepChecking() }
        shadowOf(context.mainLooper).idle()
        Thread.sleep(200)
        assertEquals(1, requests)
    }

    @Test fun nothingWhenThisIsTheNewest() {
        serve("/latest", answer("v${BuildConfig.VERSION_NAME}").toByteArray())
        val u = Updates(context, scope, "$url/latest")
        scope.launch { u.keepChecking() }
        val sp = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
        waitFor("the check") { sp.contains("checked") }
        assertNull(u.release.value)
    }

    @Test fun buildsOfYourOwnNeverAsk() {
        assertEquals("", BuildConfig.UPDATES)
        scope.launch { m.updates.keepChecking() }
        shadowOf(context.mainLooper).idle()
        assertFalse(context.getSharedPreferences("updates", Context.MODE_PRIVATE).contains("checked"))
    }

    // Installing

    @Test fun downloadsAndHandsItToAndroid() {
        serve("/quiet.apk", ByteArray(200_000) { 1 })
        m.updates.release.value = Release("99.0.0", "$url/quiet.apk", 200_000)
        m.updates.install()
        assertEquals(UpdateStep.Downloading(0), m.updates.step.value)
        // Robolectric's installer takes the APK and answers at once, without a status: that counts as a no.
        waitFor("Android's answer") { m.updates.step.value is UpdateStep.Failed }
        assertEquals(UpdateStep.Failed("The TV didn't accept it (code 1)."), m.updates.step.value)
    }

    @Test fun aCutOffDownloadFails() {
        serve("/quiet.apk", ByteArray(100))
        m.updates.release.value = Release("99.0.0", "$url/quiet.apk", 200)
        m.updates.install()
        waitFor("the failure") { m.updates.step.value is UpdateStep.Failed }
        assertTrue(context.packageManager.packageInstaller.mySessions.isEmpty())
    }

    @Test fun opensAgainAfterAnUpdateFromTheTvOnly() {
        val app = shadowOf(context as android.app.Application)
        val replaced = android.content.Intent(android.content.Intent.ACTION_MY_PACKAGE_REPLACED)
        UpdatedReceiver().onReceive(context, replaced) // ./install.sh
        assertNull(app.nextStartedActivity)
        context.getSharedPreferences("updates", Context.MODE_PRIVATE).edit().putLong("replacing", System.currentTimeMillis()).commit()
        UpdatedReceiver().onReceive(context, replaced)
        assertTrue(app.nextStartedActivity.hasCategory(android.content.Intent.CATEGORY_HOME))
        UpdatedReceiver().onReceive(context, replaced)
        assertNull(app.nextStartedActivity)
    }

    // Asking

    @Test fun asksOncePerVersion() {
        m.updates.release.value = next
        m.start()
        assertEquals(Screen.Update, m.screen.value)
        m.dispatch(Dpad.Down); m.dispatch(Dpad.Ok) // Later
        assertEquals(Screen.Home, m.screen.value)
        m.stop(); m.start()
        assertEquals(Screen.Home, m.screen.value)
        m.stop(); m.updates.release.value = next.copy(version = "99.0.1"); m.start()
        assertEquals(Screen.Update, m.screen.value)
        m.stop()
    }

    @Test fun doesntOpenWhileYoureUsingQuiet() {
        m.start()
        m.updates.release.value = next
        shadowOf(context.mainLooper).idle()
        assertEquals(Screen.Home, m.screen.value)
        m.stop()
    }

    @Test fun homeInAnotherAppLeadsToTheQuestionAndHomeInQuietLeavesIt() {
        m.updates.release.value = next
        m.start()
        m.goHome(inFront = false)
        assertEquals(Screen.Update, m.screen.value)
        m.goHome()
        assertEquals(Screen.Home, m.screen.value)
        m.stop(); m.start() // that was no answer
        assertEquals(Screen.Update, m.screen.value)
        m.dispatch(Dpad.Back) // this is
        m.stop(); m.start()
        assertEquals(Screen.Home, m.screen.value)
        m.stop()
    }

    @Test fun homeOverASidePanelAsksToo() {
        m.start()
        m.updates.release.value = next // found while the TV's settings were open beside Quiet, which stayed visible
        m.goHome(inFront = false)
        assertEquals(Screen.Update, m.screen.value)
        m.stop()
    }

    @Test fun laterStaysInControls() {
        assertNull(m.controls.categories().find { it.id == "update" })
        m.updates.release.value = next
        val cats = m.controls.categories()
        assertEquals("update", cats.last().id)
        m.dispatch(Dpad.Up)
        m.controls.catIndex = cats.lastIndex
        m.dispatch(Dpad.Right); m.dispatch(Dpad.Ok)
        assertEquals(Screen.Update, m.screen.value)
        m.dispatch(Dpad.Back)
        assertEquals(Screen.Controls, m.screen.value)
    }

    @Test fun backCancelsTheDownload() {
        val hold = java.util.concurrent.CountDownLatch(1)
        server.createContext("/slow") { hold.await() }
        m.updates.release.value = next.copy(apk = "$url/slow")
        m.update.open()
        m.dispatch(Dpad.Ok)
        assertEquals(UpdateStep.Downloading(0), m.updates.step.value)
        m.dispatch(Dpad.Ok) // nothing to choose now
        m.dispatch(Dpad.Back)
        assertEquals(UpdateStep.Ask, m.updates.step.value)
        assertEquals(Screen.Home, m.screen.value)
        hold.countDown()
        waitFor("the session to go") { context.packageManager.packageInstaller.mySessions.isEmpty() }
        assertNotNull(m.updates.release.value)
    }
}
