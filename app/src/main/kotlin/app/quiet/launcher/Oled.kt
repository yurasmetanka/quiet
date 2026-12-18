package app.quiet.launcher

import android.os.SystemClock
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.random.Random

/* OLED care (DESIGN §9). Neither part keeps the screen awake: no wake lock, no FLAG_KEEP_SCREEN_ON (§9.4). */

/** How dark the idle overlay gets: the UI at 25 % (DESIGN §9.2). */
const val DIM_LEVEL = 0.75f

/**
 * Dim when idle (DESIGN §9.2): [touch] on every key; [run] sets dim to [DIM_LEVEL] once the chosen number of minutes
 * passes with no key (0 = off). The clock is injected so tests can drive it.
 */
class IdleDimmer(private val clock: () -> Long = SystemClock::uptimeMillis) {
    private val lastInput = MutableStateFlow(clock())

    fun touch() { lastInput.value = clock() }

    /** Runs until cancelled. LauncherModel runs it only while the launcher is in front. */
    suspend fun run(minutes: Flow<Int>, dim: MutableStateFlow<Float>) {
        combine(lastInput, minutes.distinctUntilChanged(), ::Pair).collectLatest { (last, min) ->
            if (min <= 0) return@collectLatest
            delay(last + min * 60_000L - clock())
            dim.value = DIM_LEVEL
        }
    }
}

/** Pixel shift (DESIGN §9.5): every 3–5 minutes, a new whole-UI offset of up to ±4 px. Runs until cancelled. */
suspend fun shiftPixels(random: Random = Random.Default, set: (IntOffset) -> Unit) {
    while (true) {
        delay(random.nextLong(3 * 60_000L, 5 * 60_000L + 1))
        set(IntOffset(random.nextInt(-4, 5), random.nextInt(-4, 5)))
    }
}
