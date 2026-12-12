package app.geoshift.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.geoshift.core.Sky
import app.geoshift.ui.AppState
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
internal fun SessionClock(start: Long) {
    if (start <= 0) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var seconds by remember(start) { mutableLongStateOf(0L) }
    LaunchedEffect(start, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                seconds = (System.currentTimeMillis() - start).coerceAtLeast(0) / 1000
                delay(1000)
            }
        }
    }
    Text(String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60),
        style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun SignalSummary(s: AppState) {
    val r = s.runtime
    val satellites = r.gnssProfile?.takeIf { r.enabled }?.let { Sky.count(it) }
        ?: s.settings.satellites.takeIf { s.settings.gnss }
    val aps = if (r.wifiEnabled) r.wifiScan.size.coerceAtLeast(if (r.wifi != null) 1 else 0) else null
    val cells = r.cells.size.takeIf { r.cellEnabled }
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        for ((label, count) in listOf("卫星" to satellites, "Wi-Fi" to aps, "小区" to cells)) {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(count?.toString() ?: "已关闭", style = (if (count == null) MaterialTheme.typography.bodySmall else MaterialTheme.typography.titleMedium).copy(fontFeatureSettings = "tnum"))
                Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
