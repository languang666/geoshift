package app.geoshift.xposed

import android.location.GnssStatus
import android.location.Location
import android.net.wifi.ScanResult
import android.os.Build
import android.os.Parcel
import android.os.Parcelable
import android.os.SystemClock
import android.os.Bundle
import android.telephony.CellLocation
import android.telephony.CellInfoCdma
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoWcdma
import androidx.annotation.RequiresApi
import app.geoshift.core.carrierName
import app.geoshift.core.CellSpec
import app.geoshift.core.CellType
import app.geoshift.core.validBandwidth
import app.geoshift.core.playbackBandwidth
import app.geoshift.core.primaryCell
import app.geoshift.core.radioAt
import app.geoshift.core.secondaryNr
import app.geoshift.core.Fix
import app.geoshift.core.FixBuilder
import app.geoshift.core.RadioSignal
import app.geoshift.core.SimConfig
import app.geoshift.core.Sky
import app.geoshift.core.WifiSpec
import app.geoshift.core.toLocation
import java.nio.charset.StandardCharsets
import java.util.Locale

/** Simulated framework objects (locations, satellites, cells, Wi-Fi) built from the config. */
object Fakes {
    const val HIDDEN_BSSID = "02:00:00:00:00:00"

    // ---- Location -----------------------------------------------------------------------------

    fun fix(c: SimConfig, provider: String, atMs: Long = 0): Fix =
        FixBuilder.build(c, provider, atMs, Sim.clock, Sim.plan)

    fun location(c: SimConfig, provider: String, atMs: Long = 0): Location = fix(c, provider, atMs).toLocation()

    /** Simulated replacement for a delivered fix (keeps its provider and, for batches, its moment). */
    fun replace(c: SimConfig, original: Any?): Location {
        val o = original as? Location
        return FixBuilder.replacing(c, o?.provider, o?.elapsedRealtimeNanos ?: 0, Sim.clock, Sim.plan).toLocation()
    }

    /** android.location.LocationResult (Android 12+), the framework's delivery packet. */
    private val resultClass by lazy { Class.forName("android.location.LocationResult") }
    private val createResultMethod by lazy {
        runCatching { resultClass.getMethod("create", List::class.java).apply { isAccessible = true } }.getOrNull()
    }
    private val asListMethod by lazy {
        runCatching { resultClass.getMethod("asList").apply { isAccessible = true } }.getOrNull()
    }
    private val lastLocationMethod by lazy {
        runCatching { resultClass.getMethod("getLastLocation").apply { isAccessible = true } }.getOrNull()
    }

    fun wrap(location: Location): Any =
        createResultMethod?.invoke(null, listOf(location)) ?: Reflect.callStatic(resultClass, "create", listOf(location))!!

    /** Fixes inside a LocationResult: asList() on AOSP 12–16; size()/get(i) and mLocations as fallbacks. */
    fun fixesOf(packet: Any): List<*> {
        asListMethod?.takeIf { it.declaringClass.isInstance(packet) }?.let { return it.invoke(packet) as List<*> }
        Reflect.callOrNull(packet, "asList")?.let { return it as List<*> }
        val size = Reflect.callOrNull(packet, "size") as? Int
        if (size != null) return (0 until size).map { Reflect.call(packet, "get", it) }
        return Reflect.get(packet, "mLocations", "定位交付") as List<*>
    }

    /** A new LocationResult of the same fixes replaced by simulated ones (never mutates the original). */
    fun replacePacket(c: SimConfig, packet: Any): Any {
        val fixes = fixesOf(packet)
        val replaced = if (fixes.isEmpty()) listOf(replace(c, null)) else fixes.map { replace(c, it) }
        val m = createResultMethod
        return if (m != null && packet.javaClass == resultClass) m.invoke(null, replaced)!!
        else Reflect.callStatic(packet.javaClass, "create", replaced)!!
    }

    fun lastOf(packet: Any): Location? {
        val m = lastLocationMethod?.takeIf { it.declaringClass.isInstance(packet) }
        return (if (m != null) m.invoke(packet) else Reflect.callOrNull(packet, "getLastLocation")) as? Location
    }

    // ---- Satellites ---------------------------------------------------------------------------

    @RequiresApi(Build.VERSION_CODES.R)
    fun gnss(c: SimConfig): GnssStatus {
        val b = GnssStatus.Builder()
        for (s in Sky.at(c, SystemClock.elapsedRealtime())) {
            b.addSatellite(s.constellation, s.svid, s.cn0.toFloat(), s.elevation.toFloat(), s.azimuth.toFloat(),
                true, true, s.used, true, s.carrierHz, false, 0f)
        }
        return b.build()
    }

    // ---- Cells --------------------------------------------------------------------------------

    /** Simulated cells, or an empty list (hides the real towers). */
    fun cellsOrEmpty(c: SimConfig): MutableList<Any> {
        if (c.cells.isEmpty()) return ArrayList()
        val nowMs = SystemClock.elapsedRealtime()
        val out = ArrayList<Any>(c.cells.size)
        var firstError: Throwable? = null
        val primary = primaryCell(c)
        val secondary = c.cells.secondaryNr(primary)
        for (spec in c.cells.sortedBy { it !== primary }) {
            try {
                val info = cell(spec, c.noiseSeed, nowMs)
                if (Build.VERSION.SDK_INT >= 28) {
                    val status = when {
                        !spec.registered -> 0 // CONNECTION_NONE
                        spec === primary -> 1 // CONNECTION_PRIMARY_SERVING
                        spec === secondary -> 2 // CONNECTION_SECONDARY_SERVING
                        else -> Int.MAX_VALUE
                    }
                    Reflect.callOrNull(info, "setCellConnectionStatus", status)
                }
                out.add(info)
            } catch (e: Throwable) {
                if (firstError == null) firstError = e
                Log.w("skip cell ${spec.type} cid=${spec.cid} pci=${spec.pci}", e)
            }
        }
        if (out.isEmpty() && firstError != null) throw firstError
        return out
    }

    /** Never substitute a neighbor or an empty LTE identity for a missing serving cell. */
    fun cellIdentityOrEmpty(c: SimConfig): Any? {
        val serving = primaryCell(c) ?: return null
        return Reflect.call(cell(serving), "getCellIdentity")
    }

    /** Binder contracts differ across Android and vendor telephony services. */
    @Suppress("DEPRECATION")
    fun cellLocationResult(c: SimConfig, type: Class<*>): Any? {
        val serving = primaryCell(c)
        if (type != Bundle::class.java && !CellLocation::class.java.isAssignableFrom(type))
            return cellIdentityOrEmpty(c)?.takeIf(type::isInstance)
        // Older telephony services return a Bundle directly and may lack asCellLocation().
        // Do not require a signal object or a modern CellIdentity for these contracts.
        if (serving != null && serving.type != CellType.CDMA) {
            val psc = when (serving.type) {
                CellType.WCDMA -> serving.pci
                CellType.GSM -> -1
                else -> 0
            }
            val cid = if (serving.type == CellType.NR) -1 else serving.cid.toInt()
            if (type == Bundle::class.java) return Bundle().apply {
                putInt("lac", serving.area)
                putInt("cid", cid)
                putInt("psc", psc)
            }
            return android.telephony.gsm.GsmCellLocation().apply {
                setLacAndCid(serving.area, cid)
                if (psc >= 0) Reflect.call(this, "setPsc", psc)
            }.takeIf(type::isInstance)
        }
        val location = cellIdentityOrEmpty(c)?.let { Reflect.call(it, "asCellLocation") }
        if (type != Bundle::class.java) return location?.takeIf(type::isInstance)
        return Bundle().also { bundle ->
            if (location != null) Reflect.call(location, "fillInNotifierBundle", bundle)
        }
    }

    fun cell(v: CellSpec, seed: Long = 0L, atMs: Long = SystemClock.elapsedRealtime()): Any {
        val cellClass: Class<*> = when (v.type) {
            CellType.NR -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                android.telephony.CellInfoNr::class.java
            } else {
                error("NR cells require Android 10+")
            }
            CellType.LTE -> CellInfoLte::class.java
            CellType.GSM -> CellInfoGsm::class.java
            CellType.WCDMA -> CellInfoWcdma::class.java
            CellType.CDMA -> CellInfoCdma::class.java
        }
        val info = Reflect.newInstance(cellClass)
        val identity = Reflect.call(info, "getCellIdentity")!!
        val signal = Reflect.call(info, "getCellSignalStrength")!!
        val identityMnc = v.identityMnc
        if (v.type != CellType.CDMA && v.mcc.isNotEmpty() && identityMnc.isNotEmpty()) {
            if (Reflect.hasField(identity.javaClass, "mMccStr")) {
                Reflect.set(identity, "mMccStr", v.mcc, "基站")
                Reflect.set(identity, "mMncStr", identityMnc, "基站")
            } else {
                Reflect.set(identity, "mMcc", v.mcc.toInt(), "基站")
                Reflect.set(identity, "mMnc", identityMnc.toInt(), "基站")
            }
        }
        carrierName(v.mcc, identityMnc)?.let { name ->
            for (field in listOf("mAlphaLong", "mAlphaShort")) {
                runCatching { Reflect.field(identity.javaClass, field)?.set(identity, name) }
            }
        }
        if (v.cid >= 0) {
            when (v.type) {
                CellType.NR -> Reflect.set(identity, "mNci", v.cid, "基站")
                CellType.LTE -> Reflect.set(identity, "mCi", v.cid.toInt(), "基站")
                CellType.GSM, CellType.WCDMA -> Reflect.set(identity, "mCid", v.cid.toInt(), "基站")
                CellType.CDMA -> Reflect.set(identity, "mBasestationId", v.cid.toInt(), "基站")
            }
        }
        if (v.area >= 0) {
            val areaField = when (v.type) {
                CellType.LTE, CellType.NR -> "mTac"
                CellType.GSM, CellType.WCDMA -> "mLac"
                CellType.CDMA -> "mNetworkId"
            }
            Reflect.set(identity, areaField, v.area, "基站")
        }
        if (v.pci >= 0) {
            when (v.type) {
                CellType.LTE, CellType.NR -> Reflect.set(identity, "mPci", v.pci, "基站")
                CellType.WCDMA -> Reflect.set(identity, "mPsc", v.pci, "基站")
                CellType.CDMA -> Reflect.set(identity, "mSystemId", v.pci, "基站")
                CellType.GSM -> {}
            }
        }
        if (v.channel >= 0) {
            when (v.type) {
                CellType.NR -> Reflect.set(identity, "mNrArfcn", v.channel, "基站")
                CellType.LTE -> Reflect.set(identity, "mEarfcn", v.channel, "基站")
                CellType.GSM -> Reflect.set(identity, "mArfcn", v.channel, "基站")
                CellType.WCDMA -> Reflect.set(identity, "mUarfcn", v.channel, "基站")
                CellType.CDMA -> {}
            }
        }
        v.type.radioAt(v.channel)?.lteBand?.let { band ->
            if (Reflect.hasField(identity.javaClass, "mBands"))
                runCatching { Reflect.set(identity, "mBands", intArrayOf(band), "基站频段") }
        }
        v.type.validBandwidth(v.bandwidthKhz)?.let { bw ->
            if (Reflect.hasField(identity.javaClass, "mBandwidth")) {
                runCatching { Reflect.set(identity, "mBandwidth", bw, "基站") }
            }
        }
        val sample = RadioSignal.cellSample(v, seed, atMs)
        if ((v.type == CellType.LTE || v.type == CellType.NR || v.type == CellType.GSM) &&
            Reflect.hasField(signal.javaClass, "mTimingAdvance")) {
            runCatching { Reflect.set(signal, "mTimingAdvance", sample.timingAdvance ?: Int.MAX_VALUE, "基站信号") }
        }
        val quality = v.quality?.validated(v.type)
        when (v.type) {
            CellType.NR -> {
                Reflect.set(signal, "mSsRsrp", sample.dbm.coerceIn(-140, -44), "基站信号")
                if (Reflect.hasField(signal.javaClass, "mSsRsrq")) runCatching { Reflect.set(signal, "mSsRsrq", sample.rsrq, "基站信号") }
                if (Reflect.hasField(signal.javaClass, "mSsSinr")) runCatching { Reflect.set(signal, "mSsSinr", quality?.snrTenths?.div(10) ?: sample.sinr, "基站信号") }
            }
            CellType.LTE -> {
                Reflect.set(signal, "mRsrp", sample.dbm.coerceIn(-140, -44), "基站信号")
                if (Reflect.hasField(signal.javaClass, "mRssi")) runCatching { Reflect.set(signal, "mRssi", sample.rssi, "基站信号") }
                if (Reflect.hasField(signal.javaClass, "mRsrq")) runCatching { Reflect.set(signal, "mRsrq", sample.rsrq, "基站信号") }
                if (Reflect.hasField(signal.javaClass, "mRssnr")) runCatching { Reflect.set(signal, "mRssnr", quality?.lteSnr(Build.VERSION.SDK_INT) ?: sample.sinr, "基站信号") }
                if (Reflect.hasField(signal.javaClass, "mCqi")) runCatching { Reflect.set(signal, "mCqi", quality?.cqi ?: sample.cqi, "基站信号") }
            }
            CellType.GSM -> {
                if (Reflect.hasField(signal.javaClass, "mRssi")) {
                    Reflect.set(signal, "mRssi", sample.dbm.coerceIn(-113, -51), "基站信号")
                } else if (Reflect.hasField(signal.javaClass, "mSignalStrength")) {
                    Reflect.set(signal, "mSignalStrength", ((sample.dbm + 113) / 2).coerceIn(0, 31), "基站信号")
                }
            }
            CellType.WCDMA -> {
                if (Reflect.hasField(signal.javaClass, "mRscp")) {
                    Reflect.set(signal, "mRscp", sample.dbm.coerceIn(-120, -24), "基站信号")
                } else if (Reflect.hasField(signal.javaClass, "mRssi")) {
                    Reflect.set(signal, "mRssi", sample.dbm.coerceIn(-113, -51), "基站信号")
                } else if (Reflect.hasField(signal.javaClass, "mSignalStrength")) {
                    Reflect.set(signal, "mSignalStrength", ((sample.dbm + 113) / 2).coerceIn(0, 31), "基站信号")
                }
            }
            CellType.CDMA -> {
                if (Reflect.hasField(signal.javaClass, "mCdmaDbm")) {
                    Reflect.set(signal, "mCdmaDbm", sample.dbm.coerceIn(-120, -1), "基站信号")
                }
            }
        }
        // Android 10+ caches the bar count in mLevel; without it getLevel() reports no signal.
        if (Reflect.hasField(signal.javaClass, "mLevel")) Reflect.set(signal, "mLevel", sample.level, "基站信号")
        // CellIdentity derives its global id in the constructor; refresh it after the fields changed.
        Reflect.callOrNull(identity, "updateGlobalCellId")
        Reflect.call(info, "setRegistered", v.registered)
        val now = SystemClock.elapsedRealtimeNanos()
        if (Reflect.find(info.javaClass, "setTimeStamp", arrayOf(now)) != null) Reflect.call(info, "setTimeStamp", now)
        else Reflect.set(info, "mTimeStamp", now, "基站时间")
        if (v.cid >= 0) {
            val getter = when (v.type) {
                CellType.NR -> "getNci"
                CellType.LTE -> "getCi"
                CellType.GSM, CellType.WCDMA -> "getCid"
                CellType.CDMA -> "getBasestationId"
            }
            val read = (Reflect.call(identity, getter) as Number).toLong()
            check(read == v.cid) { "Cell identity readback mismatch" }
        } else if (v.pci >= 0 && v.type != CellType.GSM) {
            val getter = when (v.type) {
                CellType.LTE, CellType.NR -> "getPci"
                CellType.WCDMA -> "getPsc"
                CellType.CDMA -> "getSystemId"
                CellType.GSM -> ""
            }
            val read = (Reflect.call(identity, getter) as Number).toInt()
            check(read == v.pci) { "Cell physical id readback mismatch" }
        }
        return info
    }

    /** Signal bars 0–4 from the AOSP default carrier thresholds. */
    fun signalLevel(v: CellSpec): Int = RadioSignal.cellLevel(v.type, v.dbm)

    /** Primary serving cell used to align ServiceState, SignalStrength, and TelephonyDisplayInfo. */
    fun primaryCell(c: SimConfig): CellSpec? = c.cells.primaryCell()

    /** Android TelephonyManager.NETWORK_TYPE_* matching [primaryCell], or null without a serving cell. */
    fun networkTypeFor(c: SimConfig): Int? = when (primaryCell(c)?.type) {
        CellType.NR -> 20
        CellType.LTE -> 13
        CellType.WCDMA -> 3
        CellType.GSM -> 16
        CellType.CDMA -> 4
        null -> null
    }

    /**
     * Copy of a ServiceState with the real serving-cell identities removed, the same way Android does
     * it for apps without location permission. With simulated cells, registrations that carried an
     * identity get the simulated one and aligned RAT / NR state, so ServiceState never contradicts getAllCellInfo.
     */
    fun serviceState(state: Any, c: SimConfig): Any {
        val copy = Reflect.call(state, "createLocationInfoSanitizedCopy", false)!!
        // 只有邻区时仍需移除真实小区身份，但不能用邻区改写注册网和制式。
        val primary = primaryCell(c) ?: return copy
        val identity = cellIdentityOrEmpty(c)
        applyServingRadio(copy, primary)
        val operator = primary.takeIf { it.mcc.isNotBlank() && it.mnc.isNotBlank() }
        val targetTech = networkTypeFor(c)
        val nrState = if (primary.type == CellType.NR || c.cells.secondaryNr(primary) != null) 3 else 0
        val real = Reflect.get(state, "mNetworkRegistrationInfos", "网络状态") as List<*>
        val safe = Reflect.get(copy, "mNetworkRegistrationInfos", "网络状态") as List<*>
        for (i in 0 until minOf(real.size, safe.size)) {
            val original = real[i] ?: continue
            val nri = safe[i] ?: continue
            val visible = Reflect.get(original, "mCellIdentity", "网络注册") != null
            // A redacted, registered WWAN record still exposes RAT. Preserve identity redaction.
            val attached = Reflect.callOrNull(original, "getTransportType") == 1 &&
                (Reflect.callOrNull(original, "isNetworkRegistered") ?: Reflect.callOrNull(original, "isRegistered")) == true
            if (visible || attached) {
                if (visible) Reflect.set(nri, "mCellIdentity", identity, "网络注册")
                if (operator != null) runCatching {
                    val plmn = Reflect.field(nri.javaClass, "mRplmn") ?: Reflect.field(nri.javaClass, "mRegisteredPlmn")
                    plmn?.set(nri, operator.mcc + operator.mnc)
                }
                runCatching {
                    if (targetTech != null && Reflect.hasField(nri.javaClass, "mAccessNetworkTechnology")) {
                        Reflect.set(nri, "mAccessNetworkTechnology", targetTech, "网络注册")
                    }
                    if (Reflect.hasField(nri.javaClass, "mNrState")) {
                        Reflect.set(nri, "mNrState", nrState, "网络注册")
                    }
                    Reflect.getOrNull(nri, "mDataSpecificInfo")?.let { dsi ->
                        if (Reflect.hasField(dsi.javaClass, "mNrState")) {
                            Reflect.set(dsi, "mNrState", nrState, "网络注册")
                        }
                    }
                }
            }
        }
        if (operator != null) {
            val numeric = operator.mcc + operator.mnc
            val name = carrierName(operator.mcc, operator.mnc)
            val changed = Reflect.callOrNull(copy, "getOperatorNumeric") != numeric
            if (changed || name != null) {
                val label = name ?: numeric
                runCatching { Reflect.call(copy, "setOperatorName", label, label, numeric) }
                    .onFailure {
                        for ((key, value) in listOf("mOperatorNumeric" to numeric,
                            "mOperatorAlphaLong" to label, "mOperatorAlphaShort" to label)) {
                            runCatching { Reflect.field(copy.javaClass, key)?.set(copy, value) }
                        }
                    }
            }
        }
        return copy
    }

    /** ServiceState derives LTE duplex mode from its channel, independently of CellIdentity. */
    internal fun applyServingRadio(state: Any, primary: CellSpec) {
        if (Reflect.hasField(state.javaClass, "mChannelNumber"))
            runCatching { Reflect.set(state, "mChannelNumber", primary.channel, "主小区频点") }
        if (Reflect.hasField(state.javaClass, "mCellBandwidths")) {
            val widths = primary.playbackBandwidth()?.let { intArrayOf(it) } ?: intArrayOf()
            runCatching { Reflect.set(state, "mCellBandwidths", widths, "主小区带宽") }
        }
    }

    /** Clean SignalStrength containing only the simulated cell RAT signal(s), preventing real RAT leaks. */
    fun signalStrength(original: Any, c: SimConfig): Any {
        val primary = primaryCell(c) ?: return original
        val nowMs = SystemClock.elapsedRealtime()
        val secondary = c.cells.secondaryNr(primary)
        return assembleSignal(original.javaClass, primary, secondary) { spec ->
            checkNotNull(Reflect.call(cell(spec, c.noiseSeed, nowMs), "getCellSignalStrength"))
        }
    }

    internal fun assembleSignal(
        type: Class<*>, primary: CellSpec, secondary: CellSpec?, signalFor: (CellSpec) -> Any,
    ): Any {
        val fresh = Reflect.newInstance(type)
        fun install(spec: CellSpec) {
            val field = when (spec.type) {
                CellType.NR -> "mNr"
                CellType.LTE -> "mLte"
                CellType.GSM -> "mGsm"
                CellType.WCDMA -> "mWcdma"
                CellType.CDMA -> "mCdma"
            }
            Reflect.set(fresh, field, signalFor(spec), "基站信号")
        }
        // A missing primary must reach the caller's error handler, never publish an empty object.
        install(primary)
        if (secondary != null) runCatching { install(secondary) }
        // cell() already sets mLevel. Recalculating with null carrier/service state can erase it.
        return fresh
    }

    /** Clones TelephonyDisplayInfo via Parcel and aligns network type + 5G NSA override with simulated cells. */
    fun displayInfo(original: Any, c: SimConfig): Any {
        val netType = networkTypeFor(c) ?: return original
        val p = Parcel.obtain()
        val clone = try {
            (original as Parcelable).writeToParcel(p, 0)
            p.setDataPosition(0)
            val creator = Reflect.getOrNull(original, "CREATOR") ?: return original
            Reflect.call(creator, "createFromParcel", p) ?: return original
        } catch (_: Throwable) {
            return original
        } finally {
            p.recycle()
        }
        runCatching {
            if (Reflect.hasField(clone.javaClass, "mNetworkType")) {
                Reflect.set(clone, "mNetworkType", netType, "网络制式")
            }
            if (Reflect.hasField(clone.javaClass, "mOverrideNetworkType")) {
                Reflect.set(clone, "mOverrideNetworkType", if (c.cells.secondaryNr(primaryCell(c)) != null) 3 else 0, "网络制式")
            }
        }
        return clone
    }

    // ---- Wi-Fi --------------------------------------------------------------------------------

    /** android.net.wifi.WifiSsid for a name, or null if the platform has no usable factory. */
    fun wifiSsid(name: String): Any? {
        val type = Reflect.classOrNull("android.net.wifi.WifiSsid", null) ?: return null
        return runCatching { Reflect.callStatic(type, "fromBytes", name.toByteArray(StandardCharsets.UTF_8)) }.getOrNull()
            ?: runCatching { Reflect.callStatic(type, "createFromAsciiEncoded", name) }.getOrNull()
    }

    /** Scan results an app should see: all simulated access points, or nothing. */
    fun scanResults(c: SimConfig): MutableList<ScanResult> {
        val list = c.wifiScan.ifEmpty { listOfNotNull(c.wifi) }
        if (list.isEmpty()) return ArrayList()
        // Real Wi-Fi scan timestamps come from the last completed scan (~5 s cache bucket), not exact "now".
        val nowMs = SystemClock.elapsedRealtime()
        val scanBucketUs = (nowMs / 5000L) * 5_000_000L
        val out = ArrayList<ScanResult>(list.size)
        for ((idx, w) in list.withIndex()) {
            val r = if (Build.VERSION.SDK_INT >= 30) ScanResult() else Reflect.newInstance(ScanResult::class.java) as ScanResult
            val apOffsetUs = ((w.bssid.hashCode().toLong() and 0x7FFFL) % 300_000L) + (idx.toLong() * 8_000L).coerceAtMost(1_500_000L)
            @Suppress("DEPRECATION")
            run {
                r.SSID = w.ssid
                r.BSSID = w.bssid.lowercase(Locale.ROOT)
                r.capabilities = w.radio?.capabilities ?: "[WPA2-PSK-CCMP][RSN-PSK-CCMP][ESS]"
                // Always install a typed array, including for scans without optional IEs.
                Reflect.field(r.javaClass, "informationElements")?.let { field ->
                    val element = field.type.componentType ?: return@let
                    field.set(r, java.lang.reflect.Array.newInstance(element, 0))
                    val ies = w.radio?.roamingElements().orEmpty()
                    if (ies.isNotEmpty()) runCatching {
                        val array = java.lang.reflect.Array.newInstance(element, ies.size)
                        ies.forEachIndexed { index, (id, payload) ->
                            val ie = Reflect.newInstance(element)
                            Reflect.set(ie, "id", id)
                            Reflect.set(ie, "bytes", payload)
                            java.lang.reflect.Array.set(array, index, ie)
                        }
                        field.set(r, array)
                    }
                }
                w.radio?.let { radio ->
                    radio.width?.takeIf { it in 0..5 }?.let { r.channelWidth = it }
                    r.centerFreq0 = radio.center0
                    r.centerFreq1 = radio.center1
                    if (Build.VERSION.SDK_INT >= 30) radio.standard?.let { Reflect.callOrNull(r, "setWifiStandard", it) }
                    if (radio.responder80211mc == true) Reflect.callOrNull(r, "setFlag", 2L)
                }
                r.level = RadioSignal.wifiRssi(w, c.noiseSeed, nowMs)
                r.frequency = w.safeFrequency
                r.timestamp = (scanBucketUs + apOffsetUs).coerceAtMost(nowMs * 1000L)
            }
            wifiSsid(w.ssid)?.let {
                Reflect.callOrNull(r, "setWifiSsid", it)
                if (Reflect.getOrNull(r, "wifiSsid") == null) runCatching { Reflect.set(r, "wifiSsid", it) }
            }
            out.add(r)
        }
        return out
    }

    /** Link fields kept in a rebuilt WifiInfo: they keep the connection usable and name no access point. */
    private val LINK_FIELDS = listOf(
        "getNetworkId" to "setNetworkId", "getRssi" to "setRssi", "getFrequency" to "setFrequency",
        "getLinkSpeed" to "setLinkSpeed", "getTxLinkSpeedMbps" to "setTxLinkSpeedMbps",
        "getRxLinkSpeedMbps" to "setRxLinkSpeedMbps", "getWifiStandard" to "setWifiStandard",
    )

    /** An empty WifiInfo with only the real connection state. */
    fun blankWifiInfo(original: Any): Any {
        val info = Reflect.newInstance(original.javaClass)
        Reflect.call(info, "setSupplicantState", Reflect.call(original, "getSupplicantState"))
        return info
    }

    /** WifiInfo naming the simulated access point (or none), built from scratch so no real identity leaks. */
    fun disguiseWifiInfo(
        original: Any,
        wifi: WifiSpec?,
        seed: Long = 0L,
        atMs: Long = SystemClock.elapsedRealtime(),
    ): Any {
        val info = blankWifiInfo(original)
        for ((get, set) in LINK_FIELDS) {
            val value = Reflect.callOrNull(original, get) ?: continue
            Reflect.callOrNull(info, set, value)
        }
        Reflect.getOrNull(original, "mIpAddress")?.let { runCatching { Reflect.set(info, "mIpAddress", it) } }
        val networkId = Reflect.callOrNull(original, "getNetworkId") as? Int
        val supplicant = Reflect.callOrNull(original, "getSupplicantState")?.toString().orEmpty()
        val connected = (networkId != null && networkId >= 0) || supplicant == "COMPLETED"
        if (wifi == null || !connected) {
            Reflect.call(info, "setBSSID", HIDDEN_BSSID)
            Reflect.call(info, "setSSID", null)
            return info
        }
        Reflect.call(info, "setBSSID", wifi.bssid.lowercase(Locale.ROOT))
        if (wifi.ssid.isEmpty()) {
            Reflect.call(info, "setSSID", null)
        } else {
            Reflect.call(info, "setSSID", wifiSsid(wifi.ssid) ?: error("WifiSsid unavailable"))
        }
        Reflect.call(info, "setFrequency", wifi.safeFrequency)
        wifi.radio?.standard?.let { Reflect.callOrNull(info, "setWifiStandard", it) }
        Reflect.call(info, "setRssi", RadioSignal.wifiRssi(wifi, seed, atMs))
        return info
    }
}
