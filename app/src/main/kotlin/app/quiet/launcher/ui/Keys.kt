package app.quiet.launcher.ui

import android.view.KeyEvent as AKeyEvent

/** What a remote key means to a screen. */
enum class Dpad { Up, Down, Left, Right, Ok, LongOk, Back }

/**
 * Turns raw key events into [Dpad] actions. OK becomes [Dpad.Ok] on release, or [Dpad.LongOk] once it has been held
 * for [longPressMs] (then the release is swallowed). Arrows act on key-down and on auto-repeat.
 */
class DpadReader(private val longPressMs: Long = 600) {
    private var okDownAt = -1L
    private var longFired = false

    /** The action for [e], or null when this event needs none (see [handles] for whether to consume it). */

    fun read(e: AKeyEvent): Dpad? {
        val down = e.action == AKeyEvent.ACTION_DOWN
        return when (e.keyCode) {
            AKeyEvent.KEYCODE_DPAD_UP -> if (down) Dpad.Up else null
            AKeyEvent.KEYCODE_DPAD_DOWN -> if (down) Dpad.Down else null
            AKeyEvent.KEYCODE_DPAD_LEFT -> if (down) Dpad.Left else null
            AKeyEvent.KEYCODE_DPAD_RIGHT -> if (down) Dpad.Right else null
            AKeyEvent.KEYCODE_BACK, AKeyEvent.KEYCODE_ESCAPE -> if (!down) Dpad.Back else null
            AKeyEvent.KEYCODE_DPAD_CENTER, AKeyEvent.KEYCODE_ENTER, AKeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (down) {
                    if (e.repeatCount == 0) { okDownAt = e.eventTime; longFired = false }
                    if (!longFired && okDownAt >= 0 && e.eventTime - okDownAt >= longPressMs) {
                        longFired = true
                        Dpad.LongOk
                    } else null
                } else {
                    val wasLong = longFired
                    okDownAt = -1; longFired = false
                    if (wasLong) null else Dpad.Ok
                }
            }
            else -> null
        }
    }

    companion object {
        private val OURS = setOf(
            AKeyEvent.KEYCODE_DPAD_UP, AKeyEvent.KEYCODE_DPAD_DOWN, AKeyEvent.KEYCODE_DPAD_LEFT,
            AKeyEvent.KEYCODE_DPAD_RIGHT, AKeyEvent.KEYCODE_BACK, AKeyEvent.KEYCODE_ESCAPE,
            AKeyEvent.KEYCODE_DPAD_CENTER, AKeyEvent.KEYCODE_ENTER, AKeyEvent.KEYCODE_NUMPAD_ENTER,
        )

        /** True for keys the screens consume (both down and up), even when [read] returns null for that event. */
        fun handles(keyCode: Int) = keyCode in OURS
    }
}
