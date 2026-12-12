package app.geoshift.data

import app.geoshift.core.GnssProfile
import app.geoshift.core.LatLon
import app.geoshift.core.SimConfig
import app.geoshift.core.WifiRadio
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class RadioRoundTripTest {
    private val radio = WifiRadio("[RSN-SAE-CCMP][ESS]", 2, 5210, 0, 6, true)
    private val ap = ScannedWifi(" Lab ", "02:22:33:44:55:66", -60, 5180, radio)
    private val telecom = ScannedCell("LTE", "460", "11", 321, 75, 82, 1850, -103, true)
    private val unicom = telecom.copy(type = "NR", mnc = "01", cid = 987L, dbm = -65)
    private val record = EnvironmentRecord("test", "Lab", LatLon(31.0, 121.0),
        cells = listOf(unicom, telecom).map { it.withDataOperator("46011") },
        wifi = listOf(ap), gnss = GnssProfile(), folder = "A")

    @Test fun selectedExportHasImportHeaderAndPreservesOnlySelectedData() {
        val text = Backup.exportEnvironments(listOf(record, record.copy(id = "other", folder = "B")), setOf("test"))
        val json = SimConfig.JSON.parseToJsonElement(text).jsonObject
        assertEquals("geoshift", json.getValue("format").jsonPrimitive.content)
        assertEquals("3", json.getValue("version").jsonPrimitive.content)
        assertEquals("A", json.getValue("environmentFolders").jsonArray.single().jsonPrimitive.content)
        val saved = json.getValue("environments").jsonArray.single()
        assertEquals(record, SimConfig.JSON.decodeFromString(EnvironmentRecord.serializer(), saved.toString()))
    }

    @Test fun sharedPlmnUsesCaptureSimWithoutChangingRawCellOrNeighbor() {
        for ((cell, sim, target) in listOf(
            Triple(unicom, "46003", "46011"), Triple(telecom, "46001", "46001"),
        )) {
            val neighbor = cell.copy(registered = false, cid = 55)
            val captured = listOf(cell, neighbor).forDataSim(sim, target, false, true)
            val saved = SimConfig.JSON.encodeToString(EnvironmentRecord.serializer(), record.copy(cells = captured))
            val restored = SimConfig.JSON.decodeFromString(EnvironmentRecord.serializer(), saved).cells
            assertEquals(cell.mnc, restored.first().mnc)
            val replay = buildSimCells(restored, 33)
            assertEquals(cell.toSpec()!!.copy(mnc = target.takeLast(2)), replay.first())
            assertEquals(neighbor.toSpec(), replay.last())
            val device = DeviceRadioState(environmentNetworkGen(replay), "LTE/NR", true, target)
            assertTrue(checkEnvironmentConsistency(replay, 0, device).isEmpty())
        }
    }

    @Test fun sharedNsaPairRemainsRegisteredOnOneSubscription() {
        val scanned = listOf(telecom, unicom).forDataSim("46011", "46011", false, true)
        val cells = buildSimCells(scanned, 33)
        assertEquals(2, cells.size)
        assertTrue(cells.all { it.registered && it.mnc == "11" })
    }

    @Test fun conflictingSubscriptionsRoamingAndUnrelatedOperatorsKeepRawPlmn() {
        val dual = listOf(unicom, telecom).forDataSim("46011", "46011", false, false)
        assertEquals(buildSimCells(record.cells, 33), buildSimCells(dual, 33))
        for (captured in listOf(
            listOf(unicom).forDataSim("46011", "46011", true, true),
            listOf(unicom).forDataSim("46011", "46001", false, true),
            listOf(unicom).forDataSim("", "46011", false, true),
            listOf(unicom).forDataSim("46000", "46000", false, true),
            listOf(unicom),
        )) assertEquals("01", buildSimCells(captured, 33).single().mnc)
    }

    @Test fun strongerSecondSimDoesNotReplaceDataOperator() {
        val cells = buildSimCells(record.cells, 33)
        assertEquals("11", cells.first().mnc)
        assertEquals("中国电信", app.geoshift.core.carrierName(cells.first().mcc, cells.first().mnc))
        assertEquals("中国联通", app.geoshift.core.carrierName("460", "01"))
        assertEquals(321L, cells.first().cid)
        assertFalse(cells.last().registered)
        assertEquals(NetworkGeneration.G4, environmentNetworkGen(cells))
        assertEquals("01", cells.last().mnc)
    }

    @Test fun sameOperatorNsaRetainsBothServingCellsAndLongNci() {
        val nr = telecom.copy(type = "NR", cid = 5000000000L, channel = 627264)
        val cells = buildSimCells(record.cells + nr, 33)
        assertEquals(2, cells.count { it.registered })
        assertEquals(5000000000L, cells.single { it.type.name == "NR" && it.registered }.cid)
        assertEquals(NetworkGeneration.G5, environmentNetworkGen(cells))
    }

    @Test fun missingNetworkIsNotGreenAndIwlanDoesNotMeanLte() {
        val cells = buildSimCells(record.cells, 33)
        val device = DeviceRadioState(NetworkGeneration.G4, "LTE", true, "46011")
        assertEquals(true, radioStatus(cells, 1, device).first)
        assertEquals(false, radioStatus(cells, 1, device.copy(operator = "46001")).first)
        assertNull(radioStatus(cells, 1, device.copy(operator = "")).first)
        assertEquals(NetworkGeneration.UNKNOWN, networkTypeGeneration(18))
    }

    @Test fun wifiMetadataSurvivesConfigAndPreservesSpaces() {
        val config = SimConfig(wifiScan = buildSimWifiScan(record.wifi))
        val saved = SimConfig.decode(config.encode()).wifiScan.single()
        assertEquals(ap.ssid, saved.ssid)
        assertEquals(radio, saved.radio)
        assertTrue(ap.summary().contains("80 MHz"))
        assertTrue(ap.summary().contains("Wi-Fi 6"))
    }

    @Test fun singleScanPresetKeepsMetadataOnlyForItsOwnAccessPoint() {
        val preset = WifiPreset("one", "Lab", ap.ssid, ap.bssid, scan = ap)
        assertEquals(5180, preset.spec.frequency)
        assertEquals(radio, preset.spec.radio)
        assertTrue(ap.summary().contains("信道 36"))
        assertNull(preset.copy(bssid = "02:22:33:44:55:99").spec.radio)
    }

    @Test fun legacyScansRemainReadable() {
        val old = SimConfig.JSON.decodeFromString(ScannedWifi.serializer(),
            """{"ssid":"","bssid":"00:00:00:11:22:33","rssi":-71,"frequency":2437}""")
        assertNull(buildSimWifiScan(listOf(old)).single().radio)
        assertEquals("01", buildSimCells(listOf(unicom), 33).single().mnc)
    }

    @Test fun globalStopResetsBothSatelliteSourcesButPreservesCount() {
        val settings = stopSatelliteSettings(Settings(gnss = true, satellites = 22))
        val runtime = stopRuntime(Runtime(enabled = true, gnssProfile = GnssProfile()))
        assertEquals(22, settings.satellites)
        assertFalse(SimConfig(active = runtime.enabled, gnss = settings.gnss, gnssProfile = runtime.gnssProfile).gnssOn)
    }
}
