package app.quiet.launcher.data

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import app.quiet.launcher.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/** A published Quiet: [version] is "1.2.3", [apk] where to download it, [size] in bytes. */
data class Release(val version: String, val apk: String, val size: Long)

/** How far an update is. */
sealed interface UpdateStep {
    data object Ask : UpdateStep
    data class Downloading(val percent: Int) : UpdateStep
    /** Android has it, and may be asking the user to confirm. It closes Quiet when it's done. */
    data object Installing : UpdateStep
    data class Failed(val why: String) : UpdateStep
}

private const val CHECK_MS = 24 * 3600_000L
private const val CHECK_RETRY_MS = 30 * 60_000L
/** Longer than Android takes to install, its question included. */
private const val REOPEN_MS = 5 * 60_000L

/**
 * Newer releases of Quiet (DESIGN §6.4). Asks [source] (GitHub's "latest release") once a day while the launcher is
 * visible, and installs only when told to. Android itself refuses an APK that isn't signed with this Quiet's key.
 * Builds of your own have no [source]: they never ask, because a release can't replace them.
 */
class Updates(private val context: Context, private val scope: CoroutineScope, private val source: String = BuildConfig.UPDATES) {
    private val sp = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private var job: Job? = null

    /** The release to offer, remembered across restarts; null when this Quiet is the newest. */
    val release = MutableStateFlow(saved())
    val step = MutableStateFlow<UpdateStep>(UpdateStep.Ask)

    /** Whether the user has been asked about [release]. Once per version: after that it waits in Controls. */
    var asked: Boolean
        get() = release.value?.version == sp.getString("asked", null)
        set(yes) = sp.edit { putString("asked", if (yes) release.value?.version else null) }

    private fun saved(): Release? {
        if (source.isEmpty()) return null
        val r = Release(sp.getString("version", null) ?: return null, sp.getString("apk", null) ?: return null, sp.getLong("size", 0))
        return r.takeIf { isNewer(it.version, BuildConfig.VERSION_NAME) }
    }

    /** Checks once a day until cancelled, sooner after a failure. The time of the last check outlives the process. */
    suspend fun keepChecking() {
        while (source.isNotEmpty()) {
            val age = System.currentTimeMillis() - sp.getLong("checked", 0)
            if (age in 0 until CHECK_MS) { delay(CHECK_MS - age); continue }
            try {
                val r = withContext(Dispatchers.IO) { parseRelease(JSONObject(open(source).let { c -> c.inputStream.bufferedReader().use { it.readText() } })) }
                    ?.takeIf { isNewer(it.version, BuildConfig.VERSION_NAME) }
                sp.edit {
                    putLong("checked", System.currentTimeMillis())
                    putString("version", r?.version).putString("apk", r?.apk).putLong("size", r?.size ?: 0)
                }
                if (step.value !is UpdateStep.Downloading && step.value != UpdateStep.Installing) release.value = r
                Log.i("Quiet", "newest release: ${r?.version ?: "this one"}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.i("Quiet", "can't check for updates: $e")
                delay(CHECK_RETRY_MS)
            }
        }
    }

    /** Downloads [release] and hands it to Android, which replaces and restarts Quiet. */
    fun install() {
        val r = release.value ?: return
        job?.cancel()
        step.value = UpdateStep.Downloading(0)
        job = scope.launch {
            step.value = try {
                when (val status = downloadAndInstall(r)) {
                    // Cancelled in Android's question: ours is on screen again.
                    PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateStep.Ask
                    PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateStep.Failed("There isn't enough space on the TV.")
                    else -> UpdateStep.Failed("The TV didn't accept it (code $status).")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Log.w("Quiet", "update: $e")
                UpdateStep.Failed("The download didn't finish. Is the TV online?")
            } catch (e: Exception) {
                Log.w("Quiet", "update: $e")
                UpdateStep.Failed("The TV didn't accept it.")
            }
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        step.value = UpdateStep.Ask
    }

    @SuppressLint("RequestInstallPackagesPolicy") // it's what the permission is for
    private suspend fun downloadAndInstall(r: Release): Int {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            // The user has just said yes in Quiet. Before Android 12 the system asks once more.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                withContext(Dispatchers.IO) { download(r, session) }
                step.value = UpdateStep.Installing
                return commit(session, id)
            }
        } finally {
            runCatching { installer.abandonSession(id) } // does nothing once Android has installed it
        }
    }

    private suspend fun download(r: Release, session: PackageInstaller.Session) {
        val job = kotlin.coroutines.coroutineContext
        val c = open(r.apk)
        try {
            c.inputStream.use { from ->
                session.openWrite("quiet.apk", 0, r.size).use { to ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = from.read(buffer)
                        if (n < 0) break
                        job.ensureActive()
                        to.write(buffer, 0, n)
                        done += n
                        val percent = (done * 100 / r.size).toInt().coerceAtMost(100)
                        step.update { if (it is UpdateStep.Downloading) UpdateStep.Downloading(percent) else it } // not after a cancel
                    }
                    if (done != r.size) throw IOException("got $done of ${r.size} bytes")
                    session.fsync(to)
                }
            }
        } finally {
            c.disconnect()
        }
    }

    /** Hands the session to Android, opens its question if it has one, and waits for the final status. */
    private suspend fun commit(session: PackageInstaller.Session, id: Int): Int {
        val action = "${context.packageName}.UPDATE"
        val results = Channel<Intent>(Channel.UNLIMITED)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { results.trySend(i) }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            // Mutable: Android adds the status to it.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            sp.edit(commit = true) { putLong("replacing", System.currentTimeMillis()) } // Android may kill us any time now
            session.commit(PendingIntent.getBroadcast(context, id, Intent(action).setPackage(context.packageName), flags).intentSender)
            while (true) {
                val result = results.receive()
                val status = result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                Log.i("Quiet", "update: status $status ${result.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()}")
                if (status != PackageInstaller.STATUS_PENDING_USER_ACTION) return status
                val question = IntentCompat.getParcelableExtra(result, Intent.EXTRA_INTENT, Intent::class.java) ?: return PackageInstaller.STATUS_FAILURE
                context.startActivity(question.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        } finally {
            context.unregisterReceiver(receiver)
            sp.edit { remove("replacing") } // still here, so not replaced
        }
    }

    /** Says only "Quiet" about itself: Android's default names the TV's model. */
    private fun open(url: String): HttpURLConnection {
        val c = URI(url).toURL().openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 15_000
        c.setRequestProperty("User-Agent", "Quiet")
        if (c.responseCode != HttpURLConnection.HTTP_OK) { c.disconnect(); throw IOException("HTTP ${c.responseCode}") }
        return c
    }
}

/**
 * The first thing a new version hears. Android closed Quiet to replace it and the app underneath came to the front, so
 * after an update from the TV Quiet opens again. Not after one from the computer: you may be watching something.
 */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val sp = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
        val since = System.currentTimeMillis() - sp.getLong("replacing", 0)
        sp.edit { remove("replacing") }
        if (since !in 0..REOPEN_MS) return
        context.startActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

/** Reads GitHub's answer about a release. Null when it has no quiet.apk (yet). */
internal fun parseRelease(json: JSONObject): Release? {
    val assets = json.getJSONArray("assets")
    return (0 until assets.length()).map { assets.getJSONObject(it) }
        .firstOrNull { it.getString("name") == "quiet.apk" }
        ?.let { Release(json.getString("tag_name").removePrefix("v"), it.getString("browser_download_url"), it.getLong("size")) }
        ?.takeIf { it.size > 0 }
}

/** Whether version [a] ("1.10.0") comes after [b]. False when either isn't plain numbers. */
internal fun isNewer(a: String, b: String): Boolean {
    fun parts(v: String): List<Int>? = v.split('.').map { it.toIntOrNull() ?: return null }
    val x = parts(a) ?: return false
    val y = parts(b) ?: return false
    for (i in 0 until maxOf(x.size, y.size)) {
        val d = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
        if (d != 0) return d > 0
    }
    return false
}
