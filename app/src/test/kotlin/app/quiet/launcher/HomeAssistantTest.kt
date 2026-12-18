package app.quiet.launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.quiet.launcher.controls.describe
import app.quiet.launcher.data.AREAS_TEMPLATE
import app.quiet.launcher.data.HA_KEEP_MS
import app.quiet.launcher.data.HA_POLL_MS
import app.quiet.launcher.data.HaApi
import app.quiet.launcher.data.HaAreas
import app.quiet.launcher.data.HaHttp
import app.quiet.launcher.data.HaHttpException
import app.quiet.launcher.data.HomeAssistant
import app.quiet.launcher.data.LivingRoom
import app.quiet.launcher.data.Room
import app.quiet.launcher.data.haDegrees
import app.quiet.launcher.data.parseAreas
import app.quiet.launcher.data.parseStates
import app.quiet.launcher.data.pickRoom
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.net.InetSocketAddress

/** Living room from Home Assistant (DESIGN §6.2 item 3, §10), against /api/states and template answers in HA's format. */
@RunWith(RobolectricTestRunner::class)
class HomeAssistantTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val statesJson = resource("ha/states.json")
    private val areasJson = resource("ha/areas.json")
    private val states = parseStates(statesJson)
    private val areas = parseAreas(areasJson)

    private fun resource(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()
    private fun config(text: String) = ConfigProvider.store(context, "$text\n#push 1")
    private fun names(room: Room) = room.entities.map { it.name }

    @Test fun parsesStates() {
        assertEquals(21, states.size)
        val left = states.first { it.id == "light.tv_left" }
        assertEquals("TV left", left.name)
        assertTrue(left.isOn && left.dimmable)
        assertEquals(0.4f, left.level, 0.001f)
        val right = states.first { it.id == "light.tv_right" }
        assertTrue(right.dimmable)            // off: no brightness, but its colour modes can dim
        assertEquals(0f, right.level)
        assertFalse(states.first { it.id == "light.bedroom_lamp" }.dimmable) // "onoff" only: a toggle
        val heater = states.first { it.id == "climate.living_room_heater" }
        assertEquals(21.0, heater.target!!, 0.0)
        assertEquals(20.6, heater.current!!, 0.0)
        assertEquals(0.5, heater.step, 0.0)
        assertEquals(7.0, heater.min!!, 0.0)
        assertEquals("temperature", states.first { it.id == "sensor.living_room_temperature" }.deviceClass)
    }

    @Test fun theLivingRoomAreaWithoutSetupSwitches() {
        val room = pickRoom(states, emptyList(), null, areas)
        assertEquals(
            listOf("65OLED907/12 Ambilight", "TV left", "TV right", "Desk lamp", "Heater", "All off", "Evening", "Movie night"),
            names(room),
        )
        assertEquals(21.3, room.insideC!!, 0.0) // the area's temperature sensor, not the outdoor one
        assertEquals("Lights, switches, heating and scenes · 21° inside", describe(room))
    }

    @Test fun noAreaMeansTheWholeHouse() {
        val room = pickRoom(states, emptyList(), null, HaAreas())
        assertEquals(
            listOf(
                "65OLED907/12 Ambilight", "Bedroom Lamp", "TV left", "TV right", // not the unavailable hallway
                "Living Room Desk lamp",                                        // not WLED's or the washer's setup switches
                "Living Room Heater", "All off", "Evening", "Movie night",
            ),
            names(room),
        )
        assertEquals(20.6, room.insideC!!, 0.0) // no area to pick a sensor from: the thermostat's reading
    }

    @Test fun anAreaWithNothingToControlIsTheWholeHouseToo() {
        val room = pickRoom(states, emptyList(), "kitchen", areas)
        assertEquals(9, room.entities.size)
    }

    @Test fun areaFromConfigIgnoresCaseAccentsAndSpaces() {
        val salon = HaAreas(mapOf("Pokój dzienny" to listOf("light.tv_left", "sensor.outdoor_temperature")))
        assertEquals(listOf("TV left"), names(pickRoom(states, emptyList(), "pokoj dzienny", salon)))
        // ...and is recognised as the living room by name even without HA_AREA.
        assertEquals(listOf("TV left"), names(pickRoom(states, emptyList(), null, salon)))
        assertEquals(0.4, pickRoom(states, emptyList(), null, salon).insideC!!, 0.0)
    }

    @Test fun anExplicitListIsShownAsListed() {
        val listed = listOf(
            "light.tv_right", "sensor.living_room_temperature", "scene.evening", "light.tv_left",
            "switch.tv_left_nightlight", "light.nope", "light.hallway", "light.tv_left",
        )
        val room = pickRoom(states, listed, "Bedroom", areas)
        assertEquals(listOf("TV right", "Evening", "TV left", "TV left Nightlight"), names(room)) // scenes go to the pills
        assertEquals(21.3, room.insideC!!, 0.0)
    }

    @Test fun sublineSaysWhatsThere() {
        assertEquals("Lights, heating and scenes · 21° inside", describe(Fixtures.room))
        assertEquals("Nothing to control here", describe(Room(emptyList())))
        assertEquals("Heating · −2° inside", describe(Room(states.filter { it.domain == "climate" }, -1.6)))
    }

    @Test fun degrees() {
        assertEquals("21°", haDegrees(21.0))
        assertEquals("21.5°", haDegrees(21.5))
        assertEquals("−1°", haDegrees(-1.0))
    }

    @Test fun areasTemplateAnswer() {
        assertEquals(listOf("Kitchen", "Living Room", "Bedroom"), areas.byName.keys.toList())
        assertEquals(setOf("switch.tv_left_sync_receive"), areas.hidden)
        assertTrue("area_entities" in AREAS_TEMPLATE && "is_hidden_entity" in AREAS_TEMPLATE)
    }

    /* ---------- The HTTP client, against a local server ---------- */

    private val servers = mutableListOf<HttpServer>()
    private data class Seen(val method: String, val path: String, val auth: String?, val body: String)

    private fun serve(code: Int = 200, answer: String = "[]", location: String? = null): Pair<String, MutableList<Seen>> {
        val seen = mutableListOf<Seen>()
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { x ->
            seen += Seen(x.requestMethod, x.requestURI.path, x.requestHeaders.getFirst("Authorization"), x.requestBody.readBytes().decodeToString())
            location?.let { x.responseHeaders.add("Location", it) }
            val bytes = answer.toByteArray()
            x.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) x.responseBody.use { it.write(bytes) }
            x.close()
        }
        s.start()
        servers += s
        return "http://127.0.0.1:${s.address.port}" to seen
    }

    @After fun stop() = servers.forEach { it.stop(0) }

    @Test fun clientSendsTheTokenToHaOnly() {
        val (url, seen) = serve(answer = statesJson)
        val api = HaHttp(url, "t0k")
        assertEquals(statesJson, api.states())
        api.call("light", "turn_on", JSONObject().put("entity_id", "light.tv_left").put("brightness_pct", 50))
        api.template("{{ 1 }}")
        assertEquals(listOf("GET /api/states", "POST /api/services/light/turn_on", "POST /api/template"), seen.map { "${it.method} ${it.path}" })
        assertTrue(seen.all { it.auth == "Bearer t0k" })
        assertEquals(JSONObject("""{"entity_id":"light.tv_left","brightness_pct":50}""").toString(), JSONObject(seen[1].body).toString())
        assertEquals("{{ 1 }}", JSONObject(seen[2].body).getString("template"))
    }

    @Test fun clientFailsOnErrorsAndDoesNotFollowRedirects() {
        val (bad) = serve(code = 401)
        assertEquals(401, assertThrows(HaHttpException::class.java) { HaHttp(bad, "t").states() }.code)
        val (elsewhere, other) = serve()
        val (moved) = serve(code = 302, answer = "", location = "$elsewhere/api/states")
        assertThrows(IOException::class.java) { HaHttp(moved, "t").states() }
        assertTrue(other.isEmpty())
    }

    @Test fun configNeedsUrlAndToken() {
        config("HA_URL=http://192.168.1.2:8123")
        assertNull(HaHttp.fromConfig(context))
        config("HA_TOKEN=t")
        assertNull(HaHttp.fromConfig(context))
        config("HA_URL=ftp://192.168.1.2\nHA_TOKEN=t")
        assertNull(HaHttp.fromConfig(context))
        config("HA_URL=http://192.168.1.2:8123/\nHA_TOKEN=t")
        assertTrue(HaHttp.fromConfig(context) != null)
    }

    /* ---------- Polling, optimistic changes, "can't reach" ---------- */

    private class FakeHa(var states: String, var areas: String?) : HaApi {
        val calls = mutableListOf<String>()
        var gets = 0
        var templates = 0
        var down = false
        var refuse = false
        var templateCode = 403
        /** Runs once, while the next call is out: keys pressed before HA answers. */
        var whileCalling: (() -> Unit)? = null
        override fun states(): String { gets++; if (down) throw IOException("down"); return states }
        override fun template(template: String): String { templates++; return areas ?: throw HaHttpException(templateCode) }
        override fun call(domain: String, service: String, data: JSONObject) {
            if (down || refuse) throw HaHttpException(400)
            calls += "$domain.$service $data"
            whileCalling?.also { whileCalling = null }?.invoke()
        }
    }

    private fun TestScope.ha(fake: HaApi?): Pair<HomeAssistant, MutableStateFlow<LivingRoom>> {
        val into = MutableStateFlow<LivingRoom>(LivingRoom.Loading)
        val ha = HomeAssistant(context, this, into)
        ha.connect = { fake }
        ha.io = StandardTestDispatcher(testScheduler)
        ha.clock = { testScheduler.currentTime }
        return ha to into
    }

    private val LivingRoom.names get() = (this as LivingRoom.Ready).room.entities.map { it.name }

    @Test fun noConfigCantReach() = runTest {
        val (ha, room) = ha(null)
        ha.refresh()
        assertEquals(LivingRoom.Unreachable, room.value)
    }

    @Test fun pollsOnlyWhileShown() = runTest {
        val fake = FakeHa(statesJson, areasJson)
        val (ha, room) = ha(fake)
        val shown = MutableStateFlow(false)
        val poll = launch { ha.pollWhile(shown) }
        advanceTimeBy(60_000); runCurrent()
        assertEquals(0, fake.gets)
        shown.value = true; runCurrent()
        assertEquals(1, fake.gets)
        assertEquals("Desk lamp", room.value.names[3])
        advanceTimeBy(HA_POLL_MS); runCurrent()
        assertEquals(2, fake.gets)
        assertEquals(1, fake.templates) // areas once per opening
        shown.value = false; runCurrent()
        advanceTimeBy(10 * HA_POLL_MS); runCurrent()
        assertEquals(2, fake.gets)
        shown.value = true; runCurrent()
        assertEquals(3, fake.gets)
        assertEquals(2, fake.templates)
        poll.cancel()
    }

    @Test fun withoutTemplatesItFallsBackToDomains() = runTest {
        val fake = FakeHa(statesJson, areas = null) // e.g. a non-admin token: 403
        val (ha, room) = ha(fake)
        val shown = MutableStateFlow(true)
        val poll = launch { ha.pollWhile(shown) }
        runCurrent()
        assertEquals("Bedroom Lamp", room.value.names[1])
        advanceTimeBy(HA_POLL_MS); runCurrent()
        assertEquals(1, fake.templates) // not asked again every 10 s
        poll.cancel()
    }

    @Test fun aBlipKeepsTheRowsThenItCantReach() = runTest {
        val fake = FakeHa(statesJson, areasJson)
        val (ha, room) = ha(fake)
        ha.refresh()
        fake.down = true
        advanceTimeBy(HA_POLL_MS)
        ha.refresh()
        assertTrue(room.value is LivingRoom.Ready)
        advanceTimeBy(HA_KEEP_MS)
        ha.refresh()
        assertEquals(LivingRoom.Unreachable, room.value)
        fake.down = false
        ha.refresh()
        assertTrue(room.value is LivingRoom.Ready)
    }

    @Test fun changesShowAtOnceThenTheRealState() = runTest {
        val fake = FakeHa(statesJson, areasJson)
        val (ha, room) = ha(fake)
        ha.refresh()
        val left = (room.value as LivingRoom.Ready).room.entities.first { it.id == "light.tv_left" }
        ha.setBrightness(left, 0.5f)
        assertEquals(0.5f, (room.value as LivingRoom.Ready).room.entities.first { it.id == "light.tv_left" }.level, 0.003f)
        // A poll that answers while the change is on its way doesn't undo it.
        ha.refresh()
        assertEquals(0.5f, (room.value as LivingRoom.Ready).room.entities.first { it.id == "light.tv_left" }.level, 0.003f)
        // HA did it; the refresh after the call shows HA's state.
        fake.states = statesJson.replace("\"brightness\": 102", "\"brightness\": 128")
        advanceUntilIdle()
        assertEquals(listOf("""light.turn_on {"entity_id":"light.tv_left","brightness_pct":50}"""), fake.calls)
        assertEquals(128 / 255f, (room.value as LivingRoom.Ready).room.entities.first { it.id == "light.tv_left" }.level, 0.001f)
    }

    @Test fun servicesForEachRow() = runTest {
        val fake = FakeHa(statesJson, areasJson)
        val (ha, room) = ha(fake)
        ha.refresh()
        val e = (room.value as LivingRoom.Ready).room.entities.associateBy { it.id }
        ha.setBrightness(e.getValue("light.tv_left"), 0f)
        ha.setOn(e.getValue("switch.desk_lamp"), false)
        ha.step(e.getValue("climate.living_room_heater"), +1)
        ha.step(e.getValue("climate.living_room_heater").copy(target = 30.0), +1) // at max_temp: nothing to send
        ha.activate(e.getValue("scene.movie_night"))
        advanceUntilIdle()
        assertEquals(
            listOf(
                """light.turn_off {"entity_id":"light.tv_left"}""",
                """switch.turn_off {"entity_id":"switch.desk_lamp"}""",
                """climate.set_temperature {"entity_id":"climate.living_room_heater","temperature":21.5}""",
                """scene.turn_on {"entity_id":"scene.movie_night"}""",
            ),
            fake.calls,
        )
    }

    @Test fun holdingAKeySendsTheLatestValueOnly() = runTest {
        val fake = FakeHa(statesJson, areasJson)
        val (ha, room) = ha(fake)
        ha.refresh()
        fun left() = (room.value as LivingRoom.Ready).room.entities.first { it.id == "light.tv_left" }
        repeat(8) { ha.setBrightness(left(), left().level + 0.1f) } // 40% → 100%, and two more at the top
        assertEquals(1f, left().level, 0.0f)
        advanceUntilIdle()
        assertEquals(listOf("""light.turn_on {"entity_id":"light.tv_left","brightness_pct":100}"""), fake.calls)
        fake.calls.clear()
        fake.states = statesJson.replace("\"brightness\": 102", "\"brightness\": 255")
        ha.refresh()
        ha.setBrightness(left(), 1.1f) // already at 100%: nothing to send
        advanceUntilIdle()
        assertTrue(fake.calls.isEmpty())
    }

    @Test fun changesWhileACallIsOutGoInOrder() = runTest {
        val fake = FakeHa(statesJson, areasJson)
        val (ha, room) = ha(fake)
        ha.refresh()
        fun e(id: String) = (room.value as LivingRoom.Ready).room.entities.first { it.id == id }
        fake.whileCalling = {
            ha.setBrightness(e("light.tv_left"), 0.6f)
            ha.setBrightness(e("light.tv_left"), 0.7f)  // replaces 60%: same light, nothing in between
            ha.activate(e("scene.movie_night"))
            ha.setBrightness(e("light.tv_left"), 0.8f)  // after the scene, so it goes after it
        }
        ha.setBrightness(e("light.tv_left"), 0.5f)
        advanceUntilIdle()
        assertEquals(
            listOf(
                """light.turn_on {"entity_id":"light.tv_left","brightness_pct":50}""",
                """light.turn_on {"entity_id":"light.tv_left","brightness_pct":70}""",
                """scene.turn_on {"entity_id":"scene.movie_night"}""",
                """light.turn_on {"entity_id":"light.tv_left","brightness_pct":80}""",
            ),
            fake.calls,
        )
    }

    @Test fun areasAreReadAtMostOnceAMinute() = runTest {
        val fake = FakeHa(statesJson, areasJson)
        val (ha, _) = ha(fake)
        val shown = MutableStateFlow(true)
        val poll = launch { ha.pollWhile(shown) }
        runCurrent()
        shown.value = false; runCurrent()
        advanceTimeBy(20_000)
        shown.value = true; runCurrent()  // reopened 20 s later: the areas it has are fine
        assertEquals(2, fake.gets)
        assertEquals(1, fake.templates)
        poll.cancel()
    }

    @Test fun aStrugglingTemplateIsAskedAgain() = runTest {
        val fake = FakeHa(statesJson, areas = null).apply { templateCode = 503 }
        val (ha, room) = ha(fake)
        ha.refresh()
        assertEquals(LivingRoom.Unreachable, room.value) // not "the whole house" for a moment
        fake.areas = areasJson
        ha.refresh()
        assertEquals("Desk lamp", room.value.names[3])
        assertEquals(2, fake.templates)
    }

    @Test fun heatingStepsOnItsGridAndNotWithoutATarget() = runTest {
        val fake = FakeHa(statesJson, areasJson)
        val (ha, room) = ha(fake)
        ha.refresh()
        val heater = (room.value as LivingRoom.Ready).room.entities.first { it.id == "climate.living_room_heater" }
        ha.step(heater.copy(id = "climate.a", target = 20.8), +1)            // to the next 0.5° that way
        ha.step(heater.copy(id = "climate.b", target = 20.8), -1)
        ha.step(heater.copy(id = "climate.c", target = 22.0, step = 1.0), -1)  // its own step
        ha.step(heater.copy(id = "climate.d", target = 20.25, step = 0.25), +1)
        ha.step(heater.copy(id = "climate.e", target = null, state = "off"), +1)
        advanceUntilIdle()
        assertEquals(
            listOf(
                """climate.set_temperature {"entity_id":"climate.a","temperature":21}""",
                """climate.set_temperature {"entity_id":"climate.b","temperature":20.5}""",
                """climate.set_temperature {"entity_id":"climate.c","temperature":21}""",
                """climate.set_temperature {"entity_id":"climate.d","temperature":20.5}""",
            ),
            fake.calls,
        )
    }

    @Test fun aChangeWhileHaIsDownSaysCantReach() = runTest {
        val fake = FakeHa(statesJson, areasJson)
        val (ha, room) = ha(fake)
        ha.refresh()
        val lamp = (room.value as LivingRoom.Ready).room.entities.first { it.id == "switch.desk_lamp" }
        fake.down = true
        ha.setOn(lamp, false)                    // shown off at once...
        advanceUntilIdle()                       // ...but HA never took it, and can't be asked what's true
        assertEquals(LivingRoom.Unreachable, room.value)
    }

    @Test fun aFailedChangeIsPutBack() = runTest {
        val fake = FakeHa(statesJson, areasJson)
        val (ha, room) = ha(fake)
        ha.refresh()
        val lamp = (room.value as LivingRoom.Ready).room.entities.first { it.id == "switch.desk_lamp" }
        fake.refuse = true
        ha.setOn(lamp, false)
        assertFalse((room.value as LivingRoom.Ready).room.entities.first { it.id == "switch.desk_lamp" }.isOn)
        advanceUntilIdle()
        assertTrue(fake.calls.isEmpty())
        assertTrue((room.value as LivingRoom.Ready).room.entities.first { it.id == "switch.desk_lamp" }.isOn)
    }
}
