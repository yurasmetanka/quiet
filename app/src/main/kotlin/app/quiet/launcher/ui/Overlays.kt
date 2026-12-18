package app.quiet.launcher.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.quiet.launcher.LauncherModel

/** Dim-when-idle and screen-off overlays (DESIGN §9). Pure black, so the OLED pixels are off. */
@Composable
fun Overlays(m: LauncherModel) {
    val dim by m.dim.collectAsStateWithLifecycle()
    val off by m.screenOff.collectAsStateWithLifecycle()
    // Fade in slowly (2 s), restore instantly on a key press.
    val a by animateFloatAsState(
        targetValue = if (off) 1f else dim,
        animationSpec = if (off || dim > 0f) tween(if (off) 300 else Motion.DIM_MS) else tween(0),
        label = "dim",
    )
    if (a > 0f) Box(Modifier.fillMaxSize().alpha(a).background(Color.Black))
}
