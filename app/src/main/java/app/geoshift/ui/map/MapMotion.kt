package app.geoshift.ui.map

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.geoshift.core.LatLon
import app.geoshift.ui.theme.palette
import kotlinx.coroutines.delay

/** Draw only the halo above the native texture. No additional map source updates. */
@Composable
internal fun LocationPulse(project: () -> Offset?) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val current by rememberUpdatedState(project)
    var center by remember { mutableStateOf<Offset?>(null) }
    var phase by remember { mutableFloatStateOf(0f) }
    val tint = palette.green
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                center = current()
                phase = (SystemClock.elapsedRealtime() % 2400L) / 2400f
                delay(80L)
            }
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        val point = center ?: return@Canvas
        drawCircle(tint.copy(alpha = .46f * (1f - phase)), (12 + phase * 19).dp.toPx(), point, style = Stroke(1.6.dp.toPx()))
    }
}

@Composable
internal fun PinEntrance(point: LatLon?, animate: Boolean, setFraction: (Float) -> Unit) {
    LaunchedEffect(point, animate) {
        if (point != null && animate) {
            try {
                androidx.compose.animation.core.animate(1f, 0f, animationSpec = androidx.compose.animation.core.tween(210)) {
                    value, _ -> setFraction(value)
                }
            } finally { setFraction(0f) }
        }
    }
}
