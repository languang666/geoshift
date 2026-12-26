package app.geoshift.data

import app.geoshift.core.CellSpec
import app.geoshift.core.CellType
import app.geoshift.core.WifiRadio
import app.geoshift.core.WifiSpec

/** 只有主小区使用注册网编码和 TA；邻区保留基站广播身份。 */
internal fun CellSpec.withRegistration(serving: Boolean): CellSpec =
    if (serving) copy(registered = true) else copy(registered = false, timingAdvance = null,
        broadcastPlmn = "", mnc = identityMnc)

/** Selection order is explicit. Never promote the strongest neighbor over the chosen primary. */
internal fun cellGroup(presets: List<CellPreset>, sdk: Int): List<CellSpec> {
    if (presets.size !in 1..Validate.MAX_CELLS) fail("请选择 1–${Validate.MAX_CELLS} 个小区。")
    val cells = presets.mapIndexed { i, p ->
        if (i == 0 && !p.cell.registered && !Validate.cellOk(p.cell.copy(registered = true)))
            fail("请先选择完整的主小区，再添加邻区。")
        Validate.cell(p.cell)
        if (p.cell.type == CellType.NR && sdk < 29) fail("5G NR 基站模拟需要 Android 10 或更高版本。")
        p.cell.withRegistration(i == 0)
    }
    if (cells.distinctBy { it.withRegistration(false).copy(dbm = -85, bandwidthKhz = null, quality = null) }.size != cells.size)
        fail("同一小区不能重复选择，请检查小区参数。")
    // A partial neighbor has no CID to distinguish it from the same radio entry.
    val byRadio = cells.groupBy { Triple(it.type, it.channel, it.pci) }
    if (byRadio.values.any { group -> group.size > 1 && group.any { it.cid < 0 } })
        fail("邻区与其他小区的频点和物理编号重复，请检查参数。")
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

internal val manualWifiRssi = -100..-20

internal fun wifiPresetName(name: String, ssid: String, bssid: String): String =
    Validate.name(name.ifBlank { ssid.ifBlank { "隐藏网络 · ${bssid.takeLast(5)}" } })

internal fun editedWifi(original: ScannedWifi?, ssid: String, bssid: String, frequency: Int, mode: String?, rssi: Int): ScannedWifi {
    Validate.wifi(ssid, bssid)
    if (rssi !in manualWifiRssi && (original?.rssi != rssi || rssi !in -127..-1))
        fail("信号基准应为 -100 至 -20 dBm。")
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
    return ScannedWifi(ssid.ifBlank { "" }, bssid.trim().lowercase(), rssi, frequency, updated)
}
