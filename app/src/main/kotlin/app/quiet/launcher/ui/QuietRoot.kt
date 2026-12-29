package app.quiet.launcher.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Ease
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.quiet.launcher.LauncherModel
import app.quiet.launcher.Screen

/**
 * Lays the UI out on the design's 1920x1080 canvas: inside, 1.dp == 1 design px whatever the TV's real density,
 * so sizes from docs/DESIGN.md are used as-is.
 */
@Composable
fun QuietCanvas(content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val outer = LocalDensity.current
        val wPx = with(outer) { maxWidth.toPx() }
        val hPx = with(outer) { maxHeight.toPx() }
        val scale = minOf(wPx / 1920f, hPx / 1080f)
        CompositionLocalProvider(LocalDensity provides Density(scale, fontScale = 1f)) {
            Box(Modifier.requiredSize(1920.dp, 1080.dp)) { content() }
        }
    }
}

/** The stacked screens (DESIGN §3) and everything that sits over them. */
@Composable
fun QuietRoot(model: LauncherModel) {
    val colors = model.colors()
    val screen by model.screen.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }

    CompositionLocalProvider(LocalColors provides colors) {
        Box(
            Modifier
                .fillMaxSize()
                .background(colors.background)
                .focusRequester(focus)
                .focusable()
        ) {
            QuietCanvas {
                GlowLayer(model)
                // Pixel shift (DESIGN §9.5), in design px, moved slowly so it isn't noticed.
                val shift by model.pixelShift.collectAsStateWithLifecycle()
                val moved by animateOffsetAsState(
                    Offset(shift.x.toFloat(), shift.y.toFloat()), tween(Motion.SHIFT_MS, easing = Ease), label = "shift",
                )
                Box(Modifier.fillMaxSize().graphicsLayer { translationX = moved.x.dp.toPx(); translationY = moved.y.dp.toPx() }) {
                    AnimatedContent(
                        targetState = screen,
                        transitionSpec = {
                            val spec = tween<IntOffset>(Motion.SCREEN_MS, easing = Motion.easing)
                            // Controls (and the update question) comes in from the top, Apps from the bottom.
                            val down = targetState.ordinal > initialState.ordinal
                            (slideInVertically(spec) { h -> if (down) h else -h })
                                .togetherWith(slideOutVertically(spec) { h -> if (down) -h else h })
                        },
                        label = "screen",
                    ) { s ->
                        when (s) {
                            Screen.Update -> UpdateScreen(model)
                            Screen.Controls -> ControlsScreen(model)
                            Screen.Home -> HomeScreen(model)
                            Screen.Apps -> AppsScreen(model)
                        }
                    }
                }
            }
            Overlays(model)
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}
