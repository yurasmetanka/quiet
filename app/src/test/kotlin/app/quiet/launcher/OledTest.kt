package app.quiet.launcher

import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Dim when idle and pixel shift (DESIGN §9.2, §9.5), on the test scheduler's virtual clock. */
@OptIn(ExperimentalCoroutinesApi::class)
class OledTest {
    private val minute = 60_000L

    private fun TestScope.dimmer(minutes: MutableStateFlow<Int>, dim: MutableStateFlow<Float>): IdleDimmer {
        val idle = IdleDimmer { currentTime }
        backgroundScope.launch { idle.run(minutes, dim) }
        return idle
    }

    @Test fun dimsAfterTheChosenMinutesWithNoKey() = runTest {
        val dim = MutableStateFlow(0f)
        dimmer(MutableStateFlow(2), dim)
        advanceTimeBy(2 * minute - 1)
        assertEquals(0f, dim.value)
        advanceTimeBy(2)
        assertEquals(DIM_LEVEL, dim.value)
    }

    @Test fun everyKeyStartsTheWaitAgain() = runTest {
        val dim = MutableStateFlow(0f)
        val idle = dimmer(MutableStateFlow(2), dim)
        advanceTimeBy(90_000)
        idle.touch()
        advanceTimeBy(2 * minute - 1)
        assertEquals(0f, dim.value)
        advanceTimeBy(2)
        assertEquals(DIM_LEVEL, dim.value)
        // Woken by a key (LauncherModel.onKey): dims again after another 2 idle minutes.
        dim.value = 0f
        idle.touch()
        advanceTimeBy(2 * minute + 1)
        assertEquals(DIM_LEVEL, dim.value)
    }

    @Test fun offNeverDims() = runTest {
        val dim = MutableStateFlow(0f)
        val minutes = MutableStateFlow(0)
        val idle = dimmer(minutes, dim)
        advanceTimeBy(600 * minute)
        assertEquals(0f, dim.value)
        // Changing the setting counts from the last key.
        idle.touch()
        minutes.value = 5
        advanceTimeBy(5 * minute - 1)
        assertEquals(0f, dim.value)
        advanceTimeBy(2)
        assertEquals(DIM_LEVEL, dim.value)
    }

    @Test fun longerSettingTakesEffectAtOnce() = runTest {
        val dim = MutableStateFlow(0f)
        val minutes = MutableStateFlow(1)
        dimmer(minutes, dim)
        advanceTimeBy(30_000)
        minutes.value = 10
        advanceTimeBy(9 * minute)
        assertEquals(0f, dim.value)
        advanceTimeBy(minute)
        assertEquals(DIM_LEVEL, dim.value)
    }

    @Test fun pixelShiftEveryThreeToFiveMinutesWithinFourPx() = runTest {
        val shifts = mutableListOf<Pair<Long, IntOffset>>()
        backgroundScope.launch { shiftPixels(Random(7)) { shifts += currentTime to it } }
        advanceTimeBy(24 * 60 * minute)
        assertTrue(shifts.size >= 24 * 60 / 5)
        val gaps = (listOf(0L) + shifts.map { it.first }).zipWithNext { a, b -> b - a }
        assertTrue(gaps.toString(), gaps.all { it in 3 * minute..5 * minute })
        assertTrue(shifts.all { (_, o) -> o.x in -4..4 && o.y in -4..4 })
        assertTrue(shifts.map { it.second }.toSet().size > 20)
    }
}
