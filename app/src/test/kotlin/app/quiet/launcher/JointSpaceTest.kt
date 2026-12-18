package app.quiet.launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.quiet.launcher.data.DigestChallenge
import app.quiet.launcher.data.JointSpace
import app.quiet.launcher.data.digestAuthorization
import app.quiet.launcher.data.parseAnswer
import app.quiet.launcher.data.parseDigestChallenge
import app.quiet.launcher.data.pinMatches
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.net.InetSocketAddress

/** The JointSpace client: digest auth by hand, the TV's odd answers, trust on first use. */
@RunWith(RobolectricTestRunner::class)
class JointSpaceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var server: HttpServer
    private val seen = mutableListOf<String>()
    private var nonce = "n1"
    private var answer = """{"power":"On"}"""
    /** Answer the next request with a bare 401, no challenge (a server restarting). */
    private var bare401 = false

    /** A TV: digest realm "XTV", qop auth, user "quiet" / "s3cret"; a nonce from an earlier [nonce] is stale. */
    @Before fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val auth = ex.requestHeaders.getFirst("Authorization")
            val body = ex.requestBody.readBytes().decodeToString()
            seen += "${ex.requestMethod} ${ex.requestURI} ${if (auth == null) "-" else "auth"} $body".trim()
            val ok = auth != null && run {
                val f = Regex("""(\w+)="?([^",]*)"?""").findAll(auth.removePrefix("Digest ")).associate { it.groupValues[1] to it.groupValues[2] }
                val c = DigestChallenge("XTV", f["nonce"]!!, "auth", null, null)
                f["nonce"] == nonce && f["uri"] == ex.requestURI.toString() &&
                    auth == digestAuthorization(c, "quiet", "s3cret", ex.requestMethod, f["uri"]!!, f["nc"]!!.toInt(16), f["cnonce"]!!)
            }
            if (bare401) {
                bare401 = false
                ex.sendResponseHeaders(401, -1)
                ex.responseBody.close()
                return@createContext
            }
            val bytes = (if (ok) answer else "").toByteArray()
            if (!ok) ex.responseHeaders.add("WWW-Authenticate", """Digest realm="XTV", nonce="$nonce", qop="auth"""")
            ex.sendResponseHeaders(if (ok) 200 else 401, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        login("quiet", "s3cret")
    }

    @After fun tearDown() = server.stop(0)

    private fun login(user: String?, password: String?) {
        context.getSharedPreferences("quiet_secrets", Context.MODE_PRIVATE).edit()
            .putString("JOINTSPACE_USER", user).putString("JOINTSPACE_PASSWORD", password).commit()
    }

    private fun tv() = JointSpace(context, "http://127.0.0.1:${server.address.port}/6/")

    @Test fun digestMatchesRfc2617() {
        val c = parseDigestChallenge(
            """Digest realm="testrealm@host.com", qop="auth,auth-int", nonce="dcd98b7102dd2f0e8b11d0f600bfb0c093", opaque="5ccc069c403ebaf9f0171e9517f40e41"""",
        )!!
        assertEquals(DigestChallenge("testrealm@host.com", "dcd98b7102dd2f0e8b11d0f600bfb0c093", "auth,auth-int", null, "5ccc069c403ebaf9f0171e9517f40e41"), c)
        val header = digestAuthorization(c, "Mufasa", "Circle Of Life", "GET", "/dir/index.html", 1, "0a4f113b")
        assertTrue(header, header.contains("""response="6629fae49393a05397450978507c4ef1""""))
        assertTrue(header, header.contains("""qop=auth, nc=00000001, cnonce="0a4f113b""""))
        assertTrue(header, header.contains("""opaque="5ccc069c403ebaf9f0171e9517f40e41""""))
        assertEquals(null, parseDigestChallenge("""Basic realm="x""""))
        assertEquals(null, parseDigestChallenge("""Digest nonce="x""""))
    }

    @Test fun authenticatesOnceThenReusesTheChallenge() = runBlocking {
        val api = tv()
        assertEquals("On", api.get("ambilight/power").getString("power"))
        assertEquals("On", api.get("ambilight/power").getString("power"))
        assertEquals(listOf("GET /6/ambilight/power -", "GET /6/ambilight/power auth", "GET /6/ambilight/power auth"), seen)
    }

    @Test fun staleNonceAuthenticatesAgain() = runBlocking {
        val api = tv()
        api.get("ambilight/power")
        nonce = "n2"
        answer = "<html><head><title>Ok</title></head><body>Ok</body></html>"
        assertEquals(0, api.post("ambilight/power", """{"power":"Off"}""").length())
        assertEquals(
            listOf(
                "GET /6/ambilight/power -", "GET /6/ambilight/power auth",
                """POST /6/ambilight/power auth {"power":"Off"}""", """POST /6/ambilight/power auth {"power":"Off"}""",
            ),
            seen,
        )
    }

    @Test fun a401WithoutAChallengeStartsOver() = runBlocking {
        val api = tv()
        api.get("ambilight/power")
        bare401 = true
        try {
            api.get("ambilight/power"); fail()
        } catch (e: IOException) {
            assertEquals("HTTP 401 without a digest challenge", e.message)
        }
        assertEquals("On", api.get("ambilight/power").getString("power")) // asks for a new challenge
        assertEquals(
            listOf("GET /6/ambilight/power -", "GET /6/ambilight/power auth", "GET /6/ambilight/power auth", "GET /6/ambilight/power -", "GET /6/ambilight/power auth"),
            seen,
        )
    }

    @Test fun wrongPasswordFails() = runBlocking {
        login("quiet", "wrong")
        try {
            tv().get("ambilight/power"); fail()
        } catch (e: IOException) {
            assertEquals("the TV refused the JointSpace login", e.message)
        }
    }

    @Test fun noLoginNoRequests() = runBlocking {
        login(null, null)
        val api = tv()
        assertFalse(api.configured)
        try {
            api.get("ambilight/power"); fail()
        } catch (e: IOException) {
            assertTrue(seen.isEmpty())
        }
    }

    @Test fun theTvsNonJsonAnswers() {
        assertEquals(0, parseAnswer("").length())
        assertEquals(0, parseAnswer("<html><head><title>Ok</title></head><body>Ok</body></html>").length())
        assertEquals(0, parseAnswer("Context Service not started").length())
        assertEquals(0, parseAnswer("}").length())
        assertEquals("On", parseAnswer(""" {"power":"On"} """).getString("power"))
        try {
            parseAnswer("""{"power":"""); fail()
        } catch (e: IOException) {
            // a broken answer is an error, not an empty one
        }
    }

    @Test fun trustOnFirstUse() {
        assertTrue(pinMatches(null, "abc"))
        assertTrue(pinMatches("abc", "abc"))
        assertFalse(pinMatches("abc", "xyz"))
    }
}
