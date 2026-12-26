package app.geoshift.data

import app.geoshift.core.CellSpec
import app.geoshift.core.CellType
import app.geoshift.core.bandwidthOptions
import app.geoshift.core.primaryCell
import app.geoshift.core.validTa
import app.geoshift.core.radioAt

/** Blank neighbor identifiers stay unknown. Zero is a valid PCI, channel or TA. */
internal data class CellDraft(
    val name: String = "",
    val source: CellSpec = CellSpec(mcc = "460", mnc = "00", channel = 1850, bandwidthKhz = 20000),
    val type: CellType = source.type,
    val serving: Boolean = source.registered,
    val mcc: String = source.mcc,
    val mnc: String = source.mnc,
    val area: String = source.area.takeIf { it >= 0 }?.toString().orEmpty(),
    val cid: String = source.cid.takeIf { it >= 0 }?.toString().orEmpty(),
    val pci: String = source.pci.takeIf { it >= 0 }?.toString().orEmpty(),
    val channel: String = source.channel.takeIf { it >= 0 }?.toString().orEmpty(),
    val dbm: String = source.dbm.toString(),
    val bandwidth: Int? = source.bandwidthKhz,
    val ta: String = source.timingAdvance?.toString().orEmpty(),
    val neighborTemplate: CellSpec? = null,
) {
    fun changeType(next: CellType): CellDraft {
        if (next == type) return this
        val ch = when (next) { CellType.NR -> 633984; CellType.GSM -> 37; else -> 1850 }
        return copy(type = next, channel = ch.toString(), ta = "",
            bandwidth = next.bandwidthOptions(ch).lastOrNull(), pci = "0")
    }

    val channelNumber = channel.trim().toIntOrNull()
    val widths get() = type.bandwidthOptions(channelNumber ?: -1)
    val selectedWidth get() = when {
        bandwidth == null -> null
        source.type == type && source.channel == channelNumber && source.bandwidthKhz == bandwidth -> bandwidth
        else -> widths.lastOrNull { it <= bandwidth } ?: widths.firstOrNull()
    }

    val broadcastPlmn: String
        get() = if (serving && type == source.type && cid.trim().toLongOrNull() == source.cid &&
            mcc.trim() == source.mcc && mnc.trim() == source.mnc) source.validBroadcast else ""

    fun build(): CellSpec {
        fun number(value: String, label: String): Int =
            value.trim().toIntOrNull()?.takeIf { it >= 0 } ?: fail("请填写有效的$label。")
        val frequency = channelNumber?.takeIf { it >= 0 } ?: fail("请填写有效的频点。")
        val physicalId = if (type == CellType.GSM) 0 else number(pci, "PCI")
        val preserve = !serving && source.type == type && (!source.registered ||
            (source.validBroadcast.isNotEmpty() && frequency == source.channel && physicalId == source.pci))
        val timing = if (!serving || ta.isBlank()) null else
            type.validTa(number(ta, "TA")) ?: fail("TA 超出 $type 范围。")
        val id = when {
            !serving -> if (preserve) source.cid else -1L
            else -> cid.trim().toLongOrNull() ?: fail("请填写小区识别码。")
        }
        val cell = CellSpec(
            type = type, registered = serving,
            mcc = if (serving) mcc.trim() else if (preserve) source.mcc else "",
            mnc = if (serving) mnc.trim() else if (preserve) source.withRegistration(false).mnc else "",
            area = if (serving) number(area, "区域码") else if (preserve) source.area else -1,
            cid = id, pci = physicalId, channel = frequency,
            dbm = dbm.trim().toIntOrNull() ?: fail("请填写信号强度。"),
            bandwidthKhz = if (serving) selectedWidth else if (preserve && frequency == source.channel) source.bandwidthKhz else null,
            timingAdvance = timing, quality = source.quality.takeIf { type == source.type },
            broadcastPlmn = broadcastPlmn,
        )
        Validate.cell(cell)
        return cell
    }

    companion object {
        /** Prefer the running serving frequency, then a saved primary. All suggestions are editable. */
        fun manual(current: List<CellSpec>, presets: List<CellSpec> = emptyList()): CellDraft {
            // 收藏模板不参与当前网络的 NSA 锚点判断，只在没有可用主小区时提供参考。
            val main = (listOfNotNull(current.primaryCell()) + presets).firstOrNull { it.registered && it.channel >= 0 &&
                it.type in listOf(CellType.LTE, CellType.NR, CellType.GSM) } ?: CellDraft().source
            val used = (current + presets).filter { it.type == main.type }
            val gsm = main.type == CellType.GSM
            val channel = if (!gsm) main.channel else
                ((main.channel + 1)..1023).firstOrNull { ch -> CellType.GSM.radioAt(ch) != null && used.none { it.channel == ch } } ?: -1
            val taken = (used + main).filter { it.channel == channel }.mapTo(hashSetOf()) { it.pci }
            val pci = if (gsm) 0 else (0..Validate.maxPci(main.type)).firstOrNull { it !in taken } ?: -1
            return CellDraft(neighborTemplate = CellSpec(type = main.type, registered = false,
                channel = channel, pci = pci, dbm = (main.dbm - 10).coerceIn(Validate.dbmRange(main.type))))
        }

        fun scanned(name: String, c: ScannedCell): CellDraft {
            val spec = c.toSpec() ?: fail("该小区缺少可用的识别信息。")
            if (spec.type !in listOf(CellType.LTE, CellType.GSM, CellType.NR))
                fail("该制式仅支持通过扫描面板「模拟全部」回放。")
            return CellDraft(name, spec)
        }
    }
}
