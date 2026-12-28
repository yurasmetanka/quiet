package app.quiet.launcher.data

import android.content.Context
import android.content.SharedPreferences
import app.quiet.launcher.ConfigProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/**
 * The TV's own REST API ("JointSpace", Philips Android TVs), served by the TV itself on `https://127.0.0.1:1926/6/`
 * with a self-signed certificate and HTTP digest auth. The login is a user the TV paired before (e.g. Home
 * Assistant's), put on the TV by `install.sh` as `JOINTSPACE_USER` / `JOINTSPACE_PASSWORD`; without it nothing here
 * sends a request.
 *
 * Quirks of the TV's server: it ties the digest nonce to the TCP connection and gets stuck when clients open many
 * connections, so requests go one at a time over one kept-alive connection (bodies read to the end, never
 * `disconnect()`), the digest challenge is reused, and nothing polls. Some answers aren't JSON ("Ok" pages, empty
 * bodies): those count as `{}`.
 *
 * The certificate is trusted on first use: its key is pinned in the config store, so running `install.sh` again (which
 * replaces the whole config) is how to trust a new one.
 */
class JointSpace internal constructor(
    private val context: Context,
    private val base: String,
) {
    constructor(context: Context) : this(context, "https://127.0.0.1:1926/6/")

    private val lock = Mutex()
    private var challenge: DigestChallenge? = null
    private var nonceCount = 0

    /** True when the config has a login. */
    val configured: Boolean get() = login() != null

    suspend fun get(path: String): JSONObject = call("GET", path, null)

    suspend fun post(path: String, body: String): JSONObject = call("POST", path, body)

    private suspend fun call(method: String, path: String, body: String?): JSONObject = lock.withLock {
        withContext(Dispatchers.IO) { exchange(method, path, body) }
    }

    private fun exchange(method: String, path: String, body: String?): JSONObject {
        val (user, password) = login() ?: throw IOException("no JointSpace login")
        val url = URI(base + path).toURL()
        fun authorized(c: DigestChallenge) = send(url, method, body, authorization(c, user, password, method, url))

        var r = challenge?.let { cached ->
            try {
                authorized(cached)
            } catch (e: SocketTimeoutException) {
                throw e // the TV may have acted on it already: never send it twice
            } catch (e: IOException) {
                challenge = null // the TV may have dropped the connection the nonce belonged to: start over once
                null
            }
        } ?: send(url, method, body, null)
        if (r.code == HttpURLConnection.HTTP_UNAUTHORIZED) {
            val fresh = r.authenticate?.let(::parseDigestChallenge)
            if (fresh == null) {
                challenge = null
                throw IOException("HTTP 401 without a digest challenge")
            }
            challenge = fresh
            nonceCount = 0
            r = authorized(fresh)
            if (r.code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                challenge = null
                throw IOException("the TV refused the JointSpace login")
            }
        }
        if (r.code != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${r.code} for $path")
        return parseAnswer(r.text)
    }

    private fun authorization(c: DigestChallenge, user: String, password: String, method: String, url: URL): String {
        nonceCount++
        val cnonce = ByteArray(8).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        val uri = url.path + (url.query?.let { "?$it" } ?: "")
        return digestAuthorization(c, user, password, method, uri, nonceCount, cnonce)
    }

    private class Answer(val code: Int, val text: String, val authenticate: String?)

    private fun send(url: URL, method: String, body: String?, authorization: String?): Answer {
        val c = url.openConnection() as HttpURLConnection
        if (c is HttpsURLConnection) {
            c.sslSocketFactory = tls
            c.hostnameVerifier = loopbackOnly
        }
        c.connectTimeout = 5_000
        c.readTimeout = 20_000 // the settings menu is a few hundred kB
        c.instanceFollowRedirects = false
        c.useCaches = false
        c.requestMethod = method
        c.setRequestProperty("Accept", "application/json")
        authorization?.let { c.setRequestProperty("Authorization", it) }
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(body.toByteArray()) }
        }
        val code = c.responseCode
        // Read every body to the end so the connection goes back to the pool for the next request.
        val text = (if (code >= 400) c.errorStream else c.inputStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        return Answer(code, text, c.getHeaderField("WWW-Authenticate"))
    }

    /** Read on every request: a re-run of install.sh replaces the config while Quiet runs. */
    private fun login(): Pair<String, String>? {
        val user = ConfigProvider.secret(context, USER)?.takeIf { it.isNotBlank() } ?: return null
        val password = ConfigProvider.secret(context, PASSWORD)?.takeIf { it.isNotBlank() } ?: return null
        return user to password
    }

    /** The pin lives with the config, so that a config push forgets it. */
    private fun secrets(): SharedPreferences = context.getSharedPreferences(ConfigProvider.SECRETS, Context.MODE_PRIVATE)

    /** Trust on first use: the first certificate's key is pinned; any other key is refused until the pin is reset. */
    private val tls: SSLSocketFactory by lazy {
        val trust = object : X509TrustManager {
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                val seen = pinOf(chain.firstOrNull() ?: throw CertificateException("no certificate"))
                val pinned = secrets().getString(PIN, null)
                if (!pinMatches(pinned, seen)) throw CertificateException("the TV's certificate changed; run install.sh to trust it again")
                if (pinned == null) secrets().edit().putString(PIN, seen).apply()
            }
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException()
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }.socketFactory
    }

    companion object {
        private const val USER = "JOINTSPACE_USER"
        private const val PASSWORD = "JOINTSPACE_PASSWORD"
        /** Lower case: not a config key, so install.sh never sets or lists it, and its config push clears it. */
        private const val PIN = "jointspace_pin"

        private val random = SecureRandom()
        /** The certificate is self-signed for no particular name; only ever talk to the TV itself. */
        private val loopbackOnly = HostnameVerifier { host, _ -> host == "127.0.0.1" }
    }
}

/** SHA-256 of the certificate's public key, base64. */
internal fun pinOf(cert: X509Certificate): String =
    Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded))

/** Nothing pinned yet: trust (and pin) what we see. Otherwise only the pinned key. */
internal fun pinMatches(pinned: String?, seen: String): Boolean = pinned == null || pinned == seen

/** An answer of the TV as JSON; its non-JSON acknowledgements ("Ok" pages, empty bodies) count as `{}`. */
internal fun parseAnswer(text: String): JSONObject {
    val t = text.trim()
    if (!t.startsWith("{")) return JSONObject()
    return try {
        JSONObject(t)
    } catch (e: JSONException) {
        if (t == "}") JSONObject() else throw IOException("not JSON", e)
    }
}

internal data class DigestChallenge(
    val realm: String,
    val nonce: String,
    val qop: String?,
    val algorithm: String?,
    val opaque: String?,
)

/** `Digest realm="XTV", nonce="…", qop="auth", algorithm=MD5` → its fields; null when it isn't a digest challenge. */
internal fun parseDigestChallenge(header: String): DigestChallenge? {
    val h = header.trim()
    if (!h.startsWith("digest", ignoreCase = true)) return null
    val fields = Regex("""(\w+)\s*=\s*(?:"([^"]*)"|([^,\s]+))""").findAll(h.substring(6))
        .associate { it.groupValues[1].lowercase() to it.groupValues[2].ifEmpty { it.groupValues[3] } }
    return DigestChallenge(
        realm = fields["realm"] ?: return null,
        nonce = fields["nonce"] ?: return null,
        qop = fields["qop"],
        algorithm = fields["algorithm"],
        opaque = fields["opaque"],
    )
}

/** The `Authorization` header answering [c] (RFC 7616: MD5 or SHA-256, `-sess` variants, qop `auth` or none). */
internal fun digestAuthorization(
    c: DigestChallenge,
    user: String,
    password: String,
    method: String,
    uri: String,
    nonceCount: Int,
    cnonce: String,
): String {
    val algorithm = c.algorithm ?: "MD5"
    val hashName = if (algorithm.startsWith("SHA-256", ignoreCase = true)) "SHA-256" else "MD5"
    fun h(s: String) = MessageDigest.getInstance(hashName).digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    val nc = "%08x".format(nonceCount)
    var ha1 = h("$user:${c.realm}:$password")
    if (algorithm.endsWith("-sess", ignoreCase = true)) ha1 = h("$ha1:${c.nonce}:$cnonce")
    val ha2 = h("$method:$uri")
    val qop = c.qop?.split(',')?.map { it.trim() }?.firstOrNull { it == "auth" }
    val response = if (qop != null) h("$ha1:${c.nonce}:$nc:$cnonce:$qop:$ha2") else h("$ha1:${c.nonce}:$ha2")
    return buildString {
        append("""Digest username="$user", realm="${c.realm}", nonce="${c.nonce}", uri="$uri", response="$response"""")
        if (c.algorithm != null) append(", algorithm=${c.algorithm}")
        if (c.opaque != null) append(""", opaque="${c.opaque}"""")
        if (qop != null) append(""", qop=$qop, nc=$nc, cnonce="$cnonce"""")
    }
}
