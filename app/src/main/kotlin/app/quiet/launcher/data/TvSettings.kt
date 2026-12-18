package app.quiet.launcher.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/*
 * The TV settings behind Sound & picture (DESIGN §6.2 item 1), read from and written to the TV's own settings menu
 * through JointSpace (menuitems/settings/structure, /current, /update). Node ids differ per model and firmware, so
 * the nodes are found by their `context`. A setting the TV doesn't offer this way is missing from [TvSettings]: its
 * row then opens the TV's own settings page, or hides (Ambilight, Sleep timer).
 */

enum class TvSetting { SoundOutput, PictureMode, Ambilight, SleepTimer }

/** One request that applies an option: POST [body] to [path]. */
data class TvWrite(val path: String, val body: String)

data class TvOption(val label: String, val writes: List<TvWrite>)

/** What a row shows, and the options the TV allows right now. [selected] is -1 when none is current; no options = read only. */
data class TvChoice(val value: String, val options: List<TvOption>, val selected: Int)

typealias TvSettings = Map<TvSetting, TvChoice>

private const val TAG = "Quiet"

class TvSettingsRepository(private val api: JointSpace) {
    private var menu: TvMenu? = null
    /** Translations of the TV's string ids, in the device's language. */
    private val names = HashMap<String, String>()
    /**
     * A pick's requests and a read's take turns at the TV, so a read can see the TV before or halfway through a pick.
     * [picks] changes when a pick starts and when it ends, [picking] counts the picks under way: a read that overlapped
     * one isn't shown (the pick shows its value at once) and reads again.
     */
    private var picks = 0
    private var picking = 0

    /** Reads the TV's settings into [into]. Keeps what it had when the TV doesn't answer; no login = no requests. */
    suspend fun refresh(into: MutableStateFlow<TvSettings>) {
        if (!api.configured) return
        try {
            // An empty answer (the TV's server still starting) isn't kept: the next start asks again.
            val m = menu ?: api.get("menuitems/settings/structure").let { s ->
                parseMenu(s).also {
                    Log.i(TAG, "TV menu: $it")
                    if (s.has("node")) menu = it
                }
            }
            if (m.nodeIds.isEmpty()) return
            repeat(3) {
                val before = picks
                val current = parseCurrent(api.post("menuitems/settings/current", currentRequest(m.nodeIds)))
                val ambilightOff = m.ambilight != null && ambilightPowerOff()
                translate(namesNeeded(m, current))
                if (picks == before && picking == 0) {
                    into.value = tvChoices(m, current, ambilightOff) { names[it] ?: readableName(it) }
                    return
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "TV settings: ${e.message}")
        }
    }

    /** Sends [option]'s requests; false when the TV didn't take them. */
    suspend fun apply(option: TvOption): Boolean {
        picks++
        picking++
        return try {
            for (w in option.writes) api.post(w.path, w.body)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "TV setting: ${e.message}")
            false
        } finally {
            picks++
            picking--
        }
    }

    /** Ambilight switched off through ambilight/power (Home Assistant does that) leaves the menu's style as it was. */
    private suspend fun ambilightPowerOff(): Boolean = try {
        isPowerOff(api.get("ambilight/power"))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "TV Ambilight power: ${e.message}")
        false
    }

    /** The TV's names for its option ids (POST strings); ids it can't name keep a readable form of the id. */
    private suspend fun translate(ids: Set<String>) {
        val missing = ids.filter { it !in names && it.contains(".R.string.") }
        if (missing.isEmpty()) return
        try {
            for (chunk in missing.chunked(50)) names.putAll(parseStrings(api.post("strings", stringsRequest(chunk, Locale.getDefault()))))
            // The TV answered and has no words for these: don't ask again.
            for (id in missing) names.getOrPut(id) { readableName(id) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "TV strings: ${e.message}") // the rows use readable ids this time and ask again next time
        }
    }
}

/* ---------- The settings menu ---------- */

internal data class MenuEnum(val id: Int, val stringId: String)
internal data class MenuList(val nodeId: Int, val enums: List<MenuEnum>)
internal data class MenuSlider(val nodeId: Int, val min: Int, val max: Int, val step: Int)
internal data class AmbilightGroup(val nodeId: Int, val context: String, val enums: List<MenuEnum>)
internal data class AmbilightMenu(val styleNodeId: Int, val offNodeId: Int?, val groups: List<AmbilightGroup>)

/** The nodes of the TV's settings menu that Sound & picture uses; null = this TV's menu doesn't have it. */
internal data class TvMenu(val picture: MenuList?, val sound: MenuList?, val sleep: MenuSlider?, val ambilight: AmbilightMenu?) {
    val nodeIds: List<Int>
        get() = listOfNotNull(sound?.nodeId, picture?.nodeId, ambilight?.styleNodeId) +
            ambilight?.groups.orEmpty().map { it.nodeId } + listOfNotNull(sleep?.nodeId)
}

/** Finds the nodes in GET menuitems/settings/structure. */
internal fun parseMenu(structure: JSONObject): TvMenu {
    val nodes = mutableListOf<JSONObject>()
    fun walk(n: JSONObject) {
        nodes += n
        val children = n.optJSONObject("data")?.optJSONArray("nodes") ?: return
        for (i in 0 until children.length()) children.optJSONObject(i)?.let(::walk)
    }
    structure.optJSONObject("node")?.let(::walk)
    fun find(type: String, vararg contexts: String): JSONObject? = contexts.firstNotNullOfOrNull { c ->
        nodes.firstOrNull { it.optString("context") == c && it.optString("type") == type && it.has("node_id") }
    }
    fun list(n: JSONObject?) = n?.let { MenuList(it.getInt("node_id"), enumsOf(it)) }

    val sleep = find("SLIDER_NODE", "sleeptimer", "sleep_timer")?.let { n ->
        val d = n.optJSONObject("data")?.optJSONObject("slider_data") ?: return@let null
        MenuSlider(n.getInt("node_id"), d.optInt("min", 0), d.optInt("max", 0), d.optInt("step_size", 1).coerceAtLeast(1))
    }
    val ambilight = find("PARENT_NODE", "ambilight_style")?.let { style ->
        val children = style.optJSONObject("data")?.optJSONArray("nodes") ?: JSONArray()
        val kids = (0 until children.length()).mapNotNull { children.optJSONObject(it) }.filter { it.has("node_id") }
        AmbilightMenu(
            styleNodeId = style.getInt("node_id"),
            offNodeId = kids.firstOrNull { it.optString("context") == "ambilight_off" }?.getInt("node_id"),
            groups = kids.filter { it.optString("type") == "LIST_NODE" && enumsOf(it).isNotEmpty() }
                .map { AmbilightGroup(it.getInt("node_id"), it.optString("context"), enumsOf(it)) },
        ).takeIf { it.groups.isNotEmpty() }
    }
    return TvMenu(
        picture = list(find("LIST_NODE", "picture_style")),
        sound = list(find("LIST_NODE", "tv_speakers", "audio_out")),
        sleep = sleep?.takeIf { it.max > it.min },
        ambilight = ambilight,
    )
}

private fun enumsOf(node: JSONObject): List<MenuEnum> {
    val a = node.optJSONObject("data")?.optJSONArray("enums") ?: return emptyList()
    return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
        .filter { it.has("enum_id") }
        .map { MenuEnum(it.getInt("enum_id"), it.optString("string_id")) }
}

/* ---------- Current values ---------- */

internal data class EnumValue(val id: Int, val stringId: String, val available: Boolean)

internal data class NodeValue(
    val available: Boolean,
    val controllable: Boolean,
    /** List node: the current enum id. */
    val selected: Int?,
    /** Parent node: the child that's on (Ambilight style). */
    val activeNode: Int?,
    /** Slider or number. */
    val number: Int?,
    /** List node: its options as the TV allows them now. */
    val enums: List<EnumValue>,
)

/** Body of POST menuitems/settings/current. */
internal fun currentRequest(nodeIds: List<Int>): String =
    JSONObject().put("nodes", JSONArray(nodeIds.map { JSONObject().put("nodeid", it) })).toString()

/** Answer of POST menuitems/settings/current, by node id. */
internal fun parseCurrent(json: JSONObject): Map<Int, NodeValue> {
    val values = json.optJSONArray("values") ?: return emptyMap()
    return (0 until values.length()).mapNotNull { i ->
        val entry = values.optJSONObject(i) ?: return@mapNotNull null
        val v = entry.optJSONObject("value") ?: return@mapNotNull null
        if (!v.has("Nodeid")) return@mapNotNull null
        // Some TVs put "data" next to "value" instead of inside it.
        val d = v.optJSONObject("data") ?: entry.optJSONObject("data") ?: JSONObject()
        val enums = d.optJSONArray("enum_values")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.has("enum_id") }
                .map { EnumValue(it.getInt("enum_id"), it.optString("string_id"), it.flag("available")) }
        }.orEmpty()
        v.getInt("Nodeid") to NodeValue(
            available = v.flag("Available"),
            controllable = v.flag("Controllable"),
            selected = d.intOrNull("selected_item"),
            activeNode = d.intOrNull("activenode_id"),
            number = d.intOrNull("value"),
            enums = enums,
        )
    }.toMap()
}

/** true/false or "true"/"false"; missing = true. */
private fun JSONObject.flag(name: String): Boolean = when (val v = opt(name)) {
    is Boolean -> v
    is String -> !v.equals("false", ignoreCase = true)
    else -> true
}

private fun JSONObject.intOrNull(name: String): Int? = if (has(name) && !isNull(name)) (opt(name) as? Number)?.toInt() else null

/* ---------- Rows ---------- */

private val SLEEP_MINUTES = listOf(0, 15, 30, 60, 90)

fun sleepLabel(minutes: Int) = if (minutes <= 0) "Off" else "$minutes min"

/** What Sound & picture shows for [menu] given the [current] values; [name] turns the TV's string ids into words. */
internal fun tvChoices(menu: TvMenu, current: Map<Int, NodeValue>, ambilightOff: Boolean = false, name: (String) -> String): TvSettings = buildMap {
    menu.sound?.let { listChoice(it, current, name) }?.let { put(TvSetting.SoundOutput, it) }
    menu.picture?.let { listChoice(it, current, name) }?.let { put(TvSetting.PictureMode, it) }
    menu.ambilight?.let { ambilightChoice(it, current, ambilightOff) }?.let { put(TvSetting.Ambilight, it) }
    menu.sleep?.let { sleepChoice(it, current) }?.let { put(TvSetting.SleepTimer, it) }
}

private fun choice(value: String, options: List<TvOption>, selected: Int, controllable: Boolean): TvChoice? = when {
    !controllable -> if (value.isEmpty()) null else TvChoice(value, emptyList(), -1)
    options.isEmpty() && value.isEmpty() -> null
    else -> TvChoice(value, options, selected)
}

private fun listChoice(node: MenuList, current: Map<Int, NodeValue>, name: (String) -> String): TvChoice? {
    val v = current[node.nodeId] ?: return null // no answer for this node: don't guess
    if (!v.available) return null
    // Some menus only list the options with the current value (sound output on 2019 TVs).
    val all = node.enums.ifEmpty { v.enums.map { MenuEnum(it.id, it.stringId) } }
    val unavailable = v.enums.filter { !it.available }.map { it.id }.toSet()
    // The TV hides some options at times (HDR styles without HDR content); some lists repeat a name under a second id.
    val shown = all.filter { it.id !in unavailable || it.id == v.selected }
        .groupBy { name(it.stringId) }
        .map { (label, same) -> label to (same.firstOrNull { it.id == v.selected } ?: same.first()).id }
    val selected = shown.indexOfFirst { it.second == v.selected }
    val value = shown.getOrNull(selected)?.first ?: ""
    val options = shown.map { (label, id) -> TvOption(label, listOf(menuUpdate(node.nodeId, JSONObject().put("selected_item", id)))) }
    return choice(value, options, selected, v.controllable)
}

private fun sleepChoice(s: MenuSlider, current: Map<Int, NodeValue>): TvChoice? {
    val v = current[s.nodeId] ?: return null
    if (!v.available) return null
    val minutes = SLEEP_MINUTES.filter { it in s.min..s.max && (it - s.min) % s.step == 0 }
    if (minutes.size < 2) return null
    val options = minutes.map { TvOption(sleepLabel(it), listOf(menuUpdate(s.nodeId, JSONObject().put("value", it)))) }
    return choice(v.number?.let(::sleepLabel) ?: "", options, minutes.indexOf(v.number), v.controllable)
}

/**
 * Off, then one option per Ambilight style group (Follow video, Follow audio, Lounge light, ...), whatever this TV's
 * menu has. A group keeps the style you last chose inside it (its current enum), and choosing the group selects
 * that enum in the menu, as picking it in the TV's own menu does. Off goes through ambilight/power, plus an OFF style
 * because some Android firmwares take the power call without acting on it;
 * choosing a group turns the power back on first. [powerOff]: ambilight/power says Off, whatever the menu's style.
 */
private fun ambilightChoice(a: AmbilightMenu, current: Map<Int, NodeValue>, powerOff: Boolean): TvChoice? {
    val style = current[a.styleNodeId] ?: return null
    if (!style.available) return null
    val off = TvOption(
        "Off",
        listOf(
            TvWrite("ambilight/power", """{"power":"Off"}"""),
            TvWrite("ambilight/currentconfiguration", """{"styleName":"OFF","isExpert":false}"""),
        ),
    )
    val groups = a.groups.map { g ->
        val id = current[g.nodeId]?.selected?.takeIf { s -> g.enums.any { it.id == s } } ?: g.enums.first().id
        TvOption(
            ambilightGroupLabel(g.context),
            listOf(TvWrite("ambilight/power", """{"power":"On"}"""), menuUpdate(g.nodeId, JSONObject().put("selected_item", id))),
        )
    }
    val active = style.activeNode
    val selected = when {
        powerOff -> 0
        active == null -> -1
        active == a.offNodeId -> 0
        else -> a.groups.indexOfFirst { it.nodeId == active }.let { if (it < 0) -1 else it + 1 }
    }
    val options = listOf(off) + groups
    return choice(options.getOrNull(selected)?.label ?: "", options, selected, style.controllable)
}

/** Answer of GET ambilight/power: `{"power":"Off"}`. */
internal fun isPowerOff(json: JSONObject): Boolean = json.optString("power").equals("Off", ignoreCase = true)

internal fun ambilightGroupLabel(context: String): String = when (context) {
    "ambilight_follow_video" -> "Follow video"
    "ambilight_follow_audio" -> "Follow audio"
    "ambilight_lounge_light", "ambilight_follow_color", "ambilight_follow_colour" -> "Lounge light"
    else -> context.removePrefix("ambilight_").replace('_', ' ').replaceFirstChar { it.uppercase() }
}

/** POST menuitems/settings/update with one node's new [data]. */
private fun menuUpdate(nodeId: Int, data: JSONObject) = TvWrite(
    "menuitems/settings/update",
    JSONObject().put("values", JSONArray().put(JSONObject().put("value", JSONObject().put("Nodeid", nodeId).put("data", data)))).toString(),
)

/* ---------- Names ---------- */

/** The string ids whose words the rows show. */
internal fun namesNeeded(menu: TvMenu, current: Map<Int, NodeValue>): Set<String> =
    listOfNotNull(menu.picture, menu.sound).flatMap { n -> n.enums.map { it.stringId } + current[n.nodeId]?.enums.orEmpty().map { it.stringId } }
        .filter { it.isNotEmpty() }.toSet()

/** Body of POST strings: the TV translates its string ids into [locale]'s language. */
internal fun stringsRequest(ids: List<String>, locale: Locale): String = JSONObject()
    .put("strings", JSONArray(ids.map { JSONObject().put("string_id", it) }))
    .put("locale", JSONObject().put("language", locale.language).put("country", locale.country).put("variant", ""))
    .toString()

internal fun parseStrings(json: JSONObject): Map<String, String> {
    val a = json.optJSONArray("translations") ?: return emptyMap()
    return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
        .mapNotNull { t -> t.optString("string_translation").takeIf { it.isNotBlank() && !t.isNull("string_translation") }?.let { t.optString("string_id") to it } }
        .toMap()
}

private val ACRONYMS = setOf("AI", "HDR", "ISF", "TV", "PC", "HDMI", "ARC", "EARC", "PCM", "DTS", "SPDIF", "USB")

/** `org.droidtv.ui.strings.R.string.MAIN_HDR_VIVID` → "HDR vivid", for when the TV doesn't name it. Other text as it is. */
internal fun readableName(stringId: String): String {
    if (!stringId.contains(".R.string.")) return stringId
    val words = stringId.substringAfterLast('.').split('_').filter { it.isNotEmpty() }
        .dropWhile { it == "MAIN" || it == "MISC" }
        .filterNot { Regex("2K\\d\\d").matches(it) }
    return words.mapIndexed { i, w ->
        when {
            w in ACRONYMS -> w
            i == 0 -> w.lowercase().replaceFirstChar { it.uppercase() }
            else -> w.lowercase()
        }
    }.joinToString(" ")
}

/* ---------- Wi-Fi ---------- */

/**
 * The Wi-Fi row's value: the network's name; "Connected" when the name can't be read (Android only gives it to apps
 * with precise location, granted by `install.sh`, and location on); "Ethernet" on a cable; else "Not connected".
 */
fun networkName(context: Context): String {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return ""
    val caps = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull() ?: return "Not connected"
    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return "Ethernet"
    if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "Connected"
    val located = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    @Suppress("DEPRECATION") // the TV is API 30; the replacement needs a network callback for the same answer
    val ssid = if (!located) null else runCatching { context.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid }.getOrNull()
    return wifiName(ssid)
}

/** `"Home_5G"` (quoted, as Android gives it) → Home_5G; unknown → "Connected". */
internal fun wifiName(ssid: String?): String {
    val s = ssid?.removeSurrounding("\"")?.trim()
    return if (s.isNullOrEmpty() || s == WifiManager.UNKNOWN_SSID || s == "<unknown ssid>") "Connected" else s
}
