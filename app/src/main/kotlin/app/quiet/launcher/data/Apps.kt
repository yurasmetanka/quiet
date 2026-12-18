package app.quiet.launcher.data

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppEntry(val packageName: String, val label: String, val component: ComponentName)

/** Sort key: case-insensitive, ignoring a leading "The " (DESIGN §6.3). */
fun sortKey(label: String): String = label.trim().lowercase().removePrefix("the ").trim()

/**
 * Every app with a TV launch intent (LEANBACK_LAUNCHER, falling back to LAUNCHER), A to Z, without this launcher.
 * Refreshes itself when apps are installed, removed or changed.
 */
class AppsRepository(private val context: Context) {
    private val _apps = MutableStateFlow<List<AppEntry>>(emptyList())
    val apps: StateFlow<List<AppEntry>> = _apps.asStateFlow()

    /** Called with the package after an app is installed, removed or updated (and the list refreshed). */
    var onPackageChanged: (String) -> Unit = {}

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            refresh()
            i.data?.schemeSpecificPart?.let(onPackageChanged)
        }
    }

    fun start() {
        refresh()
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        context.registerReceiver(receiver, f)
    }

    /** Replaces the list (tests and previews). */
    fun setApps(list: List<AppEntry>) { _apps.value = list.sortedBy { sortKey(it.label) } }

    fun stop() = runCatching { context.unregisterReceiver(receiver) }

    fun refresh() {
        val pm = context.packageManager
        val byPkg = LinkedHashMap<String, AppEntry>()
        for (category in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
            val q = Intent(Intent.ACTION_MAIN).addCategory(category)
            for (ri in pm.queryIntentActivities(q, PackageManager.MATCH_ALL)) {
                val ai = ri.activityInfo ?: continue
                if (ai.packageName == context.packageName || ai.packageName in byPkg) continue
                if (!ai.enabled || !ai.applicationInfo.enabled) continue
                byPkg[ai.packageName] = AppEntry(
                    ai.packageName,
                    ri.loadLabel(pm).toString(),
                    ComponentName(ai.packageName, ai.name),
                )
            }
        }
        _apps.value = byPkg.values.sortedBy { sortKey(it.label) }
    }

    /** Launch intent for an app: the TV one first. */
    fun launchIntent(pkg: String): Intent? {
        val pm = context.packageManager
        return (pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg))
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    }

    fun launch(pkg: String): Boolean {
        val i = launchIntent(pkg) ?: return false
        return runCatching { context.startActivity(i); true }.getOrDefault(false)
    }
}
