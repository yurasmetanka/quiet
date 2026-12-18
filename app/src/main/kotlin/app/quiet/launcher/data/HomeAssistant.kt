package app.quiet.launcher.data

import android.content.Context
import android.os.SystemClock
import app.quiet.launcher.ConfigProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.text.Normalizer
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/*
 * Controls › Living room from your Home Assistant (DESIGN §6.2 item 3, §10), over its REST API with a
 * long-lived token. Config (ha.env, pushed by install.sh, read with ConfigProvider.secret each time):
 *   HA_URL       e.g. http://192.168.1.2:8123
 *   HA_TOKEN     long-lived access token (HA → Profile → Security)
 *   HA_ENTITIES  optional: only these lights, switches, climate, scenes (and a temperature sensor), in this order
 *   HA_AREA      optional: the HA area to show, instead of one named like "Living room"
 */

/** Polled this often, only while Controls › Living room is on screen and the launcher is in front. */
const val HA_POLL_MS = 10_000L

/** A refresh that fails within this long of the last good one keeps the rows (a blip); later ones show "can't reach". */
const val HA_KEEP_MS = 25_000L

/** One Home Assistant entity: the parts of /api/states that Living room uses. */
data class HaEntity(
    val id: String,
    val name: String,
    val state: String,
    /** Lights: 0..255 while on. */
    val brightness: Int? = null,
    /** Lights: can dim (a slider), or only on/off (a toggle). */
    val dimmable: Boolean = false,
    /** Climate: target temperature, room temperature, step and limits. */
    val target: Double? = null,
    val current: Double? = null,
    val step: Double = 0.5,
    val min: Double? = null,
    val max: Double? = null,
    /** Sensors: e.g. "temperature". */
    val deviceClass: String? = null,
) {
    val domain get() = id.substringBefore('.')
    val isOn get() = state == "on"
    /** Slider position, 0..1: 0 while off. */
    val level get() = if (!isOn) 0f else (brightness ?: 255).coerceIn(0, 255) / 255f
    /** Brightness as shown: at least 1% while on. */
    val percent get() = if (!isOn) 0 else maxOf(1, (level * 100).roundToInt())
}

/** What the Living room category shows: rows in display order, and the indoor temperature for the sub-line. */
data class Room(val entities: List<HaEntity>, val insideC: Double? = null)

sealed interface LivingRoom {
    /** Not asked yet: title only. */
    data object Loading : LivingRoom
    /** No config, or Home Assistant doesn't answer: "Can't reach the living room right now" (DESIGN §10). */
    data object Unreachable : LivingRoom
    data class Ready(val room: Room) : LivingRoom
}

/** HA areas by name with their entity ids, and the entities you hid in HA. Empty when templates aren't allowed. */
data class HaAreas(val byName: Map<String, List<String>> = emptyMap(), val hidden: Set<String> = emptySet())

/** The Home Assistant REST calls Quiet makes. Blocking; call off the main thread. */
interface HaApi {
    /** GET /api/states */
    fun states(): String
    /** POST /api/template: the rendered text. */
    fun template(template: String): String
    /** POST /api/services/<domain>/<service> */
    fun call(domain: String, service: String, data: JSONObject)
}

/** Home Assistant answered, with an error status (e.g. 401 bad token, 403 template needs an admin). */
class HaHttpException(val code: Int) : IOException("Home Assistant answered HTTP $code")

/** [HaApi] over HttpURLConnection. Never logs, shows or forwards the token. */
class HaHttp(private val base: String, private val token: String) : HaApi {
    override fun states() = request("GET", "/api/states", null)
    override fun template(template: String) = request("POST", "/api/template", JSONObject().put("template", template))
    override fun call(domain: String, service: String, data: JSONObject) {
        request("POST", "/api/services/$domain/$service", data)
    }

    private fun request(method: String, path: String, body: JSONObject?): String {
        val c = URI(base + path).toURL().openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 5_000
            c.readTimeout = 10_000
            c.instanceFollowRedirects = false // the token goes to HA_URL and nowhere else
            c.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            if (code !in 200..299) throw HaHttpException(code)
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    companion object {
        /** From your ha.env: null when HA_URL or HA_TOKEN is missing, or the URL isn't http(s). */
        fun fromConfig(context: Context): HaHttp? {
            val url = ConfigProvider.secret(context, "HA_URL")?.trim()?.trimEnd('/') ?: return null
            val token = ConfigProvider.secret(context, "HA_TOKEN")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            if (!url.startsWith("http://") && !url.startsWith("https://")) return null
            return HaHttp(url, token)
        }
    }
}

/**
 * Keeps [into] in step with Home Assistant while Living room is on screen, and sends what you changes:
 * optimistic (the row moves at once), then a refresh shows what really happened.
 *
 * Everything but the HTTP itself runs on [scope]'s thread (main), so the counters need no locking.
 */
class HomeAssistant(
    private val context: Context,
    private val scope: CoroutineScope,
    private val into: MutableStateFlow<LivingRoom>,
) {
    internal var connect: () -> HaApi? = { HaHttp.fromConfig(context) }
    internal var io: CoroutineDispatcher = Dispatchers.IO
    /** Monotonic: a wall-clock jump mustn't keep stale rows. */
    internal var clock: () -> Long = SystemClock::elapsedRealtime

    private val lock = Mutex()
    /** HA's areas, re-read when Living room opens if they're older than [AREAS_MS]. */
    private var areas: HaAreas? = null
    private var areasAt = 0L
    /** Senders not done yet, and a count of optimistic changes: a refresh started before either is stale. */
    private var sending = 0
    private var edits = 0
    /** When HA last answered; null after a change it didn't take (the rows may show what isn't there). */
    private var lastOk: Long? = null
    /**
     * Changes not sent yet, oldest first, one sender each. A change to the same device as the newest one replaces it
     * (holding ← → sends the latest value, not every step); anything else waits its turn, so HA gets them in order.
     */
    private val queued = ArrayDeque<Pending>()
    private class Pending(val id: String, var service: String, var body: JSONObject)

    /** Refreshes every [HA_POLL_MS] while [shown] is true; runs until cancelled. */
    suspend fun pollWhile(shown: Flow<Boolean>) {
        shown.distinctUntilChanged().collectLatest { on ->
            if (!on) return@collectLatest
            if (clock() - areasAt > AREAS_MS) areas = null
            while (true) {
                refresh()
                delay(HA_POLL_MS)
            }
        }
    }

    suspend fun refresh() {
        val api = connect() ?: run { into.value = LivingRoom.Unreachable; return }
        val entities = ConfigProvider.secret(context, "HA_ENTITIES")?.split(',', ' ', '\t')?.filter { it.isNotBlank() }
        val area = ConfigProvider.secret(context, "HA_AREA")
        val known = areas
        val seen = edits
        val loaded = try {
            lock.withLock { withContext(io) { load(api, known, entities.orEmpty(), area) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (sending > 0 || edits != seen) return // one of ours is on its way; the refresh after it shows the result
        if (loaded != null) {
            if (loaded.second !== known) { areas = loaded.second; areasAt = clock() }
            lastOk = clock()
            into.value = LivingRoom.Ready(loaded.first)
        } else {
            val ok = lastOk
            if (into.value !is LivingRoom.Ready || ok == null || clock() - ok > HA_KEEP_MS) into.value = LivingRoom.Unreachable
        }
    }

    private fun load(api: HaApi, known: HaAreas?, entities: List<String>, area: String?): Pair<Room, HaAreas?> {
        val states = parseStates(api.states())
        val a = if (known != null || entities.isNotEmpty()) known else try {
            parseAreas(api.template(AREAS_TEMPLATE))
        } catch (e: HaHttpException) {
            if (e.code !in 400..499) throw e // HA is struggling: try again next time
            HaAreas() // templates need an admin's token (401), or a newer HA: fall back to the domains
        } catch (e: JSONException) {
            HaAreas()
        }
        return pickRoom(states, entities, area, a ?: HaAreas()) to a
    }

    /** Slider: 0 turns the light off. Nothing is sent when the value doesn't change (at 0 or 100%). */
    fun setBrightness(e: HaEntity, level: Float) {
        val pct = (level * 100).roundToInt().coerceIn(0, 100)
        if (pct == e.percent && (pct > 0 || !e.isOn)) return
        if (pct == 0) send(e.copy(state = "off", brightness = null), "light", "turn_off", e.id)
        else send(e.copy(state = "on", brightness = (pct * 255 / 100f).roundToInt()), "light", "turn_on", e.id) {
            put("brightness_pct", pct)
        }
    }

    /** Toggle (switches, on/off lights), and OK on a light's slider. */
    fun setOn(e: HaEntity, on: Boolean) =
        send(e.copy(state = if (on) "on" else "off"), e.domain, if (on) "turn_on" else "turn_off", e.id)

    /**
     * Stepper: one step of the thermostat's own (0.5° unless HA says otherwise), on its grid and within its limits.
     * A thermostat with no single target (off, or heating and cooling to a range) isn't stepped.
     */
    fun step(e: HaEntity, dir: Int) {
        val from = e.target ?: return
        val k = from / e.step // the next grid point that way: 20.8 → 21.0 or 20.5
        val n = if (dir > 0) floor(k + 1e-9) + 1 else ceil(k - 1e-9) - 1
        val to = (Math.round(n * e.step * 100) / 100.0)
            .coerceAtLeast(e.min ?: Double.NEGATIVE_INFINITY).coerceAtMost(e.max ?: Double.POSITIVE_INFINITY)
        if (to == from) return
        send(e.copy(target = to), "climate", "set_temperature", e.id) { put("temperature", to) }
    }

    fun activate(scene: HaEntity) = send(null, "scene", "turn_on", scene.id)

    private fun send(changed: HaEntity?, domain: String, service: String, id: String, data: JSONObject.() -> Unit = {}) {
        val now = into.value
        if (changed != null && now is LivingRoom.Ready) {
            into.value = LivingRoom.Ready(now.room.copy(entities = now.room.entities.map { if (it.id == id) changed else it }))
            edits++
        }
        val service = "$domain/$service"
        val body = JSONObject().put("entity_id", id).apply(data)
        val newest = queued.lastOrNull()
        if (newest?.id == id) { newest.service = service; newest.body = body; return } // its sender sends this instead
        queued.addLast(Pending(id, service, body))
        sending++
        // [scope] is the app's and is never cancelled, so every queued change has a sender that takes it.
        scope.launch {
            try {
                lock.withLock {
                    val p = queued.removeFirstOrNull() ?: return@withLock
                    val api = connect() ?: throw IOException("no config")
                    withContext(io) { api.call(p.service.substringBefore('/'), p.service.substringAfter('/'), p.body) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastOk = null // not taken: if HA can't be asked either, say so rather than show the change
            } finally {
                sending--
            }
            if (sending == 0) refresh()
        }
    }

    private companion object {
        const val AREAS_MS = 60_000L
    }
}

/** Every area's name and entities, and the hidden entities, as JSON. Needs an admin's token (else HTTP 401). */
internal const val AREAS_TEMPLATE =
    """{"areas": [{% for a in areas() %}{"name": {{ area_name(a) | to_json }}, "entities": {{ area_entities(a) | to_json }}}""" +
        """{% if not loop.last %},{% endif %}{% endfor %}], "hidden": {{ states | map(attribute="entity_id") """ +
        """| select("is_hidden_entity") | list | to_json }}}"""

internal fun parseAreas(json: String): HaAreas {
    val o = JSONObject(json)
    val list = o.getJSONArray("areas")
    val byName = LinkedHashMap<String, List<String>>()
    for (i in 0 until list.length()) {
        val a = list.getJSONObject(i)
        byName[a.getString("name")] = a.getJSONArray("entities").strings()
    }
    return HaAreas(byName, o.optJSONArray("hidden")?.strings()?.toSet().orEmpty())
}

internal fun parseStates(json: String): List<HaEntity> {
    val list = JSONArray(json)
    return (0 until list.length()).mapNotNull { list.optJSONObject(it)?.let(::parseEntity) }
}

internal fun parseEntity(o: JSONObject): HaEntity? {
    val id = o.optString("entity_id").takeIf { it.indexOf('.') > 0 } ?: return null
    val a = o.optJSONObject("attributes") ?: JSONObject()
    val modes = a.optJSONArray("supported_color_modes")?.strings()
    return HaEntity(
        id = id,
        name = a.optString("friendly_name").ifBlank { id.substringAfter('.').replace('_', ' ').replaceFirstChar { it.uppercase() } },
        state = o.optString("state"),
        brightness = a.num("brightness")?.roundToInt(),
        dimmable = if (modes != null) modes.any { it != "onoff" } else a.has("brightness"),
        target = a.num("temperature"),
        current = a.num("current_temperature"),
        step = a.num("target_temp_step")?.takeIf { it > 0 } ?: 0.5,
        min = a.num("min_temp"),
        max = a.num("max_temp"),
        deviceClass = a.optString("device_class").ifBlank { null },
    )
}

private val ROW_DOMAINS = listOf("light", "switch", "climate", "scene")

/** Area names that mean the living room, compared without case, accents, spaces or punctuation. */
private val LIVING_ROOM_NAMES = setOf("livingroom", "lounge", "salon", "pokojdzienny")

/**
 * Switches that set a device up rather than control the room. HA's REST API doesn't say which entities are
 * config/diagnostic, so it's by name: WLED's own (the strips behind the TV) and the usual suspects. HA_ENTITIES wins.
 */
private val SETUP_SWITCH = Regex("_(nightlight|sync_send|sync_receive|reverse)$|child_lock|status_led|indicator|auto_update|debug")

/**
 * Picks Living room's rows from [states]: the lights, switches, climate and scenes of [entities], in that order, if the
 * owner listed some; else those in the area named [areaName] (or like "Living room"); with no such area, or nothing to
 * control in it, those of the whole house. Hidden, unavailable and setup entities are left out unless listed; those
 * are sorted lights, switches, climate, scenes, then by name. (The Scenes row always comes last.)
 */
internal fun pickRoom(states: List<HaEntity>, entities: List<String>, areaName: String?, areas: HaAreas): Room {
    val byId = states.associateBy { it.id }
    if (entities.isNotEmpty()) {
        val listed = entities.distinct().mapNotNull { byId[it] }.filter { it.state != "unavailable" }
        val rows = listed.filter { it.domain in ROW_DOMAINS }
        return Room(rows, temperature(listed) ?: climateTemp(rows))
    }
    val wanted = areaName?.let(::normalize)?.takeIf { it.isNotEmpty() }
    val area = areas.byName.entries.firstOrNull { (name, _) -> normalize(name).let { if (wanted != null) it == wanted else it in LIVING_ROOM_NAMES } }
    fun usable(list: List<HaEntity>) = list.filter { it.id !in areas.hidden && it.state != "unavailable" }
    fun rowsOf(pool: List<HaEntity>) = ROW_DOMAINS.flatMap { d ->
        pool.filter { it.domain == d && !(d == "switch" && SETUP_SWITCH.containsMatchIn(it.id)) }
            .map { it.copy(name = withoutArea(it.name, area?.key)) }
            .sortedBy { it.name.lowercase() }
    }
    val inArea = area?.value?.mapNotNull { byId[it] }?.let(::usable)
    val rows = inArea?.let(::rowsOf)?.ifEmpty { null } ?: rowsOf(usable(states)) // an empty area: the whole house
    return Room(rows, inArea?.let(::temperature) ?: climateTemp(rows))
}

/** The first temperature sensor with a number. */
private fun temperature(entities: List<HaEntity>) =
    entities.firstOrNull { it.domain == "sensor" && it.deviceClass == "temperature" && it.state.toDoubleOrNull() != null }
        ?.state?.toDoubleOrNull()

private fun climateTemp(rows: List<HaEntity>) = rows.firstNotNullOfOrNull { if (it.domain == "climate") it.current else null }

/** "Living room Ceiling light" → "Ceiling light" under the Living room title. */
private fun withoutArea(name: String, area: String?): String {
    if (area == null || !name.startsWith("$area ", ignoreCase = true)) return name
    return name.substring(area.length + 1).trim().replaceFirstChar { it.uppercase() }.ifEmpty { name }
}

internal fun normalize(s: String) =
    Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase().filter { it.isLetterOrDigit() }

private fun JSONArray.strings() = (0 until length()).mapNotNull { optString(it).ifBlank { null } }

private fun JSONObject.num(key: String): Double? = if (isNull(key)) null else optDouble(key).takeIf { !it.isNaN() }

/** "21°", "21.5°", with a real minus sign below zero. */
fun haDegrees(c: Double): String {
    val r = Math.round(c * 10) / 10.0
    val s = if (r == Math.floor(r)) r.toLong().toString() else r.toString()
    return if (r < 0) "−${s.removePrefix("-")}°" else "$s°"
}
