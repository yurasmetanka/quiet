package app.quiet.launcher

import app.quiet.launcher.data.AmbilightGroup
import app.quiet.launcher.data.MenuSlider
import app.quiet.launcher.data.TvChoice
import app.quiet.launcher.data.TvSetting
import app.quiet.launcher.data.TvWrite
import app.quiet.launcher.data.ambilightGroupLabel
import app.quiet.launcher.data.currentRequest
import app.quiet.launcher.data.isPowerOff
import app.quiet.launcher.data.namesNeeded
import app.quiet.launcher.data.parseCurrent
import app.quiet.launcher.data.parseMenu
import app.quiet.launcher.data.parseStrings
import app.quiet.launcher.data.readableName
import app.quiet.launcher.data.stringsRequest
import app.quiet.launcher.data.tvChoices
import app.quiet.launcher.data.wifiName
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

/**
 * Sound & picture from the TV's settings menu (data/TvSettings.kt), against a menu recorded from a Philips
 * 65OLED855 (test resources, jointspace/README.md). Robolectric only for the platform's org.json.
 */
@RunWith(RobolectricTestRunner::class)
class TvSettingsTest {
    private val menu = parseMenu(fixture("menu-structure-65oled855.json"))

    private val picture = 2131230858
    private val sound = 2131230924
    private val sleep = 2131230855
    private val style = 2131230766
    private val off = 2131230767
    private val video = 2131230768
    private val audio = 2131230769
    private val lounge = 2131230770
    private val hdr = listOf(24, 13, 9, 20, 21, 10, 11, 12)

    private fun fixture(name: String) = JSONObject(javaClass.getResource("/jointspace/$name")!!.readText())

    /** An answer of POST menuitems/settings/current, in the shape Philips TVs answer with. */
    private fun current(vararg nodes: Pair<Int, JSONObject>, available: Boolean = true, controllable: Boolean = true) =
        JSONObject().put("version", 0).put(
            "values",
            JSONArray(nodes.map { (id, data) ->
                JSONObject().put("value", JSONObject().put("Nodeid", id).put("Controllable", controllable).put("Available", available).put("string_id", "x").put("data", data))
            }),
        )

    private fun selected(id: Int) = JSONObject().put("selected_item", id)
    private fun enums(vararg e: Pair<Int, Boolean>, ids: (Int) -> String = { "" }) =
        JSONArray(e.map { (id, ok) -> JSONObject().put("enum_id", id).put("string_id", ids(id)).put("available", ok) })

    private fun choices(answer: JSONObject, names: Map<String, String> = emptyMap()) =
        tvChoices(menu, parseCurrent(answer)) { names[it] ?: readableName(it) }

    private fun update(node: Int, data: String) =
        TvWrite("menuitems/settings/update", """{"values":[{"value":{"Nodeid":$node,"data":$data}}]}""")

    @Test fun findsTheNodesOfARecordedMenu() {
        assertEquals(picture, menu.picture!!.nodeId)
        assertEquals(18, menu.picture!!.enums.size)
        assertEquals("org.droidtv.ui.strings.R.string.MISC_AI", menu.picture!!.enums[0].stringId)
        // Sound output ("Audio out") lists no options in the structure; they come with its value.
        assertEquals(sound, menu.sound!!.nodeId)
        assertTrue(menu.sound!!.enums.isEmpty())
        assertEquals(MenuSlider(sleep, 0, 180, 5), menu.sleep)
        val a = menu.ambilight!!
        assertEquals(style, a.styleNodeId)
        assertEquals(off, a.offNodeId)
        assertEquals(listOf(video, audio, lounge), a.groups.map(AmbilightGroup::nodeId))
        assertEquals(listOf(1, 2, 3, 4, 5), a.groups[0].enums.map { it.id })
        assertEquals(listOf(sound, picture, style, video, audio, lounge, sleep), menu.nodeIds)
        assertEquals(
            """{"nodes":[{"nodeid":$sound},{"nodeid":$picture}]}""",
            currentRequest(listOf(sound, picture)),
        )
    }

    @Test fun aTvWithoutTheMenuHasNoSettings() {
        val empty = parseMenu(JSONObject())
        assertTrue(empty.nodeIds.isEmpty())
        assertTrue(tvChoices(empty, emptyMap()) { it }.isEmpty())
        val noNodes = parseMenu(JSONObject().put("node", JSONObject().put("node_id", 1).put("type", "PARENT_NODE").put("data", JSONObject())))
        assertTrue(noNodes.nodeIds.isEmpty())
    }

    @Test fun pictureModeShowsWhatTheTvAllowsNow() {
        // SDR content: the TV marks its HDR styles unavailable.
        val data = selected(5).put("enum_values", enums(*hdr.map { it to false }.toTypedArray(), 5 to true))
        val c = choices(current(picture to data))[TvSetting.PictureMode]!!
        assertEquals(
            listOf("AI", "Personal", "Vivid", "Natural", "Standard", "Movie", "Game", "Monitor", "ISF day", "ISF night"),
            c.options.map { it.label },
        )
        assertEquals("Movie", c.value)
        assertEquals(5, c.selected)
        assertEquals(listOf(update(picture, """{"selected_item":6}""")), c.options[6].writes)
    }

    @Test fun pictureModeUsesTheTvsOwnNames() {
        val names = mapOf("org.droidtv.ui.strings.R.string.MAIN_MOVIE" to "Film", "org.droidtv.ui.strings.R.string.MISC_AI" to "AI-modus")
        val c = choices(current(picture to selected(5)), names)[TvSetting.PictureMode]!!
        assertEquals("Film", c.value)
        assertEquals("AI-modus", c.options[0].label)
        // Without availability every style is offered, HDR ones too.
        assertEquals(18, c.options.size)
        assertTrue(namesNeeded(menu, emptyMap()).contains("org.droidtv.ui.strings.R.string.MAIN_HDR_VIVID"))
    }

    @Test fun aRepeatedNameIsOfferedOnce() {
        val names = mapOf("org.droidtv.ui.strings.R.string.MAIN_HDR_VIVID" to "Vivid")
        val c = choices(current(picture to selected(9)), names)[TvSetting.PictureMode]!!
        assertEquals(1, c.options.count { it.label == "Vivid" })
        // The current one of the two keeps its own id.
        assertEquals("Vivid", c.value)
        assertEquals(listOf(update(picture, """{"selected_item":9}""")), c.options[c.selected].writes)
    }

    @Test fun soundOutputOptionsComeWithItsValue() {
        val id = { e: Int -> "org.droidtv.ui.strings.R.string." + mapOf(1 to "MAIN_TV_SPEAKERS", 2 to "MAIN_HDMI_SOUND_SYSTEM", 3 to "MAIN_OPTICAL")[e] }
        val data = selected(2).put("enum_values", enums(1 to true, 2 to true, 3 to false, ids = id))
        val c = choices(current(sound to data))[TvSetting.SoundOutput]!!
        assertEquals(listOf("TV speakers", "HDMI sound system"), c.options.map { it.label })
        assertEquals(TvChoice("HDMI sound system", c.options, 1), c)
        assertEquals(listOf(update(sound, """{"selected_item":1}""")), c.options[0].writes)
        assertTrue(namesNeeded(menu, parseCurrent(current(sound to data))).contains(id(3)))
    }

    @Test fun soundOutputWithoutOptionsFallsBack() {
        assertNull(choices(current(sound to selected(2)))[TvSetting.SoundOutput])
    }

    @Test fun sleepTimer() {
        val c = choices(current(sleep to JSONObject().put("value", 0)))[TvSetting.SleepTimer]!!
        assertEquals(listOf("Off", "15 min", "30 min", "60 min", "90 min"), c.options.map { it.label })
        assertEquals("Off", c.value)
        assertEquals(0, c.selected)
        assertEquals(listOf(update(sleep, """{"value":30}""")), c.options[2].writes)
        // Counting down, or set on the TV to a value we don't offer: shown, nothing ticked.
        val running = choices(current(sleep to JSONObject().put("value", 42)))[TvSetting.SleepTimer]!!
        assertEquals("42 min", running.value)
        assertEquals(-1, running.selected)
    }

    @Test fun ambilightStyles() {
        val following = choices(current(style to JSONObject().put("activenode_id", video), video to selected(2), audio to selected(103)))
        val c = following[TvSetting.Ambilight]!!
        assertEquals(listOf("Off", "Follow video", "Follow audio", "Lounge light"), c.options.map { it.label })
        assertEquals("Follow video", c.value)
        assertEquals(1, c.selected)
        // A style group keeps its own last choice (audio 103); one never chosen starts with its first (lounge 201).
        val on = TvWrite("ambilight/power", """{"power":"On"}""")
        assertEquals(listOf(on, update(audio, """{"selected_item":103}""")), c.options[2].writes)
        assertEquals(listOf(on, update(lounge, """{"selected_item":201}""")), c.options[3].writes)
        assertEquals(
            listOf(TvWrite("ambilight/power", """{"power":"Off"}"""), TvWrite("ambilight/currentconfiguration", """{"styleName":"OFF","isExpert":false}""")),
            c.options[0].writes,
        )

        val isOff = choices(current(style to JSONObject().put("activenode_id", off)))[TvSetting.Ambilight]!!
        assertEquals("Off", isOff.value)
        assertEquals(0, isOff.selected)

        val unknown = choices(current(style to JSONObject().put("activenode_id", 2131230771)))[TvSetting.Ambilight]!!
        assertEquals("", unknown.value)
        assertEquals(-1, unknown.selected)
        assertEquals(4, unknown.options.size)

        // Switched off through ambilight/power: the menu still names the style it had.
        val powerOff = tvChoices(menu, parseCurrent(current(style to JSONObject().put("activenode_id", video))), ambilightOff = true) { it }
        assertEquals("Off", powerOff[TvSetting.Ambilight]!!.value)
        assertEquals(0, powerOff[TvSetting.Ambilight]!!.selected)
        assertTrue(isPowerOff(JSONObject("""{"power":"Off"}""")))
        assertFalse(isPowerOff(JSONObject("""{"power":"On"}""")))
        assertFalse(isPowerOff(JSONObject()))
    }

    @Test fun ambilightGroupNames() {
        assertEquals("Lounge light", ambilightGroupLabel("ambilight_follow_color"))
        assertEquals("Follow app", ambilightGroupLabel("ambilight_follow_app"))
    }

    @Test fun unansweredUnavailableAndReadOnlyNodes() {
        // No answer for a node: no row data, so Sound output and Picture mode open the TV's settings, the rest hide.
        assertTrue(choices(current()).isEmpty())
        assertNull(choices(current(picture to selected(5), available = false))[TvSetting.PictureMode])
        val readOnly = choices(current(picture to selected(5), sleep to JSONObject().put("value", 30), controllable = false))
        assertEquals(TvChoice("Movie", emptyList(), -1), readOnly[TvSetting.PictureMode])
        assertEquals(TvChoice("30 min", emptyList(), -1), readOnly[TvSetting.SleepTimer])
    }

    @Test fun readsRecordedAndOddlyShapedAnswers() {
        val toggle = parseCurrent(fixture("menu-current-toggle.json"))[2131230778]!!
        assertTrue(toggle.available)
        assertFalse(toggle.controllable)
        assertNull(toggle.number) // a boolean, not a number
        // Flags as strings, "data" next to "value", null selection.
        val odd = JSONObject().put(
            "values",
            JSONArray().put(
                JSONObject()
                    .put("value", JSONObject().put("Nodeid", 7).put("Controllable", "false").put("Available", "true"))
                    .put("data", JSONObject().put("selected_item", JSONObject.NULL).put("activenode_id", 9)),
            ).put(JSONObject().put("value", JSONObject())),
        )
        val v = parseCurrent(odd)
        assertEquals(setOf(7), v.keys)
        assertFalse(v[7]!!.controllable)
        assertTrue(v[7]!!.available)
        assertNull(v[7]!!.selected)
        assertEquals(9, v[7]!!.activeNode)
        assertTrue(parseCurrent(JSONObject()).isEmpty())
    }

    @Test fun namesFromTheTvOrFromTheirIds() {
        assertEquals("HDR vivid", readableName("org.droidtv.ui.strings.R.string.MAIN_HDR_VIVID"))
        assertEquals("AI", readableName("org.droidtv.ui.strings.R.string.MISC_AI"))
        assertEquals("ISF day", readableName("org.droidtv.ui.strings.R.string.MAIN_ISF_DAY"))
        assertEquals("Ambilight standard", readableName("org.droidtv.ui.strings.R.string.MAIN_AMBILIGHT_STANDARD_2K20"))
        assertEquals("Głośniki TV", readableName("Głośniki TV")) // already words
        val request = JSONObject(stringsRequest(listOf("a.R.string.X"), Locale.forLanguageTag("pl-PL")))
        assertEquals("a.R.string.X", request.getJSONArray("strings").getJSONObject(0).getString("string_id"))
        assertEquals("pl", request.getJSONObject("locale").getString("language"))
        assertEquals("PL", request.getJSONObject("locale").getString("country"))
        val answer = JSONObject().put(
            "translations",
            JSONArray()
                .put(JSONObject().put("string_id", "a").put("string_translation", "Film"))
                .put(JSONObject().put("string_id", "b").put("string_translation", JSONObject.NULL))
                .put(JSONObject().put("string_id", "c").put("string_translation", "")),
        )
        assertEquals(mapOf("a" to "Film"), parseStrings(answer))
    }

    @Test fun wifiNetworkName() {
        assertEquals("Home_5G", wifiName("\"Home_5G\""))
        assertEquals("Connected", wifiName("<unknown ssid>"))
        assertEquals("Connected", wifiName(null))
        assertEquals("Connected", wifiName("\"\""))
    }
}
