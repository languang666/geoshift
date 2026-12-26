package app.geoshift.data

import app.geoshift.core.GnssProfile
import app.geoshift.core.LatLon
import app.geoshift.core.SimConfig
import app.geoshift.core.WifiRadio
import app.geoshift.core.primaryCell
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
    private val cbn = CellNetwork(7, 0, false, "46015", "46015", false)
    private val ct = CellNetwork(12, 1, true, "46011", "46011", false)
    private val mobileNr = unicom.copy(mnc = "00", channel = 627264, dbm = -71)
    private val unicomLte = telecom.copy(mnc = "01", dbm = -87)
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
            assertEquals(cell.toSpec()!!.copy(mnc = target.takeLast(2), broadcastPlmn = cell.mcc + cell.mnc), replay.first())
            assertEquals(neighbor.toSpec(), replay.last())
            val device = DeviceRadioState(environmentNetworkGen(replay), "LTE/NR", true, target)
            assertTrue(checkEnvironmentConsistency(replay, 0, device).isEmpty())
        }
    }

    @Test fun sharedNsaPairRemainsRegisteredOnOneSubscription() {
        val scanned = listOf(telecom, unicom).map(ct::tag)
        val cells = buildSimCells(scanned, 33)
        assertEquals(2, cells.size)
        assertTrue(cells.all { it.registered && it.mnc == "11" })
    }

    @Test fun missingOrConflictingSubscriptionCannotCreateNsa() {
        val nr = mobileNr.copy(dataOperator = true, replayPlmn = "46015")
        val lte = telecom.copy(mnc = "15")
        for ((first, second) in listOf(
            nr to lte,
            nr to lte.copy(dataOperator = true),
            nr.copy(subscriptionId = 7) to lte,
            nr.copy(subscriptionId = -1) to lte.copy(subscriptionId = -1),
            nr.copy(subscriptionId = 7, simSlotIndex = 0) to lte.copy(subscriptionId = 7, simSlotIndex = 1),
            nr.copy(subscriptionId = 7) to lte.copy(subscriptionId = 7, ambiguousSubscription = true),
        )) {
            val json = SimConfig.JSON.encodeToString(EnvironmentRecord.serializer(), record.copy(cells = listOf(second, first)))
            val cells = buildSimCells(SimConfig.JSON.decodeFromString(EnvironmentRecord.serializer(), json).cells, 36)
            assertEquals(nr.cid, cells.single { it.registered }.cid)
            assertEquals(lte.cid, cells.single { !it.registered }.cid)
        }
    }

    @Test fun sharedNsaUsesSameLteAnchorForStatusAndPlaybackEvenWhenNrIsStronger() {
        val scan = listOf(mobileNr, telecom.copy(mnc = "15")).map(cbn.copy(defaultData = true)::tag)
        val cells = buildSimCells(scan, 36)
        val device = DeviceRadioState(NetworkGeneration.G5, "5G NSA", true, "46015")
        for (order in listOf(cells, cells.reversed())) {
            assertEquals(telecom.cid, order.primaryCell()?.cid)
            assertEquals("00", order.single { it.type.name == "NR" }.identityMnc)
            assertEquals(NetworkGeneration.G5, environmentNetworkGen(order))
            assertEquals(true to "网络一致 · 5G · 46015", radioStatus(order, 0, device))
            val mismatch = checkEnvironmentConsistency(order, 0, device.copy(operator = "46011")).single()
            assertFalse(mismatch.detail.contains("46000"))
        }
    }

    @Test fun oldReplayPlmnKeepsBroadcastButWhitespaceIsNotASharedNetwork() {
        val old = SimConfig.JSON.decodeFromString(ScannedCell.serializer(),
            """{"type":"LTE","registered":true,"cid":321,"mcc":"460","mnc":"01","replayPlmn":"46011"}""")
        assertEquals("46001", old.toSpec()!!.broadcastPlmn)
        assertEquals("11", old.toSpec()!!.mnc)
        assertEquals("", old.copy(mnc = " 01 ").toSpec()!!.broadcastPlmn)
        assertEquals("", old.copy(registeredPlmn = "46015").toSpec()!!.broadcastPlmn)
    }

    @Test fun legacyCbnRecordKeepsMobileIdentityAndCbnRegistrationThroughReplay() {
        val old = SimConfig.JSON.decodeFromString(ScannedCell.serializer(),
            """{"type":"NR","mcc":"460","mnc":"00","registered":true,"cid":456,"dataOperator":true,"replayPlmn":"46015"}""")
        assertEquals("广播 46000 · 注册 46015", old.subscriptionLabel)
        val cells = buildSimCells(listOf(unicomLte.copy(replayPlmn = "46011"), old), 36)
        val replay = SimConfig.decode(SimConfig(cells = cells).encode()).cells
        val serving = replay.single { it.registered }
        assertEquals("46000", serving.mcc + serving.identityMnc)
        assertEquals("46015", serving.mcc + serving.mnc)
        assertEquals("01", replay.single { !it.registered }.identityMnc)
        val device = DeviceRadioState(NetworkGeneration.G5, "5G NR", true, "46015")
        assertTrue(checkEnvironmentConsistency(replay, 0, device).isEmpty())
        val changed = checkEnvironmentConsistency(replay, 0, device.copy(operator = "46000"))
        assertEquals(ConsistencyKind.OPERATOR, changed.single().kind)
    }

    @Test fun partialRefreshDropsOnlyUnattributedCopiesOfKnownCells() {
        val neighbor = unicomLte.copy(registered = false, cid = 333)
        val fresh = listOf(ct.tag(unicomLte), ct.tag(neighbor))
        val other = ct.copy(subscriptionId = 7, slotIndex = 0, defaultData = false)
        val cached = listOf(unicomLte.copy(dbm = -55), neighbor, neighbor.copy(cid = 444))
            .fromRadioCache(listOf(ct, other))
        val merged = consolidateCells(fresh + cached)
        assertEquals(listOf(321L, 333L, 444L), merged.map { it.cid })
        assertEquals(-87, merged.first().dbm)
        assertEquals(2, consolidateCells(listOf(ct.tag(neighbor), other.tag(neighbor), cached[1])).size)
    }

    @Test fun knownNeighborCannotHideAnUnattributedServingCell() {
        val other = ct.copy(subscriptionId = 7, slotIndex = 0, defaultData = false)
        val neighbor = unicomLte.copy(registered = false)
        val cached = listOf(unicomLte, neighbor).fromRadioCache(listOf(ct, other))
        val freshNeighbor = other.tag(neighbor)
        for (rows in listOf(cached + freshNeighbor, listOf(freshNeighbor) + cached)) {
            val merged = consolidateCells(rows)
            assertEquals(listOf(cached.first(), freshNeighbor), merged)
            assertTrue(buildSimCells(merged, 36).single().registered)
        }
        assertEquals(listOf(ct.tag(unicomLte)), consolidateCells(cached + ct.tag(unicomLte)))
    }

    @Test fun incompleteRefreshKeepsEachSimsServingEvidenceUntilItsOwnExpiry() {
        val history = RecentServing()
        val other = ct.copy(subscriptionId = 7, slotIndex = 0, defaultData = false)
        val networks = listOf(ct, other)
        val rows = listOf(unicomLte, unicom)
        val dataCells = rows.map(ct::tag)
        val secondary = other.tag(telecom.copy(cid = 899))
        history.record(12, dataCells, 1_000)
        history.record(7, listOf(secondary), 2_000)
        history.record(12, emptyList(), 8_000)
        history.record(12, listOf(ct.tag(unicomLte.copy(registered = false))), 9_000)
        val replacement = secondary.copy(cid = 900)
        history.record(7, listOf(replacement), 10_000)

        val recent = history.snapshot(31_000)
        assertEquals((dataCells + replacement).toSet(), recent.toSet())
        assertEquals(NetworkGeneration.G5, currentNetworkGen(13, 13, networks, rows, recent))
        assertEquals(listOf(replacement), history.snapshot(31_001))
        assertEquals(NetworkGeneration.UNKNOWN, currentNetworkGen(13, 13, networks, rows, history.snapshot(31_002)))
        assertTrue(history.snapshot(40_001).isEmpty())
    }

    @Test fun ambiguousCacheCannotCreateNsaAfterSaving() {
        val other = ct.copy(subscriptionId = 7, slotIndex = 0, defaultData = false)
        val rows = listOf(unicomLte, unicom)
        for (networks in listOf(listOf(ct, other), listOf(ct.copy(slotIndex = null)), emptyList())) {
            val cached = rows.fromRadioCache(networks)
            val json = SimConfig.JSON.encodeToString(EnvironmentRecord.serializer(), record.copy(cells = cached))
            val saved = SimConfig.JSON.decodeFromString(EnvironmentRecord.serializer(), json)
            assertEquals(1, buildSimCells(saved.cells, 36).count { it.registered })
        }
        assertEquals(2, buildSimCells(rows.fromRadioCache(listOf(ct)), 36).count { it.registered })
    }

    @Test fun unknownCidDoesNotOutrankWeakerIdentifiedServingCell() {
        val invalid = telecom.copy(cid = -1, dbm = -50)
        assertEquals(telecom.cid, buildSimCells(listOf(invalid, telecom), 36).first().cid)
    }

    @Test fun sameCarrierNsaNeedsEvidenceFromTheCurrentDataSubscription() {
        val other = ct.copy(subscriptionId = 7, slotIndex = 0, defaultData = false)
        val networks = listOf(ct, other)
        val rows = listOf(unicomLte, unicom)
        val same = rows.map(ct::tag)
        val split = listOf(ct.tag(unicomLte), other.tag(unicom))
        assertEquals(NetworkGeneration.G5, currentNetworkGen(13, 13, networks, rows, same))
        assertEquals(NetworkGeneration.G4, currentNetworkGen(13, 13, networks, rows, split))
        assertEquals(NetworkGeneration.UNKNOWN, currentNetworkGen(13, 13, networks, rows))
        assertEquals(NetworkGeneration.UNKNOWN, currentNetworkGen(0, 13, networks, rows))
        assertEquals(NetworkGeneration.UNKNOWN, currentNetworkGen(13, 13, networks, rows, same + other.tag(unicom)))
        assertEquals(NetworkGeneration.UNKNOWN, currentNetworkGen(13, 13, networks, rows, same.map { it.copy(cid = 999) }))
        val switched = listOf(ct.copy(defaultData = false), other.copy(defaultData = true))
        assertEquals(NetworkGeneration.UNKNOWN, currentNetworkGen(13, 13, switched, rows, same))
        assertEquals(NetworkGeneration.G5, currentNetworkGen(20, 13, networks, rows))
    }

    @Test fun missingDataSubscriptionFallsBackWithoutCombiningDifferentSims() {
        val noDefault = listOf(cbn, ct.copy(defaultData = false))
        assertEquals(NetworkGeneration.G4, currentNetworkGen(13, 0, noDefault, listOf(unicomLte, mobileNr)))
        assertEquals(NetworkGeneration.G4, currentNetworkGen(0, 0, noDefault, listOf(unicomLte)))
        assertEquals(NetworkGeneration.UNKNOWN, currentNetworkGen(0, 0, noDefault, listOf(unicomLte, mobileNr)))
        assertEquals(NetworkGeneration.G3, currentNetworkGen(0, 3, emptyList(), emptyList()))
        assertEquals(NetworkGeneration.G4, currentNetworkGen(0, 0, listOf(ct.copy(slotIndex = null)), listOf(unicomLte)))
        assertEquals(NetworkGeneration.G4, currentNetworkGen(13, 13, listOf(ct, cbn), listOf(unicomLte, mobileNr)))
    }

    @Test fun dualSimPrefersWeakerDataSimAndPreservesBothBroadcastsAcrossBackup() {
        val neighbor = unicomLte.copy(registered = false, cid = 333)
        val scan = consolidateCells(listOf(cbn.tag(mobileNr), ct.tag(unicomLte), ct.tag(neighbor)))
        val saved = Backup.exportEnvironments(listOf(record.copy(cells = scan)), setOf(record.id))
        val cells = SimConfig.JSON.decodeFromString(Backup.V3.serializer(), saved).environments.single().cells
        assertEquals(scan, cells)
        assertEquals(listOf(12, 7, 12), cells.map { it.subscriptionId })
        assertEquals(listOf(1, 0, 1), cells.map { it.simSlotIndex })
        assertEquals(listOf("01", "00", "01"), cells.map { it.mnc })
        assertEquals(listOf("46011", "46015", "46011"), cells.map { it.registeredPlmn })
        assertTrue(cells.first().subscriptionLabel.contains("SIM 2 · 默认数据卡"))
        val replay = buildSimCells(cells.reversed(), 36)
        val primary = replay.single { it.registered }
        assertEquals(primary, replay.first())
        assertEquals("11", primary.mnc)
        assertEquals("46001", primary.broadcastPlmn)
        assertEquals("00", replay.single { it.cid == mobileNr.cid }.mnc)
        assertEquals(neighbor.toSpec(), replay.last())
        val device = DeviceRadioState(NetworkGeneration.G4, "4G LTE", true, "46011")
        assertEquals(true, radioStatus(replay, 0, device).first)
        val warning = checkEnvironmentConsistency(replay, 0, device.copy(operator = "46001")).single()
        assertEquals(ConsistencyKind.OPERATOR, warning.kind)
        assertTrue(warning.detail.contains("小区广播 46001，模拟注册网 46011"))
    }

    @Test fun switchingDataSimToCbnUsesMobileBroadcastAndKeepsRealMismatches() {
        val scan = listOf(ct.copy(defaultData = false).tag(unicomLte),
            cbn.copy(defaultData = true).tag(mobileNr.copy(dbm = -110)))
        val replay = buildSimCells(scan, 36)
        val primary = replay.single { it.registered }
        assertEquals("15", primary.mnc)
        assertEquals("46000", primary.broadcastPlmn)
        val device = DeviceRadioState(NetworkGeneration.G5, "5G NR", true, "46015")
        assertTrue(checkEnvironmentConsistency(replay, 0, device).isEmpty())
        assertEquals(false, radioStatus(replay, 0, device.copy(operator = "46011")).first)
        assertEquals("00", cbn.copy(roaming = true).tag(mobileNr).replayMnc)
        assertEquals("00", cbn.copy(network = "").tag(mobileNr).replayMnc)
        assertEquals("00", cbn.copy(network = "46011").tag(mobileNr).replayMnc)
        assertEquals("00", cbn.tag(mobileNr.copy(type = "GSM")).replayMnc)
        assertEquals("00", cbn.copy(sim = "46000", network = "46000").tag(mobileNr.copy(mnc = "15")).replayMnc)
        val draft = CellDraft.scanned("广电", scan.last())
        assertEquals("46000", draft.build().broadcastPlmn)
        assertEquals("", draft.copy(mnc = "11").build().broadcastPlmn)
    }

    @Test fun sameCarrierDoesNotMixMeasurementsOrCreateCrossSimNsa() {
        val other = ct.copy(subscriptionId = 7, slotIndex = 0, defaultData = false)
        val first = other.tag(telecom.copy(dbm = -65, timingAdvance = 12))
        val data = ct.tag(telecom)
        val both = consolidateCells(listOf(first, data))
        assertEquals(2, both.size)
        assertEquals(data.toSpec(), buildSimCells(both, 36).single())
        val nr = telecom.copy(type = "NR", cid = 222, dbm = -60)
        val separate = buildSimCells(listOf(other.tag(nr), data), 36)
        assertEquals(telecom.cid, separate.single { it.registered }.cid)
        assertEquals(2, buildSimCells(listOf(ct.tag(nr), data), 36).count { it.registered })
    }

    @Test fun mixedRadioCacheOnlyAssignsUnambiguousServingCells() {
        val neighbor = mobileNr.copy(registered = false)
        val cached = listOf(mobileNr, unicomLte, neighbor).fromRadioCache(listOf(cbn, ct))
        assertEquals(listOf(7, 12, null), cached.map { it.subscriptionId })
        val types = cached.filter { it.registered && it.dataOperator }.mapNotNull { it.toSpec()?.type }
        assertEquals(NetworkGeneration.G4, resolveDeviceNetworkGen(13, 13, types))
        val ambiguous = listOf(unicomLte).fromRadioCache(listOf(ct, ct.copy(subscriptionId = 7, defaultData = false)))
        assertNull(ambiguous.single().subscriptionId)
        assertEquals("01", ambiguous.single().replayMnc)
        val unknownSlots = listOf(mobileNr, telecom, neighbor).fromRadioCache(listOf(ct.copy(slotIndex = null)))
        assertTrue(unknownSlots.all { it.subscriptionId == null })
        assertEquals(telecom.cid, buildSimCells(unknownSlots, 36).first().cid)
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
        val cells = buildSimCells(listOf(unicom, ct.tag(telecom), ct.tag(nr)), 33)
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
