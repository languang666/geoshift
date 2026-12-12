package app.geoshift.ui.map

import app.geoshift.data.EnvironmentRecord
import kotlin.math.*

internal data class CaptureMarker(val record: EnvironmentRecord, val count: Int = 1)

/** Web Mercator grid with a stable representative at each integer zoom. Selected points stay actionable. */
internal fun captureMarkers(records: List<EnvironmentRecord>, selected: Set<String>, zoom: Int): List<CaptureMarker> {
    if (zoom >= 18 || records.size < 40) return records.map { CaptureMarker(it) }
    val scale = 256.0 * 2.0.pow(zoom.coerceIn(0, 18)) / 48.0
    val markers = mutableListOf<CaptureMarker>()
    val bins = HashMap<Pair<Int, Int>, Int>()
    for (record in records) {
        if (record.id in selected) continue
        val p = record.position
        val x = ((p.lon + 180) / 360 * scale).toInt()
        val y = ((1 - asinh(tan(Math.toRadians(p.lat.coerceIn(-85.05, 85.05)))) / PI) / 2 * scale).toInt()
        val index = bins.getOrPut(x to y) { markers.size }
        if (index == markers.size) markers.add(CaptureMarker(record))
        else markers[index] = markers[index].copy(count = markers[index].count + 1)
    }
    records.filter { it.id in selected }.forEach { markers.add(CaptureMarker(it)) }
    return markers
}
