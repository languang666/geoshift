package app.geoshift.data

import app.geoshift.core.CellSpec
import app.geoshift.core.CellType
import app.geoshift.core.WifiRadio
import app.geoshift.core.WifiSpec

/** Selection order is explicit. Never promote the strongest neighbor over the chosen primary. */
internal fun cellGroup(presets: List<CellPreset>, sdk: Int): List<CellSpec> {
    if (presets.size !in 1..Validate.MAX_CELLS) fail("请选择 1–${Validate.MAX_CELLS} 个小区。")
    val cells = presets.mapIndexed { i, p ->
        Validate.cell(p.cell)
        if (p.cell.type == CellType.NR && sdk < 29) fail("5G NR 基站模拟需要 Android 10 或更高版本。")
        p.cell.copy(registered = i == 0)
    }
    if (cells.distinctBy { it.copy(registered = false, dbm = -85) }.size != cells.size)
        fail("同一小区不能重复选择，请检查小区参数。")
    return cells
}

internal fun wifiGroup(presets: List<WifiPreset>): List<WifiSpec> {
    if (presets.size !in 1..Validate.MAX_WIFI) fail("请选择 1–${Validate.MAX_WIFI} 个热点。")
    val group = presets.map { Validate.wifi(it.ssid, it.bssid); it.spec }
    if (group.distinctBy { it.bssid.lowercase() }.size != group.size)
        fail("多个热点需要不同的 BSSID，SSID 可以相同。")
    return group
}

internal fun wifiModes(frequency: Int): List<String> = when {
    frequency >= 5925 -> listOf("ax", "be")
    frequency >= 4900 -> listOf("a", "n", "ac", "ax", "be")
    else -> listOf("b", "g", "n", "ax", "be")
}

internal fun WifiRadio.modeLabel(): String? = when (standard) {
    1 -> legacyMode ?: "a/b/g"
    4 -> "n"
    5 -> "ac"
    6 -> "ax"
    7 -> "ad"
    8 -> "be"
    else -> null
}

internal fun editedWifi(original: ScannedWifi?, ssid: String, bssid: String, frequency: Int, mode: String?, rssi: Int): ScannedWifi {
    Validate.wifi(ssid, bssid)
    if (rssi !in -127..0) fail("信号强度应为 -127 至 0 dBm。")
    val radio = original?.radio
    val changed = original?.frequency != frequency || radio?.modeLabel() != mode
    val updated = if (!changed) radio else {
        if (mode != null && mode !in wifiModes(frequency)) fail("Wi-Fi 标准与所选频段不匹配。")
        val standard = when (mode) {
            "a", "b", "g" -> 1
            "n" -> 4
            "ac" -> 5
            "ax" -> 6
            "be" -> 8
            else -> null
        }
        // Old channel centers and widths are invalid after a band/standard change.
        WifiRadio(capabilities = radio?.capabilities, standard = standard, legacyMode = mode.takeIf { standard == 1 })
    }
    return ScannedWifi(ssid, bssid.trim().lowercase(), rssi, frequency, updated)
}
