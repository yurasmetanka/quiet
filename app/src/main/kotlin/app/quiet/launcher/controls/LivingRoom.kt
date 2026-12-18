package app.quiet.launcher.controls

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import app.quiet.launcher.LauncherModel
import app.quiet.launcher.data.HaEntity
import app.quiet.launcher.data.HomeAssistant
import app.quiet.launcher.data.LivingRoom
import app.quiet.launcher.data.Room
import app.quiet.launcher.data.haDegrees
import app.quiet.launcher.ui.Category
import app.quiet.launcher.ui.DetailRow
import app.quiet.launcher.ui.PillsRow
import app.quiet.launcher.ui.SliderRow
import app.quiet.launcher.ui.StepperRow
import app.quiet.launcher.ui.ToggleRow
import kotlin.math.roundToInt

const val LIVING_ROOM = "living"

/** Living room (smart home, DESIGN §6.2 item 3) from your Home Assistant (data/HomeAssistant.kt). */
fun livingRoom(m: LauncherModel): Category {
    val state = m.livingRoom.value
    return Category(
        id = LIVING_ROOM,
        title = "Living room",
        icon = Icons.Outlined.Home,
        description = when (state) {
            LivingRoom.Loading -> null
            LivingRoom.Unreachable -> "Can't reach the living room right now"
            is LivingRoom.Ready -> describe(state.room)
        },
        rows = if (state is LivingRoom.Ready) rows(state.room, m.homeAssistant) else emptyList(),
    )
}

/** Lights dim with a slider (OK turns them on or off), on/off lights and switches toggle, heating steps, scenes are pills. */
internal fun rows(room: Room, ha: HomeAssistant): List<DetailRow> {
    val rows = room.entities.filter { it.domain != "scene" }.map { e ->
        when {
            e.domain == "light" && e.dimmable -> SliderRow(
                e.name, e.level, onChange = { ha.setBrightness(e, it) },
                text = if (e.isOn) "${e.percent}%" else "Off",
                onOk = { ha.setOn(e, !e.isOn) }, key = e.id,
            )
            // No single target (off, or a heat/cool range): its HA state instead, and ← → do nothing.
            e.domain == "climate" ->
                StepperRow(e.name, e.target?.let(::haDegrees) ?: e.stateWords, onStep = { ha.step(e, it) }, key = e.id)
            else -> ToggleRow(e.name, e.isOn, key = e.id) { ha.setOn(e, !e.isOn) }
        }
    }
    val scenes = room.entities.filter { it.domain == "scene" }
    return if (scenes.isEmpty()) rows else rows + PillsRow("Scenes", scenes.map { it.name }, onPick = { ha.activate(scenes[it]) })
}

/** "off" → "Off", "heat_cool" → "Heat cool". */
private val HaEntity.stateWords get() = state.replace('_', ' ').replaceFirstChar { it.uppercase() }

/** "Lights, heating and scenes · 21° inside" (the mock's sub-line). */
internal fun describe(room: Room): String {
    val kinds = listOf("light" to "lights", "switch" to "switches", "climate" to "heating", "scene" to "scenes")
        .filter { (d, _) -> room.entities.any { it.domain == d } }.map { it.second }
    val what = when (kinds.size) {
        0 -> "Nothing to control here"
        1 -> kinds[0]
        else -> kinds.dropLast(1).joinToString(", ") + " and " + kinds.last()
    }.replaceFirstChar { it.uppercase() }
    return room.insideC?.let { "$what · ${haDegrees(it.roundToInt().toDouble())} inside" } ?: what
}
