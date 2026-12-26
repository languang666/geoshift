package app.geoshift.data

import app.geoshift.core.*
import app.geoshift.xposed.Fakes
import org.junit.Assert.*
import org.junit.Test

class CellDraftTest {
    private val full = CellDraft(area = "42", cid = "12345", pci = "8", ta = "0")
    private val neighbor = CellDraft(serving = false, channel = "38400", pci = "22", dbm = "-101")
    private fun preset(c: CellSpec) = CellPreset(c.channel.toString(), "测试", c)

    @Test fun minimalNeighborCanBeSavedAndGroupedButNotPromoted() {
        val n = neighbor.build()
        assertFalse(n.registered)
        assertEquals(-1L, n.cid)
        assertEquals(-1, n.area)
        assertTrue(n.mcc.isEmpty() && n.mnc.isEmpty())
        assertNull(n.timingAdvance)
        assertNull(n.bandwidthKhz)
        assertEquals(n, CellDraft("邻区", n).build())
        val cells = cellGroup(listOf(preset(full.build()), preset(n)), 35)
        assertEquals(listOf(true,false), cells.map { it.registered })
        assertEquals(cells, SimConfig.decode(SimConfig(cells = cells).encode()).cells)
        assertThrows(UserError::class.java) { cellGroup(listOf(preset(n)), 35) }
        assertThrows(UserError::class.java) { neighbor.copy(serving = true).build() }
    }

    @Test fun newNeighborSuggestsUnusedPciOnServingChannel() {
        val main = full.copy(channel = "38400", pci = "0").build()
        val taken = neighbor.copy(pci = "1").build()
        val suggested = CellDraft.manual(listOf(main, taken)).neighborTemplate!!
        assertEquals(38400, suggested.channel)
        assertEquals(2, suggested.pci)
        assertEquals(-95, suggested.dbm)
        assertEquals(suggested, CellDraft(source = suggested).build())
        assertNull(suggested.timingAdvance)
        assertEquals("", suggested.mcc)
    }

    @Test fun onlyActiveCellsCanSupplyAnNsaAnchor() {
        val lte = full.build()
        val nr = lte.copy(type = CellType.NR, channel = 627264)
        val presets = listOf(lte.copy(channel = 38400))
        assertEquals(nr.channel, CellDraft.manual(listOf(nr), presets).neighborTemplate!!.channel)
        assertEquals(lte.channel, CellDraft.manual(listOf(nr, lte), presets).neighborTemplate!!.channel)
        assertEquals(38400, CellDraft.manual(listOf(nr.copy(registered = false)), presets).neighborTemplate!!.channel)
    }

    @Test fun partialNeighborCannotDuplicateServingRadio() {
        val duplicate = neighbor.copy(channel = full.channel, pci = full.pci).build()
        assertThrows(UserError::class.java) { cellGroup(listOf(preset(full.build()), preset(duplicate)), 35) }
    }

    @Test fun radioInputsAreValidatedAndZeroIsNotMissing() {
        assertEquals(0, neighbor.copy(channel = "0", pci = "0").build().channel)
        assertEquals(0, full.build().timingAdvance)
        assertNull(full.copy(ta = "").build().timingAdvance)
        for (d in listOf(neighbor.copy(channel = ""), neighbor.copy(pci = "504"),
            neighbor.copy(dbm = "1"), full.copy(ta = "1283"), full.copy(cid = "-1"))) {
            assertThrows(UserError::class.java) { d.build() }
        }
        assertEquals(37, neighbor.changeType(CellType.GSM).copy(pci = "").build().channel)
        assertEquals(1007, neighbor.changeType(CellType.NR).copy(pci = "1007").build().pci)
    }

    @Test fun capturedIdentityIsNotInventedOrLost() {
        val original = ScannedCell("LTE", "460", "01", 123, 32, 15, 1850, -88, false, bandwidthKhz = 10000)
        assertEquals(original.toSpec(), CellDraft.scanned("邻区", original).build())
        val partial = original.copy(mcc = "", mnc = "", cid = null, area = null)
        assertEquals(partial.toSpec(), CellDraft.scanned("邻区", partial).build())
        val old = full.build().copy(bandwidthKhz = null)
        assertEquals(old, CellDraft("旧预设", old).build())
    }

    @Test fun paddedRadioInputsPreserveSharedIdentityAndBandwidth() {
        val shared = full.build().copy(mnc = "11", broadcastPlmn = "46001", bandwidthKhz = 10000)
        val draft = CellDraft(source = shared)
        val padded = draft.copy(channel = " 1850 ", pci = " 8 ", mcc = " 460 ", mnc = " 11 ")
        assertEquals(draft.widths, padded.widths)
        assertEquals(shared, padded.build())
        val neighbor = padded.copy(serving = false).build()
        assertEquals(shared.withRegistration(false), neighbor)
        assertEquals(neighbor, CellDraft(source = neighbor, channel = " 1850 ").build())
        assertEquals(-1L, padded.copy(serving = false, pci = " 9 ").build().cid)
    }

    @Test fun lteChannelDrivesBandFrequencyAndDuplex() {
        assertEquals("B3 · 1870 MHz · FDD", CellType.LTE.radioAt(1850)?.label())
        assertEquals("B39 · 1895 MHz · TDD", CellType.LTE.radioAt(38400)?.label())
        assertEquals("B41 · 2596 MHz · TDD", CellType.LTE.radioAt(40650)?.label())
        assertEquals(2110000, CellType.LTE.radioAt(0)?.khz)
        assertNull(CellType.LTE.radioAt(5000))
        assertEquals(10000, full.copy(channel = "2500").build().bandwidthKhz)
        assertEquals(1400, full.copy(bandwidth = 1400).build().bandwidthKhz)
    }

    @Test fun otherTechnologiesUseTheirOwnRaster() {
        assertEquals("3509.76 MHz · TDD", CellType.NR.radioAt(633984)?.label())
        assertEquals(24250080, CellType.NR.radioAt(2016667)?.khz)
        assertNull(CellType.NR.radioAt(3279166))
        assertEquals(942400, CellType.GSM.radioAt(37)?.khz)
        assertNull(CellType.GSM.radioAt(600))
        assertNull(full.changeType(CellType.GSM).build().bandwidthKhz)
    }

    private class State {
        var mChannelNumber = 99
        var mCellBandwidths = intArrayOf(123)
    }

    @Test fun serviceStateMatchesPresetAndClearsStaleWidths() {
        val state = State()
        val primary = full.copy(channel = "38400", bandwidth = 15000).build()
        Fakes.applyServingRadio(state, primary)
        assertEquals(38400, state.mChannelNumber)
        assertArrayEquals(intArrayOf(15000), state.mCellBandwidths)
        Fakes.applyServingRadio(state, full.changeType(CellType.NR).build())
        assertArrayEquals(intArrayOf(100000), state.mCellBandwidths)
        Fakes.applyServingRadio(state, primary.copy(bandwidthKhz = null))
        assertTrue(state.mCellBandwidths.isEmpty())
    }
}
