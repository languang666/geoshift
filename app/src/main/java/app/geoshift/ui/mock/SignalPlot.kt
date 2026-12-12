package app.geoshift.ui.mock

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.geoshift.ui.components.PortalCard
import app.geoshift.ui.theme.palette
import kotlinx.coroutines.delay

/** Only plot samples observed while this panel is visible. Restart after a lifecycle gap. */
@Composable
internal fun SignalPlot(identity: Any, title: String, subtitle: String, lowPower: Boolean, read: (Long) -> Int) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentRead by rememberUpdatedState(read)
    var samples by remember(identity) { mutableStateOf(listOf(read(SystemClock.elapsedRealtime()))) }
    LaunchedEffect(identity, lifecycle, lowPower) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            samples = emptyList()
            while (true) {
                samples = samples.takeLast(29) + currentRead(SystemClock.elapsedRealtime())
                delay(if (lowPower) 5000 else 1000)
            }
        }
    }
    val color = palette.green
    val grid = palette.separator
    PortalCard(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${samples.lastOrNull() ?: "—"} dBm", color = color, style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"))
        }
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!lowPower) {
            Canvas(Modifier.fillMaxWidth().padding(vertical = 12.dp, horizontal = 4.dp).height(64.dp)) {
                repeat(3) { val y = it * size.height / 2; drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx()) }
                if (samples.isEmpty()) return@Canvas
                val mid = (samples.max() + samples.min()) / 2f
                val span = maxOf(12f, samples.max() - samples.min() + 2f)
                val step = size.width / 29
                val x0 = size.width - (samples.size - 1) * step
                val path = Path()
                var end = Offset.Zero
                samples.forEachIndexed { index, value ->
                    end = Offset(x0 + index * step, size.height * (.5f - (value - mid) / span))
                    if (index == 0) path.moveTo(end.x, end.y) else path.lineTo(end.x, end.y)
                }
                drawPath(path, color, style = Stroke(width = 2.dp.toPx()))
                path.lineTo(size.width, size.height)
                path.lineTo(x0, size.height)
                path.close()
                drawPath(path, Brush.verticalGradient(listOf(color.copy(alpha = .2f), color.copy(alpha = .01f))))
                drawCircle(color, 3.dp.toPx(), end)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("最近 30 秒 · 模拟信号", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (samples.isNotEmpty()) Text("${samples.min()} 至 ${samples.max()} dBm", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
