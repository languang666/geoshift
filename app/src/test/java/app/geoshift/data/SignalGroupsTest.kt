package app.geoshift.data

import app.geoshift.core.CellSpec
import app.geoshift.core.CellType
import app.geoshift.core.SimConfig
import app.geoshift.core.WifiRadio
import org.junit.Assert.*
import org.junit.Test

class SignalGroupsTest {
    private val cell = CellSpec(mcc = "460", mnc = "11", area = 3, cid = 4, dbm = -110)
    private fun preset(c: CellSpec) = CellPreset(c.cid.toString(), "测试", c)
    private fun ap(mac: String, frequency: Int, mode: String, rssi: Int) =
        WifiPreset(mac, "测试", "Lab", mac, scan = editedWifi(null, "Lab", mac, frequency, mode, rssi))

    @Test fun firstCellRemainsPrimaryAcrossSerialization() {
        val group = cellGroup(listOf(preset(cell.copy(registered = false)), preset(cell.copy(cid = 5, dbm = -65)),
            preset(cell.copy(cid = 6, type = CellType.NR))), 35)
        val cells = SimConfig.decode(SimConfig(cells = group).encode()).cells
        assertEquals(listOf(true, false, false), cells.map { it.registered })
        assertEquals(listOf(4L, 5L, 6L), cells.map { it.cid })
        assertThrows(UserError::class.java) { cellGroup(listOf(preset(cell), preset(cell.copy(dbm = -80))), 35) }
        assertThrows(UserError::class.java) { cellGroup(listOf(preset(cell.copy(type = CellType.NR))), 28) }
    }

    @Test fun sharedPresetAsNeighborUsesBroadcastIdentityAndRejectsDuplicateInEitherOrder() {
        val shared = cell.copy(broadcastPlmn = "46001", timingAdvance = 17)
        val raw = cell.copy(mnc = "01")
        val grouped = cellGroup(listOf(preset(cell.copy(cid = 8)), preset(shared)), 36)
        assertEquals(raw.copy(registered = false), grouped.last())
        assertEquals(grouped.last(), CellDraft(source = shared).copy(serving = false).build())
        for (pair in listOf(listOf(shared, raw), listOf(raw, shared))) {
            assertThrows(UserError::class.java) { cellGroup(pair.map(::preset), 36) }
        }
    }

    @Test fun invalidBroadcastCannotEnterPresetOrReplay() {
        val shared = cell.copy(broadcastPlmn = "46001")
        assertTrue(Validate.cellOk(shared))
        for (bad in listOf(shared.copy(registered = false), shared.copy(type = CellType.GSM),
            shared.copy(broadcastPlmn = "46011"), shared.copy(broadcastPlmn = " "), shared.copy(broadcastPlmn = "bad"),
            shared.copy(broadcastPlmn = "99901"))) {
            assertFalse(Validate.cellOk(bad))
            assertFalse(Validate.cellSimOk(bad))
            assertEquals(bad.mnc, bad.identityMnc)
        }
    }

    @Test fun sameSsidDifferentBssidAndStandardsSurvive() {
        val a = ap("02:00:00:00:00:01", 2437, "g", -78)
        val b = ap("02:00:00:00:00:02", 5180, "be", -45)
        val group = wifiGroup(listOf(a, b))
        val config = SimConfig.decode(SimConfig(wifi = group.first(), wifiScan = group).encode())
        assertEquals(a.spec, config.wifi)
        assertEquals(listOf(2437, 5180), config.wifiScan.map { it.frequency })
        assertEquals(listOf("g", "be"), config.wifiScan.map { it.radio?.modeLabel() })
        assertThrows(UserError::class.java) { wifiGroup(listOf(a, a.copy(id = "other"))) }
    }

    @Test fun bandFiltersModesAndPreservesScannedMetadataUnlessChanged() {
        val original = ScannedWifi("Lab", "02:00:00:00:00:01", -50, 5200, WifiRadio("[ESS]", 2, 5210, standard = 6))
        fun edit(freq: Int, mode: String) = editedWifi(original, original.ssid, original.bssid, freq, mode, -50)
        assertEquals(original, edit(5200, "ax"))
        assertEquals(0, edit(2437, "n").radio?.center0)
        assertThrows(UserError::class.java) { edit(2437, "ac") }
        assertThrows(UserError::class.java) { edit(5180, "b") }
        for (freq in listOf(2437, 5180)) for (mode in wifiModes(freq))
            assertEquals(mode, edit(freq, mode).radio?.modeLabel())
    }
}
