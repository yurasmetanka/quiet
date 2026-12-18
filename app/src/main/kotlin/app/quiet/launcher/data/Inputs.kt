package app.quiet.launcher.data

import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

/*
 * Watch from (DESIGN §6.2 item 2): the TV's inputs from Android's TV input framework. Philips' own API can't list
 * them on Android TVs (its `sources` answers 404), so a TV that lists none here has no Watch from.
 */

/** [Empty]: nothing plugged in. Null on a [TvInput]: the TV doesn't say. */
enum class InputStatus { Ready, NoSignal, Empty }

/** One row of Watch from: [name] is your label for it, else the plugged-in device's own (HDMI-CEC) name, else [port]. */
data class TvInput(val id: String, val name: String, val port: String, val status: InputStatus?)

/** What Android says about one input. */
internal data class RawInput(
    val id: String,
    val parentId: String?,
    val type: Int,
    val passthrough: Boolean,
    val label: String,
    val customLabel: String?,
    val state: Int,
)

/**
 * One row per port (hardware inputs except the tuner), in port order. A device that announces itself over HDMI-CEC
 * is listed by Android as a child of its port; its name goes on the port's row, and switching uses the port (selecting
 * the device's own input leaves Philips TVs on "Other").
 */
internal fun tvInputs(raw: List<RawInput>): List<TvInput> {
    val ports = raw.filter {
        it.passthrough && it.parentId == null && it.type != TvInputInfo.TYPE_TUNER && it.type != TvInputInfo.TYPE_OTHER
    }
    // Android says "connected" for an input it knows nothing about: when no port says anything else, the states are noise.
    val statesKnown = ports.any { it.state != TvInputManager.INPUT_STATE_CONNECTED }
    return ports.map { p ->
        val device = raw.firstOrNull { it.parentId == p.id }?.let { it.customLabel ?: it.label }?.takeIf { it.isNotBlank() }
        val named = p.customLabel ?: device
        // A port you named (or a device announced) without a signal is a device that's off, not an empty port:
        // a source that's fully off also drops the HDMI line, so Android can't tell the two apart.
        val status = when {
            !statesKnown -> null
            p.state == TvInputManager.INPUT_STATE_CONNECTED -> InputStatus.Ready
            p.state == TvInputManager.INPUT_STATE_CONNECTED_STANDBY || named != null -> InputStatus.NoSignal
            else -> InputStatus.Empty
        }
        TvInput(p.id, named ?: p.label, p.label, status)
    }.sortedWith(compareBy({ it.port.trimEnd(Char::isDigit) }, { it.port.takeLastWhile(Char::isDigit).toIntOrNull() ?: 0 }))
}

class InputsRepository(private val context: Context, private val api: JointSpace) {
    private val tim: TvInputManager? = context.getSystemService(TvInputManager::class.java)
    private var callback: TvInputManager.TvInputCallback? = null

    /** Keeps [into] current while the launcher is visible: inputs come and go, cables are plugged in and out. */
    fun start(into: MutableStateFlow<List<TvInput>>) {
        val m = tim ?: return
        fun load() {
            into.value = runCatching { tvInputs(m.tvInputList.map { raw(m, it) }) }
                .onFailure { Log.w(TAG, "TV inputs: ${it.message}") }
                .getOrDefault(into.value)
        }
        if (callback == null) {
            callback = object : TvInputManager.TvInputCallback() {
                override fun onInputStateChanged(inputId: String, state: Int) = load()
                override fun onInputAdded(inputId: String) = load()
                override fun onInputRemoved(inputId: String) = load()
                override fun onInputUpdated(inputId: String) = load()
                override fun onTvInputInfoUpdated(inputInfo: TvInputInfo) = load()
            }.also { m.registerCallback(it, Handler(Looper.getMainLooper())) }
        }
        load()
    }

    fun stop() {
        callback?.let { tim?.unregisterCallback(it) }
        callback = null
    }

    private fun raw(m: TvInputManager, info: TvInputInfo) = RawInput(
        id = info.id,
        parentId = info.parentId,
        type = info.type,
        passthrough = info.isPassthroughInput,
        label = info.loadLabel(context).toString(),
        customLabel = info.loadCustomLabel(context)?.toString()?.takeIf { it.isNotBlank() },
        state = runCatching { m.getInputState(info.id) }.getOrDefault(TvInputManager.INPUT_STATE_CONNECTED),
    )

    /**
     * Switches the TV to [input]: Android's way first (the TV app opens the input's passthrough channel); if nothing on
     * the TV takes that, the request the TV's own Sources menu makes, through JointSpace (needs its login).
     */
    suspend fun switchTo(input: TvInput) {
        val intent = Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(input.id))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val viaAndroid = intent.resolveActivity(context.packageManager) != null &&
            runCatching { context.startActivity(intent) }.isSuccess
        if (viaAndroid || !api.configured) return
        try {
            api.post("activities/launch", selectInputRequest(input.id))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Switch input: ${e.message}")
        }
    }
}

/** Body of POST activities/launch that makes Philips' TV app show an input. */
internal fun selectInputRequest(inputId: String): String = JSONObject().put(
    "intent",
    JSONObject()
        .put("extras", JSONObject().put("uri", TvContract.buildChannelUriForPassthroughInput(inputId).toString()))
        .put("action", "org.droidtv.playtv.SELECTURI")
        .put("component", JSONObject().put("packageName", "org.droidtv.playtv").put("className", "org.droidtv.playtv.PlayTvActivity")),
).toString()

private const val TAG = "Quiet"
