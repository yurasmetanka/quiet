package app.quiet.launcher

import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import app.quiet.launcher.data.InputStatus
import app.quiet.launcher.data.RawInput
import app.quiet.launcher.data.TvInput
import app.quiet.launcher.data.selectInputRequest
import app.quiet.launcher.data.tvInputs
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Watch from's rows from Android's TV inputs (data/Inputs.kt). The ids and states are those of a Philips TV
 * (TPM171E firmware) as `dumpsys tv_input` shows them: HDMI ports HW5–HW8, a PlayStation announced over HDMI-CEC as a
 * child of HDMI 1, tuners, a component input, and an app's TV input.
 */
@RunWith(RobolectricTestRunner::class)
class InputsTest {
    private val hdmi = "com.mediatek.tvinput/.hdmi.HDMIInputService/HW"
    private val connected = TvInputManager.INPUT_STATE_CONNECTED
    private val standby = TvInputManager.INPUT_STATE_CONNECTED_STANDBY
    private val disconnected = TvInputManager.INPUT_STATE_DISCONNECTED

    private fun port(n: Int, state: Int, custom: String? = null) =
        RawInput("$hdmi${n + 4}", null, TvInputInfo.TYPE_HDMI, true, "HDMI $n", custom, state)

    private val tv = listOf(
        port(4, disconnected),
        port(2, standby, custom = "Desk PC"),
        port(3, disconnected),
        port(1, connected),
        RawInput("${hdmi}HDMI11000B", "${hdmi}5", TvInputInfo.TYPE_HDMI, true, "PlayStation 5", null, connected),
        RawInput("com.mediatek.tvinput/.dtv.TunerInputService/HW0", null, TvInputInfo.TYPE_TUNER, true, "Watch TV", null, connected),
        RawInput("com.mediatek.tvinput/.component.ComponentInputService/HW2", null, TvInputInfo.TYPE_COMPONENT, true, "YPbPr", null, disconnected),
        RawInput("com.google.android.videos/.tv.TvInputService", null, TvInputInfo.TYPE_OTHER, false, "Play Movies", null, connected),
    )

    @Test fun onePerPortInPortOrder() {
        assertEquals(
            listOf(
                TvInput("${hdmi}5", "PlayStation 5", "HDMI 1", InputStatus.Ready),
                TvInput("${hdmi}6", "Desk PC", "HDMI 2", InputStatus.NoSignal),
                TvInput("${hdmi}7", "HDMI 3", "HDMI 3", InputStatus.Empty),
                TvInput("${hdmi}8", "HDMI 4", "HDMI 4", InputStatus.Empty),
                TvInput("com.mediatek.tvinput/.component.ComponentInputService/HW2", "YPbPr", "YPbPr", InputStatus.Empty),
            ),
            tvInputs(tv),
        )
    }

    @Test fun theOwnersNameComesFirst() {
        val named = tvInputs(listOf(port(1, connected, custom = "Console"), tv[4]))
        assertEquals("Console", named.single().name)
        assertEquals("HDMI 1", named.single().port)
    }

    @Test fun aNamedPortWithoutCableHasNoSignal() {
        assertEquals(InputStatus.NoSignal, tvInputs(listOf(port(2, disconnected, custom = "Desk PC"))).single().status)
    }

    @Test fun statesThatSayNothingAreLeftOut() {
        // Android answers "connected" for inputs it has no state for: all four ports connected means we don't know.
        val unknown = tvInputs((1..4).map { port(it, connected) })
        assertEquals(listOf(null, null, null, null), unknown.map { it.status })
        assertEquals(listOf("HDMI 1", "HDMI 2", "HDMI 3", "HDMI 4"), unknown.map { it.name })
    }

    @Test fun noPortsNoWatchFrom() {
        // Only a tuner and an app's input: nothing to watch from.
        assertEquals(emptyList<TvInput>(), tvInputs(listOf(tv[5], tv[7])))
        assertEquals(emptyList<TvInput>(), tvInputs(emptyList()))
    }

    @Test fun theTvAppsOwnSwitchRequest() {
        val intent = JSONObject(selectInputRequest("${hdmi}5")).getJSONObject("intent")
        assertEquals("content://android.media.tv/passthrough/com.mediatek.tvinput%2F.hdmi.HDMIInputService%2FHW5", intent.getJSONObject("extras").getString("uri"))
        assertEquals("org.droidtv.playtv.SELECTURI", intent.getString("action"))
        assertEquals("org.droidtv.playtv", intent.getJSONObject("component").getString("packageName"))
        assertEquals("org.droidtv.playtv.PlayTvActivity", intent.getJSONObject("component").getString("className"))
    }
}
