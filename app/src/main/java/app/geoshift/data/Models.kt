package app.geoshift.data

import app.geoshift.core.CellSignalSample
import app.geoshift.core.CellSpec
import app.geoshift.core.CellType
import app.geoshift.core.CellQuality
import app.geoshift.core.carrierName
import app.geoshift.core.chinaMobileMncs
import app.geoshift.core.sharedPlmn
import app.geoshift.core.validBandwidth
import app.geoshift.core.radioAt
import app.geoshift.core.mhz
import app.geoshift.core.validTa
import app.geoshift.core.Geo
import app.geoshift.core.GnssProfile
import app.geoshift.core.LatLon
import app.geoshift.core.Repeat
import app.geoshift.core.RouteAnchor
import app.geoshift.core.RoutePlan
import app.geoshift.core.WifiRadio
import app.geoshift.core.WifiSpec
import app.geoshift.map.MapSource
import kotlinx.serialization.Serializable
import java.util.Locale

/** User-facing message for a rejected operation. */
class UserError(message: String) : Exception(message)

fun fail(message: String): Nothing = throw UserError(message)

/** How simulated locations reach apps. */
enum class Backend(val label: String) {
    /** Android test providers ("模拟位置信息应用"); no root or Xposed. */
    MOCK("系统模拟位置"),
    /** System-wide hooks through an Xposed framework (libxposed API 101+). */
    XPOSED("Xposed 系统模块"),
}

enum class SpeedMode(val label: String, val metresPerSecond: Double) {
    WALK("步行", 1.4), RUN("跑步", 3.0), BIKE("骑行", 6.0), DRIVE("驾车", 13.9), FLY("飞行", 50.0)
}

/** How a route section between two tapped points is drawn. [road]: snapped to real roads. */
enum class RoadProfile(val label: String, val road: Boolean, val osrm: String) {
    /** Pure hand-picked path: the tapped points joined by straight lines, no road service. */
    STRAIGHT("手选", false, ""),
    FOOT("步行", true, "foot"),
    RUN("跑步", true, "foot"),
    BIKE("骑行", true, "bike"),
    CAR("驾车", true, "car"),
    /** Straight lines between the tapped points, played at flying speed. */
    FLY("飞行", false, "");

    /** Playback speed that suits a route drawn this way. */
    val speed: SpeedMode? get() = when (this) {
        FOOT -> SpeedMode.WALK; RUN -> SpeedMode.RUN; BIKE -> SpeedMode.BIKE; CAR -> SpeedMode.DRIVE; FLY -> SpeedMode.FLY; STRAIGHT -> null
    }
}

enum class VisualStyle(val label: String) {
    AURORA("流光"), FOREST("森屿"), SUNSET("暮霞"), ORBIT("星夜"),
}

enum class ThemeMode(val label: String) { SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色") }

@Serializable
data class Settings(
    val backend: Backend = Backend.MOCK,
    val privacyAccepted: Boolean = false,
    /** Reporting interval, ms. */
    val interval: Int = 1000,
    val speedMode: SpeedMode = SpeedMode.WALK,
    val speedMultiplier: Double = 1.0,
    /** User-set ground speed in km/h; 0 = use [speedMode] × [speedMultiplier]. */
    val customSpeedKmh: Double = 0.0,
    /** Routes: intersections slow down at random and some stop for a red light. */
    val trafficLights: Boolean = true,
    val accuracy: Double = 5.0,
    val autoAltitude: Boolean = true,
    val altitude: Double = 0.0,
    val jitter: Boolean = false,
    /** Test providers: keep reporting while standing still (some apps stop listening otherwise). */
    val keepReporting: Boolean = true,
    /** Test providers: report each fix twice (helps apps that drop the first one). */
    val doubleReport: Boolean = false,
    /** Xposed: hide the real Wi-Fi, cells, satellites and BLE beacons while simulating. */
    val hideEnvironment: Boolean = true,
    val gnss: Boolean = false,
    val satellites: Int = 12,
    /** Xposed: only these apps see the simulation. */
    val onlySelected: Boolean = false,
    val packages: List<String> = emptyList(),
    val appPoints: Map<String, LatLon> = emptyMap(),
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val visualStyle: VisualStyle = VisualStyle.AURORA,
    val haptics: Boolean = true,
    val mapSource: MapSource = MapSource.AMAP,
    val roadProfile: RoadProfile = RoadProfile.STRAIGHT,
    val searchHistory: List<String> = emptyList(),
    val fixedBearing: Int? = null,
    val tabBarGlass: Boolean = true,
    val lowPerformanceMode: Boolean = false,
    /** Floating joystick engages direction lock after holding one heading for [joystickLockSeconds]. */
    val joystickSizeDp: Int = 172,
    val joystickOpacity: Int = 100,
    val joystickDock: Boolean = false,
    val joystickAutoLock: Boolean = true,
    val joystickLockSeconds: Int = 3,
    /** Background automatic environment recording thresholds & quota. */
    val autoCaptureIntervalSec: Int = 60,
    val autoCaptureDistanceMeters: Int = 100,
    val autoCaptureMaxRecords: Int = 200,
    /** Render saved / auto-captured environment markers on the map canvas. */
    val showEnvironmentMarkers: Boolean = true,
) {
    val xposed get() = backend == Backend.XPOSED
    val tabBarGlassEnabled get() = tabBarGlass && !lowPerformanceMode
    val hapticsEnabled get() = haptics && !lowPerformanceMode
    /** Ground speed: the custom speed when set, otherwise the movement mode and multiplier, m/s. */
    val speed get() = if (customSpeedKmh > 0) customSpeedKmh / 3.6 else speedMode.metresPerSecond * speedMultiplier.coerceIn(0.01, 1000.0)
    val customSpeed get() = customSpeedKmh > 0
    /** Short label for the current speed: the mode, or "32 km/h" when custom. */
    val speedLabel get() = if (customSpeed) "${formatKmh(customSpeedKmh)} km/h" else speedMode.label
}

enum class SimMode { POINT, ROUTE }

/** The simulation as it stands. Nothing keeps running across an app process restart. */
@Serializable
data class Runtime(
    val enabled: Boolean = false,
    val simulationStartedAt: Long = 0L,
    val paused: Boolean = false,
    val mode: SimMode = SimMode.POINT,
    val position: LatLon = LatLon(39.9042, 116.4074),
    /** Whether a virtual point is currently pinned on the map (false after clearing the simulated point). */
    val positionSet: Boolean = true,
    val bearing: Double = 0.0,
    val speed: Double = 0.0,
    val routeId: String = "",
    val routeName: String = "",
    val repeat: Repeat = Repeat.ONCE,
    /** Set while a route plays (see RoutePlan). */
    val anchor: RouteAnchor? = null,
    val progress: Double = 0.0,
    val routeIndex: Int = 0,
    val joystick: Boolean = false,
    val error: String = "",
    val wifiEnabled: Boolean = false,
    val wifi: WifiSpec? = null,
    val wifiScan: List<WifiSpec> = emptyList(),
    val wifiPresetId: String = "",
    val cellEnabled: Boolean = false,
    val cells: List<CellSpec> = emptyList(),
    val cellPresetId: String = "",
    val environmentName: String = "",
    val gnssProfile: GnssProfile? = null,
    val noiseSeed: Long = 0,
    val autoElevation: Double? = null,
    val autoElevationPoint: LatLon? = null,
    val routeElevations: List<Int> = emptyList(),
    val routeElevationHash: String = "",
    val autoCapture: Boolean = false,
    val autoCaptureCount: Int = 0,
    val autoCaptureLastAt: Long = 0L,
) {
    val routeMode get() = mode == SimMode.ROUTE
    /** Played to the end and holding there; "continue" then starts again. */
    val routeFinished get() = routeMode && paused && repeat == Repeat.ONCE && progress >= 0.999
}

// ---- Records ------------------------------------------------------------------------------------

interface Record {
    val id: String
    val name: String
    val createdAt: Long
}

@Serializable
data class SavedPlace(
    override val id: String,
    override val name: String,
    val position: LatLon,
    val address: String = "",
    override val createdAt: Long = System.currentTimeMillis(),
    val tags: List<String> = emptyList(),
) : Record

@Serializable
data class SavedRoute(
    override val id: String,
    override val name: String,
    /** What playback follows. */
    val points: List<LatLon>,
    /** The tapped points of a road route. */
    val waypoints: List<LatLon> = emptyList(),
    val profile: RoadProfile = RoadProfile.STRAIGHT,
    override val createdAt: Long = System.currentTimeMillis(),
    val tags: List<String> = emptyList(),
    val stages: List<app.geoshift.core.RouteStage> = emptyList(),
) : Record {
    val length by lazy { Geo.routeLength(points) }
    // The engine keeps a bounded LRU. A saved record must not pin every plan ever opened.
    @kotlinx.serialization.Transient private var cachedPlan: java.lang.ref.WeakReference<RoutePlan>? = null
    val playback: RoutePlan
        @Synchronized get() = cachedPlan?.get() ?: RoutePlan(id, points, stages).also {
            cachedPlan = java.lang.ref.WeakReference(it)
        }
    val waypointCount get() = if (profile.road && waypoints.isNotEmpty()) waypoints.size else points.size
}

@Serializable
data class WifiPreset(
    override val id: String,
    override val name: String,
    val ssid: String,
    val bssid: String,
    override val createdAt: Long = System.currentTimeMillis(),
    val scan: ScannedWifi? = null,
) : Record {
    val spec get() = scan?.takeIf { it.ssid == ssid && it.bssid.equals(bssid, true) }
        ?.let { buildSimWifiScan(listOf(it)).firstOrNull() } ?: WifiSpec(ssid, bssid.lowercase())
}

@Serializable
data class CellPreset(
    override val id: String,
    override val name: String,
    val cell: CellSpec,
    override val createdAt: Long = System.currentTimeMillis(),
) : Record

/** One access point from a real scan. */
@Serializable
data class ScannedWifi(
    val ssid: String,
    val bssid: String,
    val rssi: Int,
    val frequency: Int,
    val radio: WifiRadio? = null,
) {
    fun summary(): String = buildList {
        add("$rssi dBm")
        add("$frequency MHz")
        val channel = when (frequency) {
            2484 -> 14
            5935 -> 2
            in 2412..2472 -> (frequency - 2407) / 5
            in 4910..4980 -> (frequency - 4000) / 5
            in 5005..5895 -> (frequency - 5000) / 5
            in 5955..7115 -> (frequency - 5950) / 5
            else -> null
        }
        if (channel != null) add("信道 $channel")
        val info = radio ?: return@buildList
        info.width?.let { listOf("20", "40", "80", "160", "80+80", "320").getOrNull(it) }
            ?.let { add("带宽 $it MHz") }
        val centers = listOf(info.center0, info.center1).filter { it in 2400..7125 }.distinct()
        if (centers.isNotEmpty()) add("中心频率 ${centers.joinToString(" / ")} MHz")
        when (info.standard) {
            1 -> add("802.11${info.legacyMode ?: "a/b/g"}")
            4 -> add("Wi-Fi 4 (802.11n)")
            5 -> add("Wi-Fi 5 (802.11ac)")
            6 -> add("Wi-Fi 6 (802.11ax)")
            7 -> add("802.11ad")
            8 -> add("Wi-Fi 7 (802.11be)")
        }
        if (info.neighborReport) add("802.11k 邻居报告")
        if (info.bssTransition) add("802.11v BSS 转换")
        if (info.responder80211mc == true) add("802.11mc 测距")
        info.capabilities?.takeIf { it.isNotBlank() }?.let { add(it.take(512)) }
    }.joinToString(" · ")
}

/** One cell from a real scan, preserving both serving cells and partial neighbor cells. */
@Serializable
data class ScannedCell(
    val type: String,
    val mcc: String = "",
    val mnc: String = "",
    val cid: Long? = null,
    val area: Int? = null,
    val pci: Int? = null,
    val channel: Int? = null,
    val dbm: Int = -85,
    val registered: Boolean = false,
    val dataOperator: Boolean = false,
    // Captured separately so the original cell PLMN survives export and SIM changes.
    val replayPlmn: String = "",
    /** LTE downlink bandwidth in kHz. */
    val bandwidthKhz: Int? = null,
    /** Native TA index for LTE/GSM, microseconds for NR. Zero is a valid measurement. */
    val timingAdvance: Int? = null,
    val quality: CellQuality? = null,
    // 仅记录采集时的订阅和卡槽，不保存手机号或 SIM 序列号。
    val subscriptionId: Int? = null,
    val simSlotIndex: Int? = null,
    val registeredPlmn: String = "",
    // 缓存无法确认归属时，即使两条记录的运营商相同也不能拼成 NSA。
    val ambiguousSubscription: Boolean = false,
) {
    val measuredDbm: Int?
        get() = dbm.takeIf { it in -160..-20 }

    val replayMnc: String
        get() = if ((registeredPlmn.isEmpty() || registeredPlmn == replayPlmn) && sharesWith(replayPlmn))
            replayPlmn.drop(3) else mnc

    internal fun sharesWith(target: String): Boolean = registered && mcc == "460" &&
        (type == "LTE" || type == "NR") && sharedPlmn(mcc + mnc, target)

    val subscriptionLabel: String
        get() = buildList {
            simSlotIndex?.takeIf { it >= 0 }?.let { add("SIM ${it + 1}") }
            if (dataOperator && subscriptionId != null) add("默认数据卡")
            if (registered && registeredPlmn.isNotEmpty()) {
                val name = carrierName(registeredPlmn.take(3), registeredPlmn.drop(3))
                add(if (name == null) "注册 $registeredPlmn" else "注册 $name ($registeredPlmn)")
            }
            if (replayMnc != mnc) {
                add("广播 $mcc$mnc")
                if (registeredPlmn.isEmpty()) add("注册 $mcc$replayMnc")
            }
        }.joinToString(" · ")

    /**
     * Converts a scanned serving or neighbor cell to [CellSpec] (unavailable fields become "" / -1,
     * and out-of-range signal strengths fall back to -85 dBm).
     */
    fun toSpec(): CellSpec? {
        val t = when (type.uppercase(Locale.ROOT)) {
            "LTE" -> CellType.LTE
            "GSM" -> CellType.GSM
            "NR" -> CellType.NR
            "WCDMA" -> CellType.WCDMA
            "CDMA" -> CellType.CDMA
            else -> return null
        }
        val cleanMcc = mcc.trim()
        val mappedMnc = replayMnc
        val cleanMnc = mappedMnc.trim()
        val hasPlmn = t != CellType.CDMA && Validate.isValidMcc(cleanMcc) && Validate.isValidMnc(cleanMnc)
        val safeCid = cid?.takeIf { it in 0..Validate.maxCid(t) } ?: -1L
        val safeArea = area?.takeIf { it in 0..Validate.maxArea(t) } ?: -1
        val safePci = if (t == CellType.GSM) -1 else (pci?.takeIf { it in 0..Validate.maxPci(t) } ?: -1)
        val safeChannel = channel?.takeIf { it in 0..Validate.maxChannel(t) } ?: -1
        val safeDbm = dbm.takeIf { it in Validate.dbmRange(t) } ?: -85
        val spec = CellSpec(
            type = t,
            mcc = if (hasPlmn) cleanMcc else "",
            mnc = if (hasPlmn) cleanMnc else "",
            cid = safeCid,
            area = safeArea,
            pci = safePci,
            channel = safeChannel,
            dbm = safeDbm,
            registered = registered,
            quality = quality?.validated(t),
            bandwidthKhz = t.validBandwidth(bandwidthKhz),
            timingAdvance = if (registered) t.validTa(timingAdvance) else null,
            broadcastPlmn = if (hasPlmn && mappedMnc != mnc) mcc + mnc else "",
        )
        return spec.takeIf { Validate.cellSimOk(it) }
    }
}

/** Only enrich one matching serving cell. The old API has no PLMN, RAT or SIM identity. */
internal fun List<ScannedCell>.withLegacyLocation(lac: Int, cid: Int, psc: Int): List<ScannedCell> {
    val index = indices.singleOrNull { i ->
        val c = this[i]
        if (!c.registered || c.type !in listOf("GSM", "WCDMA", "LTE")) return@singleOrNull false
        if (lac < 0 || cid < 0 || (c.area != null && c.area != lac)) return@singleOrNull false
        if (c.type == "WCDMA" && c.pci != null && psc >= 0 && c.pci != psc) return@singleOrNull false
        c.cid == cid.toLong() || (c.cid == null && c.type == "WCDMA" && c.area == lac && c.pci == psc)
    } ?: return this
    val c = this[index]
    val type = CellType.valueOf(c.type)
    if (lac > Validate.maxArea(type) || cid.toLong() > Validate.maxCid(type)) return this
    return toMutableList().apply {
        this[index] = c.copy(area = lac, cid = cid.toLong(),
            pci = c.pci ?: psc.takeIf { type == CellType.WCDMA && it in 0..511 })
    }
}

/** Android 8 exposes numeric PLMN components without leading zeroes. */
internal fun legacyNetworkCode(value: Int, width: Int): String =
    if (value in 0..999) value.toString().padStart(width, '0') else ""

/** Fill missing readings only for the same identified cell and registration role. */
internal fun consolidateCells(tagged: List<ScannedCell>): List<ScannedCell> {
    // 同一物理小区可能是另一张卡的服务小区，已知邻区只能排除缓存里的邻区副本。
    val knownAll = hashSetOf<CellScanKey>()
    val knownServing = hashSetOf<CellScanKey>()
    for (cell in tagged) {
        if (cell.subscriptionId == null) continue
        val key = cell.physicalKey
        knownAll += key
        if (cell.registered) knownServing += key
    }
    val ordered = tagged.sortedWith(
        compareByDescending<ScannedCell> { it.registered }
            .thenByDescending { it.dataOperator }
            .thenByDescending { it.cid != null && it.cid >= 0 }
            .thenByDescending { it.measuredDbm },
    )
    val cells = linkedMapOf<Pair<CellScanKey, Int?>, ScannedCell>()
    for (c in ordered) {
        val physical = c.physicalKey
        if (c.subscriptionId == null && physical in (if (c.registered) knownServing else knownAll)) continue
        val key = physical to c.subscriptionId
        val first = cells[key]
        if (first == null) {
            cells[key] = c
        } else if (c.cid != null && c.cid >= 0 && c.mcc.isNotEmpty() && c.mnc.isNotEmpty() &&
            first.registered == c.registered && first.dataOperator == c.dataOperator &&
            first.registeredPlmn == c.registeredPlmn && first.replayPlmn == c.replayPlmn) {
            cells[key] = first.copy(
                quality = first.quality?.withMissingFrom(c.quality) ?: c.quality,
                bandwidthKhz = first.bandwidthKhz ?: c.bandwidthKhz,
                timingAdvance = first.timingAdvance ?: c.timingAdvance.takeIf { c.registered },
            )
        }
    }
    return cells.values.toList()
}

private data class CellScanKey(
    val type: String,
    val mcc: String,
    val mnc: String,
    val cid: Long?,
    val area: Int?,
    val pci: Int?,
    val channel: Int?,
)

private val ScannedCell.physicalKey get() = CellScanKey(type, mcc, mnc, cid, area, pci, channel)

/**
 * Converts all scanned cells (serving + neighbors) into a conflict-free ordered simulation list:
 * deduplicates identical physical cells across SIM subscriptions and collapses multiple serving
 * cells down to one primary serving cell (plus an optional same-PLMN 5G NSA companion).
 */
internal fun buildSimCells(scanned: List<ScannedCell>, sdkInt: Int): List<CellSpec> {
    // 先按订阅选主小区，再按物理小区去重；相同运营商不代表同一张卡。
    val ordered = consolidateCells(scanned).mapNotNull { c -> c.toSpec()?.let { c to it } }
        .filter { (_, spec) -> spec.type != CellType.NR || sdkInt >= 29 }
        .distinctBy { (c, _) -> c.physicalKey }
        .take(Validate.MAX_CELLS)
    val (source, primary) = ordered.firstOrNull { it.second.registered } ?: return ordered.map { it.second }
    var nsaCompanionUsed = false
    // 旧记录的订阅 ID 可能同时为空，不能据此推断为同一张卡。
    val allowNsaPair = (primary.type == CellType.LTE || primary.type == CellType.NR) &&
        !source.ambiguousSubscription && source.subscriptionId != null && source.subscriptionId >= 0
    val expectedCompanion = if (primary.type == CellType.LTE) CellType.NR else CellType.LTE
    return ordered.map { (cell, spec) ->
        when {
            spec === primary -> spec
            !spec.registered -> spec
            allowNsaPair && !nsaCompanionUsed && spec.type == expectedCompanion &&
                !cell.ambiguousSubscription && cell.subscriptionId == source.subscriptionId &&
                (source.simSlotIndex == null || cell.simSlotIndex == null || cell.simSlotIndex == source.simSlotIndex) &&
                primary.mcc.isNotEmpty() && primary.mnc.isNotEmpty() &&
                spec.mcc == primary.mcc && spec.mnc == primary.mnc -> {
                nsaCompanionUsed = true
                spec
            }
            else -> spec.withRegistration(false)
        }
    }
}

/** Converts all scanned Wi-Fi access points (including hidden SSIDs) into a deduplicated scan list. */
internal fun buildSimWifiScan(scanned: List<ScannedWifi>): List<WifiSpec> =
    scanned.mapNotNull { ap ->
        Validate.wifiScanSpec(ap.ssid, ap.bssid, ap.rssi, ap.frequency)?.copy(
            radio = ap.radio?.copy(capabilities = ap.radio.capabilities?.take(512)),
        )
    }
        .sortedByDescending { it.rssi }
        .distinctBy { it.bssid }
        .take(Validate.MAX_WIFI)

/** Picks the primary connected Wi-Fi candidate, preferring the strongest visible-SSID AP. */
internal fun primaryWifi(scan: List<WifiSpec>): WifiSpec? =
    scan.firstOrNull { it.ssid.isNotBlank() } ?: scan.firstOrNull()

internal fun stopSatelliteSettings(settings: Settings): Settings = settings.copy(gnss = false)

internal data class CellNetwork(
    val subscriptionId: Int,
    val slotIndex: Int?,
    val defaultData: Boolean,
    val sim: String,
    val network: String,
    val roaming: Boolean,
) {
    private val sharedTarget = sharedTarget(sim, network, roaming)

    fun matches(cell: ScannedCell): Boolean = cell.registered && network.isNotEmpty() &&
        (cell.mcc + cell.mnc == network || cell.sharesWith(sharedTarget))

    fun tag(cell: ScannedCell): ScannedCell = cell.copy(
        subscriptionId = subscriptionId, simSlotIndex = slotIndex, dataOperator = defaultData,
        ambiguousSubscription = false,
        registeredPlmn = network, replayPlmn = if (cell.sharesWith(sharedTarget)) sharedTarget else "",
    )
}

/** 双卡缓存没有订阅 ID，只有唯一匹配或刚按卡测到的同一服务小区可以归卡。 */
internal fun List<ScannedCell>.fromRadioCache(
    networks: List<CellNetwork>, recent: List<ScannedCell> = emptyList(),
): List<ScannedCell> {
    val single = networks.singleOrNull()
    val unknownSlots = single != null && single.slotIndex == null
    val rows = if (unknownSlots) forDataSim(single.sim, single.network, single.roaming, singleSubscription = false) else this
    return rows.map { cell ->
        val owner = if (unknownSlots) null else single ?: networks.singleOrNull { it.matches(cell) }
        if (owner != null) return@map owner.tag(cell)
        if (cell.registered && cell.cid != null && cell.cid >= 0) {
            val previous = recent.singleOrNull { it.registered && it.physicalKey == cell.physicalKey }
            if (previous != null) networks.singleOrNull {
                it.subscriptionId == previous.subscriptionId && it.slotIndex == previous.simSlotIndex &&
                    it.network == previous.registeredPlmn && it.defaultData == previous.dataOperator
            }?.let { return@map it.tag(cell) }
        }
        if (cell.ambiguousSubscription) cell else cell.copy(ambiguousSubscription = true)
    }
}

private fun sharedTarget(sim: String, network: String, roaming: Boolean): String {
    if (roaming || network.isEmpty()) return ""
    val target = when (sim) {
        "46003", "46005", "46011" -> "46011"
        "46001", "46006", "46009" -> "46001"
        "46015" -> "46015"
        else -> if (sim.startsWith("460") && sim.drop(3) in chinaMobileMncs &&
            network.startsWith("460") && network.drop(3) in chinaMobileMncs) network else ""
    }
    return if (network == target) target else ""
}

/** 无法获取订阅列表时，混合缓存只能按运营商保守匹配。 */
internal fun List<ScannedCell>.forDataSim(
    sim: String, network: String, roaming: Boolean, singleSubscription: Boolean,
): List<ScannedCell> {
    val target = sharedTarget(sim, network, roaming)
    val serving = filter { it.registered }
    val unambiguous = singleSubscription || serving.map { it.mcc to it.mnc }.distinct().size == 1
    return map { cell ->
        val tagged = cell.withDataOperator(network).copy(ambiguousSubscription = !singleSubscription)
        if (unambiguous && cell.sharesWith(target)) tagged.copy(dataOperator = true, replayPlmn = target)
        else tagged
    }
}

internal fun ScannedCell.withDataOperator(operator: String): ScannedCell =
    copy(dataOperator = registered && mcc.isNotEmpty() && mnc.isNotEmpty() && operator == mcc + mnc)

/** Clears location simulation along with Wi-Fi and cell simulation toggles while keeping configured presets. */
internal fun stopRuntime(r: Runtime): Runtime =
    r.copy(enabled = false, paused = false, speed = 0.0, anchor = null, wifiEnabled = false, cellEnabled = false, gnssProfile = null)

/**
 * Applies one joystick movement step. When an active route is running, pauses the route instead of
 * cancelling it so the user keeps route state and progress and can resume from the overlay.
 * Returns `(nextRuntime, pausedRouteNow)`.
 */
internal fun stepRuntimeWithJoystick(
    r: Runtime,
    metres: Double,
    heading: Double,
    speed: Double,
    nowMs: Long,
    plan: RoutePlan?,
): Pair<Runtime, Boolean> {
    if (metres <= 0.0) return r.copy(speed = 0.0) to false
    if (r.enabled && r.routeMode) {
        if (!r.paused) {
            val anchor = r.anchor
            val validPlan = if (anchor != null && plan != null && plan.id == anchor.routeId) plan else null
            val live = if (anchor != null && validPlan != null) validPlan.live(anchor, false, nowMs) else null
            val frozenAnchor = if (anchor != null && validPlan != null) {
                anchor.copy(distance = validPlan.distanceAt(anchor, false, nowMs), at = nowMs)
            } else {
                anchor
            }
            val base = live?.point ?: r.position
            return r.copy(
                position = Geo.move(base, metres, heading),
                positionSet = true,
                bearing = heading,
                speed = speed,
                paused = true,
                anchor = frozenAnchor,
                progress = live?.progress ?: r.progress,
                routeIndex = live?.index ?: r.routeIndex,
            ) to true
        }
        return r.copy(
            position = Geo.move(r.position, metres, heading),
            positionSet = true,
            bearing = heading,
            speed = speed,
            paused = true,
        ) to false
    }
    return r.copy(
        position = Geo.move(r.position, metres, heading),
        positionSet = true,
        bearing = heading,
        speed = speed,
    ) to false
}

/** Exits route playback while keeping point simulation active at the current coordinates. */
internal fun exitRouteModeRuntime(r: Runtime): Runtime = r.copy(
    mode = SimMode.POINT,
    routeId = "",
    routeName = "",
    anchor = null,
    paused = false,
    speed = 0.0,
    progress = 0.0,
    routeIndex = 0,
    routeElevations = emptyList(),
    routeElevationHash = "",
)

/** Starts point simulation at the capture site or a separately selected destination. */
internal fun applyEnvironmentRuntime(
    current: Runtime,
    env: EnvironmentRecord,
    cells: List<CellSpec>,
    wifi: WifiSpec?,
    wifiScan: List<WifiSpec>,
    noiseSeed: Long,
    target: LatLon? = null,
): Runtime = current.copy(
    enabled = true,
    paused = false,
    error = "",
    mode = SimMode.POINT,
    position = target ?: env.position,
    positionSet = true,
    anchor = null,
    speed = 0.0,
    progress = 0.0,
    routeIndex = 0,
    noiseSeed = noiseSeed,
    cells = cells,
    cellEnabled = cells.isNotEmpty(),
    cellPresetId = "",
    wifi = wifi,
    wifiScan = wifiScan,
    wifiEnabled = wifiScan.isNotEmpty(),
    wifiPresetId = "",
    environmentName = if (target == null) env.name else "借用 · ${env.name}",
    gnssProfile = env.gnss,
)

/** Formats a captured indoor/outdoor satellite reception profile for UI display. */
fun formatGnssSummary(g: GnssProfile): String = when {
    g.visibleSatellites <= 0 -> "${g.scene.label} · 0 颗可见"
    g.meanCn0 >= 1.0 -> "${g.scene.label} · ${g.visibleSatellites} 颗可见（用 ${g.usedSatellites}）· 均值 ${String.format(Locale.ROOT, "%.1f", g.meanCn0)} dB-Hz"
    else -> "${g.scene.label} · ${g.visibleSatellites} 颗可见（用 ${g.usedSatellites}）"
}

internal enum class ServiceReadiness { READY, READY_PENDING_FRAMEWORK }

/**
 * Validates whether the background service can host or follow an active simulation.
 * On cold restart with Xposed active in system_server, hookActive can become true before
 * XposedServiceHelper completes its asynchronous bind; tolerate a null framework binder there
 * so resuming the app does not kill an already-running location simulation.
 */
internal fun checkServiceReadiness(settings: Settings, caps: Capabilities): ServiceReadiness {
    if (!settings.privacyAccepted) fail("请先阅读并同意使用说明。")
    if (!caps.preciseLocation) fail("请先授予精确位置权限。")
    if (!caps.locationEnabled) fail("请先打开系统定位开关。")
    if (settings.xposed) {
        if (!caps.hookActive) {
            if (caps.framework == null) fail("未连接到 Xposed 框架：请在框架管理器中启用 Geoshift。")
            fail("Geoshift 模块尚未在系统框架中运行：请确认作用域包含「系统框架」并重启手机。")
        }
        return if (caps.framework == null) ServiceReadiness.READY_PENDING_FRAMEWORK else ServiceReadiness.READY
    }
    if (!caps.mockSelected) fail("请在开发者选项的「选择模拟位置信息应用」中选择 Geoshift。")
    return ServiceReadiness.READY
}

/** User-facing stop message reflecting whether Wi-Fi / cell simulation were turned off alongside location. */
fun stopToastMessage(r: Runtime): String = when {
    r.wifiEnabled && r.cellEnabled -> "已关闭定位、Wi-Fi 和基站模拟"
    r.wifiEnabled -> "已关闭定位和 Wi-Fi 模拟"
    r.cellEnabled -> "已关闭定位和基站模拟"
    else -> "模拟定位已关闭"
}

/** Formats the default environment name as "<address> <time>", falling back to "位置环境 <time>" within 120 chars. */
fun buildDefaultEnvironmentName(address: String, timeText: String): String {
    val cleanTime = timeText.trim()
    val cleanAddress = address.trim().replace(Regex("\\s+"), " ")
    val rawPrefix = cleanAddress.ifEmpty { "位置环境" }
    val maxPrefix = if (cleanTime.isEmpty()) 120 else (120 - cleanTime.length - 1).coerceAtLeast(1)
    val prefix = if (rawPrefix.length <= maxPrefix) {
        rawPrefix
    } else {
        rawPrefix.take((maxPrefix - 1).coerceAtLeast(1)).trimEnd() + "…"
    }
    return if (cleanTime.isEmpty()) prefix.take(120) else "$prefix $cleanTime"
}

internal fun cellCidLabel(type: String): String = when (type.uppercase(Locale.ROOT)) {
    "LTE" -> "CI"
    "NR" -> "NCI"
    "CDMA" -> "BID"
    else -> "CID"
}

internal fun cellPciLabel(type: String): String = when (type.uppercase(Locale.ROOT)) {
    "WCDMA" -> "PSC"
    "CDMA" -> "SID"
    else -> "PCI"
}

internal fun cellAreaLabel(type: String): String = when (type.uppercase(Locale.ROOT)) {
    "GSM", "WCDMA" -> "LAC"
    "CDMA" -> "NID"
    else -> "TAC"
}

/** Formats radio identifiers for a scanned or simulated cell consistently across UI and summaries. */
internal fun formatCellMetrics(
    type: String,
    mcc: String,
    mnc: String,
    area: Int?,
    cid: Long?,
    pci: Int?,
    channel: Int?,
    dbm: Int?,
    includeCarrier: Boolean = true,
    registered: Boolean = false,
    bandwidthKhz: Int? = null,
    timingAdvance: Int? = null,
    quality: CellQuality? = null,
    live: CellSignalSample? = null,
): String {
    val upper = type.uppercase(Locale.ROOT)
    return buildList {
        if (includeCarrier && mcc.isNotBlank() && mnc.isNotBlank()) add("${Geoshift.carrier(mcc, mnc)} ($mcc-$mnc)")
        area?.takeIf { it >= 0 }?.let { add("${cellAreaLabel(upper)} $it") }
        cid?.takeIf { it >= 0 }?.let { add("${cellCidLabel(upper)} $it") }
        if (upper != "GSM") pci?.takeIf { it >= 0 }?.let { add("${cellPciLabel(upper)} $it") }
        channel?.takeIf { it >= 0 }?.let { add("CH $it") }
        val strength = live?.dbm ?: dbm
        add(if (strength == null) "信号强度未采集" else "$strength dBm")
        val radio = CellType.entries.firstOrNull { it.name == upper }
        if (channel != null) radio?.radioAt(channel)?.let { add(it.label()) }
        if (radio == CellType.NR && bandwidthKhz != null && bandwidthKhz in 1..400000) add("BW ${mhz(bandwidthKhz)} MHz")
        if (radio != null) addAll(cellMeasurements(radio, registered, bandwidthKhz, timingAdvance, quality, live))
    }.joinToString(" · ")
}

internal fun cellMeasurements(
    type: CellType, registered: Boolean, bandwidthKhz: Int?, timingAdvance: Int?, quality: CellQuality? = null,
    live: CellSignalSample? = null,
) = buildList {
    if (type == CellType.LTE) {
        val bw = type.validBandwidth(bandwidthKhz)
        if (bw != null) add("BW ${java.math.BigDecimal.valueOf(bw.toLong(), 3).stripTrailingZeros().toPlainString()} MHz")
        else if (registered) add("BW 未采集")
    }
    if (registered && (type == CellType.LTE || type == CellType.GSM || type == CellType.NR)) {
        val captured = type.validTa(timingAdvance)
        val ta = if (live == null) captured else live.timingAdvance
        val suffix = if (type == CellType.NR) " μs" else ""
        add(when {
            live == null && ta == null -> "TA 未采集"
            ta == null -> "TA 空闲"
            captured == null -> "TA $ta$suffix（模拟）"
            else -> "TA $ta$suffix"
        })
    }
    val displayed = if (live != null && (type == CellType.LTE || type == CellType.NR)) {
        (quality ?: CellQuality()).copy(rsrq = live.rsrq, rssi = if (type == CellType.LTE) live.rssi else null)
    } else quality
    displayed?.validated(type)?.let { q ->
        q.rsrq?.let { add(if (type == CellType.NR) "SS-RSRQ $it dB" else "RSRQ $it dB") }
        q.snrTenths?.let {
            val value = java.math.BigDecimal.valueOf(it.toLong(), 1).stripTrailingZeros().toPlainString()
            add(if (type == CellType.NR) "SS-SINR $value dB" else "RSSNR $value dB")
        }
        q.rssi?.let { add("RSSI $it dBm") }
        q.cqi?.let { add("CQI $it") }
    }
}

/** A real radio scan saved at a place, to replay later (location + cells + Wi-Fi + GNSS profile). */
@Serializable
data class EnvironmentRecord(
    override val id: String,
    override val name: String,
    val position: LatLon,
    override val createdAt: Long = System.currentTimeMillis(),
    val cells: List<ScannedCell> = emptyList(),
    val wifi: List<ScannedWifi> = emptyList(),
    val gnss: GnssProfile? = null,
    /** Where the phone said it was when scanning, and how far that was from [position]. */
    val deviceDistance: Double? = null,
    val note: String = "",
    val simulatedAtCapture: Boolean = false,
    val folder: String = "",
    val autoCaptured: Boolean = false,
    val tags: List<String> = emptyList(),
) : Record

/** How close (metres) the simulated position must be to a saved place to carry its name. */
const val NAMED_PLACE_RADIUS = 20.0

/**
 * Name of the saved place (or environment record) the simulated position sits on, or "" — so a
 * favourite being simulated shows as "公司" rather than bare coordinates. Not during route playback.
 */
fun positionName(r: Runtime, places: List<SavedPlace>, environments: List<EnvironmentRecord>): String {
    if (r.routeMode) return ""
    val p = r.position
    val nearPolar = kotlin.math.abs(p.lat) > 75.0
    var bestPlace: SavedPlace? = null
    var bestPlaceDist = Double.MAX_VALUE
    for (item in places) {
        if (!nearPolar && (kotlin.math.abs(p.lat - item.position.lat) > 0.0003 || kotlin.math.abs(p.lon - item.position.lon) > 0.0007)) continue
        val d = Geo.distance(p, item.position)
        if (d <= NAMED_PLACE_RADIUS && d < bestPlaceDist) {
            bestPlaceDist = d
            bestPlace = item
        }
    }
    if (bestPlace != null) return bestPlace.name
    var bestEnv: EnvironmentRecord? = null
    var bestEnvDist = Double.MAX_VALUE
    for (item in environments) {
        if (!nearPolar && (kotlin.math.abs(p.lat - item.position.lat) > 0.0003 || kotlin.math.abs(p.lon - item.position.lon) > 0.0007)) continue
        val d = Geo.distance(p, item.position)
        if (d <= NAMED_PLACE_RADIUS && d < bestEnvDist) {
            bestEnvDist = d
            bestEnv = item
        }
    }
    return bestEnv?.name.orEmpty()
}

@Serializable
data class LogEntry(val time: Long, val message: String)

/** One diagnostics report from a hooked process. */
data class Report(
    val ok: Boolean,
    val time: Long,
    val stage: String,
    val detail: String,
    val process: String,
    val stack: String = "",
)

/** What the device and framework allow right now. */
data class Capabilities(
    val preciseLocation: Boolean = false,
    val backgroundLocation: Boolean = false,
    val locationEnabled: Boolean = false,
    val notifications: Boolean = false,
    val overlay: Boolean = false,
    val phone: Boolean = false,
    val mockSelected: Boolean = false,
    val nearbyWifi: Boolean = false,
    /** An Xposed framework service is bound (module enabled). */
    val framework: Framework? = null,
    /** system_server answered a PING within the last minute. */
    val hookActive: Boolean = false,
    val gnssSimulation: Boolean = android.os.Build.VERSION.SDK_INT >= 30,
)

data class Framework(val name: String, val version: String, val api: Int, val scope: List<String>, val remote: Boolean)

/** A place from search. */
data class Place(val name: String, val address: String, val position: LatLon, val coordinateOnly: Boolean = false) {
    // A coordinate label is a search hint, never a resolved address.
    val presetAddress: String get() = if (coordinateOnly) "" else address.ifBlank { name }
}

/** A row of a real Wi-Fi or cell scan, for pickers. */
data class ScanRow<T>(val title: String, val subtitle: String, val value: T)

/** "32" or "4.5": km/h without trailing zeros. */
fun formatKmh(kmh: Double): String =
    if (kotlin.math.abs(kmh - kotlin.math.round(kmh)) < 0.05) kotlin.math.round(kmh).toLong().toString()
    else String.format(java.util.Locale.ROOT, "%.1f", kmh)
