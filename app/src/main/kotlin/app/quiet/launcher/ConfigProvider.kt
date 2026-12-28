package app.quiet.launcher

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import java.io.FileNotFoundException
import java.io.InputStream
import kotlin.concurrent.thread

/**
 * Your local config (Home Assistant URL and token, the TV API login, the weather's city), kept in the private
 * SharedPreferences [SECRETS]. Features read it with [secret] each time they use it, not once at start (a re-run of install.sh replaces
 * it while Quiet runs); a missing value means you haven't provided it.
 *
 * `./install.sh` streams the KEY=VALUE lines of the `.env` files in `~/.config/quiet/` over ADB:
 * `adb shell content write --uri content://app.quiet.launcher.config < lines`, ending with a `#push <id>` line. The
 * values only travel through a pipe: never on a command line, in a broadcast or in a system dump. A complete push
 * replaces the whole config; one cut short (no end line) changes nothing.
 * `adb shell content call --uri content://app.quiet.launcher.config --method keys` gives the stored names and the last
 * push id, never values.
 *
 * Only the ADB shell gets in: the provider needs `android.permission.DUMP` (manifest), which only the shell and
 * privileged system apps hold, and every entry point also checks that the caller is the shell's uid (keep that check).
 * Never log or show the values.
 */
class ConfigProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        requireShell()
        if ('w' !in mode) throw FileNotFoundException("write only")
        val app = context!!.applicationContext
        val (source, sink) = ParcelFileDescriptor.createPipe()
        thread(name = "config") { receive(app, ParcelFileDescriptor.AutoCloseInputStream(source)) }
        return sink
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        requireShell()
        if (method != "keys") return null
        val prefs = prefs(context!!)
        return Bundle().apply {
            putString("keys", prefs.all.keys.filter { KEY.matches(it) }.sorted().joinToString(" "))
            putString("push", prefs.getString(PUSH, ""))
        }
    }

    private fun requireShell() {
        if (Binder.getCallingUid() != SHELL_UID) throw SecurityException("only ./install.sh, over ADB, may do this")
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?):
        Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

    companion object {
        const val SECRETS = "quiet_secrets"
        private const val SHELL_UID = 2000   // android.os.Process.SHELL_UID
        private const val PUSH = "#push"
        private val KEY = Regex("[A-Z][A-Z0-9_]*")
        private val LINE = Regex("([A-Z][A-Z0-9_]*)=(.+)")
        private val END = Regex("#push ([A-Za-z0-9]+)")

        /** A value you provided (e.g. `HA_URL`, `HA_TOKEN`), or null. */
        fun secret(context: Context, key: String): String? = prefs(context).getString(key, null)

        /** Reads one push to its end (install.sh closes its end of the pipe), [store]s it and closes [input]. */
        internal fun receive(context: Context, input: InputStream): Int =
            input.bufferedReader().use { store(context, it.readText()) }

        /**
         * Replaces the whole config with these KEY=VALUE lines (what install.sh sent) and returns how many it kept;
         * without the closing `#push <id>` line the push was cut short: keeps what it had and returns -1.
         */
        internal fun store(context: Context, text: String): Int {
            val lines = text.lines().map { it.trimEnd('\r') }.filter { it.isNotBlank() }
            val push = lines.lastOrNull()?.let { END.matchEntire(it) }?.groupValues?.get(1) ?: return -1
            val values = lines.mapNotNull { LINE.matchEntire(it)?.destructured }
            val edit = prefs(context).edit().clear().putString(PUSH, push)
            for ((k, v) in values) edit.putString(k, v)
            edit.commit()
            return values.size
        }

        private fun prefs(context: Context) = context.getSharedPreferences(SECRETS, Context.MODE_PRIVATE)
    }
}
