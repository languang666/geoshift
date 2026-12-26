package app.geoshift.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.LocationManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.telephony.CellIdentityNr
import android.telephony.CellInfo
import android.telephony.CellInfoCdma
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoWcdma
import android.telephony.CellSignalStrengthNr
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import app.geoshift.core.WifiRadio
import app.geoshift.core.CellType
import app.geoshift.core.CellQuality
import app.geoshift.core.validBandwidth
import app.geoshift.core.validTa
import app.geoshift.core.GnssProfile
import java.io.Closeable
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** 仅用按卡刷新得到的服务小区更新对应订阅，缓存回退不能给旧记录续期。 */
internal class RecentServing {
    private val bySim = mutableMapOf<Int, Pair<Long, List<ScannedCell>>>()

    @Synchronized
    fun record(subscriptionId: Int, rows: List<ScannedCell>, now: Long) {
        val serving = rows.filter { it.registered }
        if (serving.isNotEmpty()) bySim[subscriptionId] = now to serving
    }

    @Synchronized
    fun snapshot(now: Long): List<ScannedCell> {
        bySim.values.removeAll { now - it.first !in 0..30_000L }
        return bySim.values.flatMap { it.second }
    }
}

/** Real Wi-Fi and cell scans of the phone's current radio environment. Blocking; call off the main thread. */
class DeviceScanner(private val context: Context, private val caps: () -> Capabilities) {
    private val recentServing = RecentServing()

    private fun requireLocation() {
        val c = caps()
        if (!c.preciseLocation) fail("请先授予精确位置权限。")
        if (!c.locationEnabled) fail("请打开系统定位开关后重试。")
    }

    fun wifi(recentSinceUs: Long? = null): List<ScannedWifi> {
        requireLocation()
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wm == null || !wm.isWifiEnabled) fail("请先开启 Wi-Fi。Android 会限制扫描刷新频率。")
        val results = try {
            val recent = recentSinceUs?.let { since -> wm.scanResults.filter { it.timestamp >= since } }.orEmpty()
            recent.ifEmpty { requestWifiScan(wm) }
        } catch (e: SecurityException) {
            fail("Wi-Fi 扫描权限不可用，请检查精确位置和附近 Wi-Fi 权限。")
        }
        @Suppress("DEPRECATION")
        return results
            .filter { !it.BSSID.isNullOrBlank() }
            .sortedByDescending { it.level }
            .distinctBy { it.BSSID.orEmpty().lowercase(Locale.ROOT) }
            .map {
                val ies = if (Build.VERSION.SDK_INT >= 30) runCatching { it.informationElements }.getOrNull() else null
                ScannedWifi(it.SSID.orEmpty(), it.BSSID.orEmpty().lowercase(Locale.ROOT), it.level, it.frequency,
                    WifiRadio(
                        capabilities = it.capabilities?.take(512), width = it.channelWidth,
                        center0 = it.centerFreq0, center1 = it.centerFreq1,
                        standard = if (Build.VERSION.SDK_INT >= 30) it.wifiStandard else null,
                        responder80211mc = it.is80211mcResponder,
                        neighborReport = Build.VERSION.SDK_INT >= 30 && ies.orEmpty().any { ie ->
                            ie.id == 70 && ie.bytes.let { b -> b.remaining() >= 1 && b.get(b.position()).toInt() and 2 != 0 }
                        },
                        bssTransition = Build.VERSION.SDK_INT >= 30 && ies.orEmpty().any { ie ->
                            ie.id == 127 && ie.bytes.let { b -> b.remaining() >= 3 && b.get(b.position() + 2).toInt() and 8 != 0 }
                        },
                    ),
                )
            }
    }

    @SuppressLint("MissingPermission") // wifi() checks location access and handles platform permission failures.
    private fun requestWifiScan(wm: WifiManager): List<ScanResult> {
        val completed = CountDownLatch(1)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == WifiManager.SCAN_RESULTS_AVAILABLE_ACTION &&
                    intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false)
                ) completed.countDown()
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION), ContextCompat.RECEIVER_EXPORTED,
        )
        try {
            val requestedAtUs = SystemClock.elapsedRealtimeNanos() / 1_000L
            @Suppress("DEPRECATION")
            val started = wm.startScan()
            if (!started || !completed.await(4, TimeUnit.SECONDS)) {
                fail("本次 Wi-Fi 扫描未刷新，请稍后重试。")
            }
            return wm.scanResults.filter { it.timestamp >= requestedAtUs }
        } finally {
            context.unregisterReceiver(receiver)
        }
    }

    private fun TelephonyManager.forSim(id: Int): TelephonyManager? =
        runCatching { createForSubscriptionId(id) }.getOrNull()

    private fun networks(tm: TelephonyManager, dataId: Int): List<CellNetwork> {
        fun read(id: Int, slot: Int?): CellNetwork {
            val m = tm.forSim(id) ?: return CellNetwork(id, slot, id == dataId, "", "", true)
            return CellNetwork(id, slot, id == dataId,
                runCatching { m.simOperator.orEmpty() }.getOrDefault(""),
                runCatching { m.networkOperator.orEmpty() }.getOrDefault(""),
                runCatching { m.isNetworkRoaming }.getOrDefault(true))
        }
        val active = if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED)
            runCatching { context.getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoList }.getOrNull()
        else null
        if (!active.isNullOrEmpty()) return active.map { read(it.subscriptionId, it.simSlotIndex) }
        // 无电话权限时仍可按默认数据订阅请求刷新，但不能假定设备只有一张卡。
        return if (dataId == SubscriptionManager.INVALID_SUBSCRIPTION_ID) emptyList() else listOf(read(dataId, null))
    }

    @Suppress("DEPRECATION")
    fun cells(): List<ScannedCell> {
        requireLocation()
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) fail("此设备没有蜂窝通信硬件。")
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: fail("系统电话服务不可用。")
        val dataId = SubscriptionManager.getDefaultDataSubscriptionId()
        val networks = networks(tm, dataId)
        val out = ArrayList<ScannedCell>()
        val refreshed = mutableSetOf<Int>()
        var denied = false
        var unavailable = false
        for (network in networks) {
            try {
                val m = tm.forSim(network.subscriptionId)
                if (m == null) {
                    unavailable = true
                    continue
                }
                val rows = refresh(m).orEmpty().mapNotNull { parse(it)?.let(network::tag) }
                if (rows.isEmpty()) continue
                refreshed += network.subscriptionId
                out.addAll(rows)
                recentServing.record(network.subscriptionId, rows, SystemClock.elapsedRealtime())
            } catch (_: SecurityException) {
                denied = true
            } catch (_: IllegalStateException) {
                unavailable = true
            }
        }
        // requestCellInfoUpdate 按订阅返回；allCellInfo 是所有卡的缓存，不能按调用方卡槽标记。
        if (networks.isEmpty() || refreshed.size < networks.size) {
            try {
                val cached = tm.allCellInfo.orEmpty().mapNotNull(::parse).fromRadioCache(networks)
                out.addAll(cached.filterNot { it.subscriptionId in refreshed })
            } catch (_: SecurityException) {
                denied = true
            } catch (_: IllegalStateException) {
                unavailable = true
            }
        }
        if (out.isEmpty() && denied) fail("读取基站需要精确位置权限。")
        if (out.isEmpty() && unavailable) fail("电话服务暂时不可用，请稍后重试。")
        val single = networks.singleOrNull()
        val legacy = if (single?.slotIndex != null &&
            context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
            out.any { it.registered && (it.area == null || (it.type == "WCDMA" && (it.pci == null || it.cid == null))) }) {
            runCatching { tm.forSim(single.subscriptionId)?.cellLocation as? android.telephony.gsm.GsmCellLocation }.getOrNull()
        } else null
        return consolidateCells(if (legacy == null) out else out.withLegacyLocation(legacy.lac, legacy.cid, legacy.psc))
    }

    /** Non-blocking snapshot of current real network generation and system Wi-Fi toggle for consistency checks. */
    @Suppress("DEPRECATION")
    fun currentRadioState(): DeviceRadioState {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val wifiEnabled = runCatching { wm?.isWifiEnabled == true }.getOrDefault(false)
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) {
            return DeviceRadioState(NetworkGeneration.UNKNOWN, "无蜂窝硬件", wifiEnabled)
        }
        val baseTm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            ?: return DeviceRadioState(NetworkGeneration.UNKNOWN, "", wifiEnabled)
        val hasPhoneState = context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        val hasFineLocation = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val dataId = SubscriptionManager.getDefaultDataSubscriptionId()
        val dataTm = if (dataId == SubscriptionManager.INVALID_SUBSCRIPTION_ID) null else baseTm.forSim(dataId)
        // 没有默认数据卡时可参考系统制式，但不能把默认语音卡的运营商当作数据卡。
        val tm = dataTm ?: baseTm
        val operator = runCatching { dataTm?.networkOperator.orEmpty() }.getOrDefault("")
        val dataType = if (hasPhoneState) runCatching { tm.dataNetworkType }.getOrDefault(TelephonyManager.NETWORK_TYPE_UNKNOWN)
        else TelephonyManager.NETWORK_TYPE_UNKNOWN
        val voiceType = if (hasPhoneState) runCatching { tm.voiceNetworkType }.getOrDefault(TelephonyManager.NETWORK_TYPE_UNKNOWN)
        else TelephonyManager.NETWORK_TYPE_UNKNOWN
        val active = if (hasFineLocation) networks(baseTm, dataId) else emptyList()
        val cached = if (hasFineLocation) runCatching {
            baseTm.allCellInfo.orEmpty().filter { it.isRegistered }.mapNotNull(::parse)
        }.getOrDefault(emptyList()) else emptyList()
        val gen = currentNetworkGen(dataType, voiceType, active, cached,
            recentServing.snapshot(SystemClock.elapsedRealtime()))
        val detail = when (gen) {
            NetworkGeneration.G5 -> if (networkTypeGeneration(dataType) == NetworkGeneration.G4) "5G NSA" else "5G NR"
            NetworkGeneration.G4 -> "4G LTE"
            NetworkGeneration.G3 -> "3G"
            NetworkGeneration.G2 -> "2G"
            NetworkGeneration.UNKNOWN -> ""
        }
        return DeviceRadioState(gen, detail, wifiEnabled, operator)
    }

    /** Asks the modem for fresh cell info; null on timeout or error. */
    private fun refresh(m: TelephonyManager): List<CellInfo>? {
        if (Build.VERSION.SDK_INT < 29) return null
        val answer = AtomicReference<List<CellInfo>?>()
        val latch = CountDownLatch(1)
        try {
            m.requestCellInfoUpdate(Runnable::run, object : TelephonyManager.CellInfoCallback() {
                override fun onCellInfo(cells: MutableList<CellInfo>) { answer.set(cells); latch.countDown() }
                override fun onError(code: Int, detail: Throwable?) { latch.countDown() }
            })
            latch.await(2500, TimeUnit.MILLISECONDS)
        } catch (e: SecurityException) {
            throw e
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: Exception) {
        }
        return answer.get()
    }

    /** Temporary GNSS reception observer started alongside real location acquisition. */
    class GnssProbe internal constructor(
        private val lm: LocationManager,
    ) : Closeable {
        private val startedAtMs = SystemClock.elapsedRealtime()
        private val lock = ReentrantLock()
        private val changed = lock.newCondition()
        private val closed = AtomicBoolean(false)
        private var callbacks = 0
        private var bestVisible = 0
        private var bestUsed = 0
        private var bestMeanCn0 = 0.0
        private var bestMaxCn0 = 0.0

        private val gps = object : androidx.core.location.LocationListenerCompat {
            override fun onLocationChanged(location: android.location.Location) = Unit
        }

        private val callback = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                val total = status.satelliteCount
                var positiveCount = 0
                var used = 0
                var cn0Sum = 0.0
                var cn0Max = 0.0
                for (i in 0 until total) {
                    val cn0 = status.getCn0DbHz(i).toDouble()
                    if (cn0 > 0.0 && cn0.isFinite()) {
                        positiveCount++
                        cn0Sum += cn0
                        if (cn0 > cn0Max) cn0Max = cn0
                    }
                    if (status.usedInFix(i)) used++
                }
                val visible = maxOf(positiveCount, used)
                val mean = if (positiveCount > 0) cn0Sum / positiveCount else 0.0
                lock.withLock {
                    val better = callbacks == 0 ||
                        used > bestUsed ||
                        (used == bestUsed && visible > bestVisible) ||
                        (used == bestUsed && visible == bestVisible && mean > bestMeanCn0)
                    callbacks++
                    if (better) {
                        bestVisible = visible
                        bestUsed = used
                        bestMeanCn0 = mean
                        bestMaxCn0 = cn0Max
                    }
                    changed.signalAll()
                }
            }
        }

        @SuppressLint("MissingPermission")
        internal fun start(): Boolean {
            return try {
                val registered = if (Build.VERSION.SDK_INT >= 30) {
                    lm.registerGnssStatusCallback(Runnable::run, callback)
                } else registerLegacy()
                if (!registered) return false
                // A cached location does not start the receiver. Keep GPS active only during the probe.
                runCatching {
                    lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, gps, Looper.getMainLooper())
                }
                true
            } catch (_: SecurityException) {
                false
            } catch (_: Exception) {
                false
            }
        }

        @Suppress("DEPRECATION")
        @SuppressLint("MissingPermission")
        private fun registerLegacy(): Boolean {
            return lm.registerGnssStatusCallback(callback, Handler(Looper.getMainLooper()))
        }

        fun awaitResult(minWindowMs: Long = 8000L): GnssProfile? {
            val deadline = startedAtMs + minWindowMs.coerceAtLeast(0L)
            lock.withLock {
                while (!closed.get()) {
                    val now = SystemClock.elapsedRealtime()
                    if ((callbacks > 0 && bestUsed >= 8) || now >= deadline) break
                    val remaining = deadline - now
                    if (remaining <= 0L) break
                    try {
                        changed.await(remaining, TimeUnit.MILLISECONDS)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
                if (callbacks == 0 || bestVisible == 0) return null
                return GnssProfile.fromObservation(bestVisible, bestUsed, bestMeanCn0, bestMaxCn0)
            }
        }

        override fun close() {
            if (closed.compareAndSet(false, true)) {
                runCatching { lm.removeUpdates(gps) }
                runCatching { lm.unregisterGnssStatusCallback(callback) }
                lock.withLock { changed.signalAll() }
            }
        }
    }

    /** Starts observing real GNSS satellite reception when fine location and GPS provider are available. */
    fun startGnssProbe(): GnssProbe? {
        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        if (!runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)) return null
        val probe = GnssProbe(lm)
        if (!probe.start()) {
            probe.close()
            return null
        }
        return probe
    }

    private fun Int.orNull() = takeIf { it != Int.MAX_VALUE }
    private inline fun optionalReading(read: () -> Int): Int? =
        try { read().orNull() } catch (_: RuntimeException) { null }

    /** MCC / MNC as text (API 28+), or the old integer form on Android 8. */
    @Suppress("DEPRECATION")
    private inline fun code(width: Int, text: () -> String?, old: () -> Int): String =
        if (Build.VERSION.SDK_INT >= 28) text().orEmpty() else legacyNetworkCode(old(), width)

    private fun parse(v: CellInfo): ScannedCell? = try {
        when (v) {
            is CellInfoLte -> v.cellIdentity.let { i ->
                val signal = v.cellSignalStrength
                ScannedCell("LTE", code(3, { i.mccString }) { i.mcc }, code(2, { i.mncString }) { i.mnc }, i.ci.orNull()?.toLong(), i.tac.orNull(),
                    i.pci.orNull(), i.earfcn.orNull(), signal.dbm, v.isRegistered,
                    bandwidthKhz = if (Build.VERSION.SDK_INT >= 28) CellType.LTE.validBandwidth(optionalReading { i.bandwidth }) else null,
                    timingAdvance = if (v.isRegistered) CellType.LTE.validTa(optionalReading { signal.timingAdvance }) else null,
                    quality = CellQuality(
                        rsrq = optionalReading { signal.rsrq },
                        snrTenths = CellQuality.lteSnrTenths(optionalReading { signal.rssnr }, Build.VERSION.SDK_INT),
                        rssi = if (Build.VERSION.SDK_INT >= 29) optionalReading { signal.rssi } else null,
                        cqi = optionalReading { signal.cqi },
                    ).validated(CellType.LTE))
            }
            is CellInfoGsm -> v.cellIdentity.let { i ->
                ScannedCell("GSM", code(3, { i.mccString }) { i.mcc }, code(2, { i.mncString }) { i.mnc }, i.cid.orNull()?.toLong(), i.lac.orNull(),
                    null, i.arfcn.orNull(), v.cellSignalStrength.dbm, v.isRegistered,
                    timingAdvance = if (v.isRegistered) CellType.GSM.validTa(optionalReading { v.cellSignalStrength.timingAdvance }) else null)
            }
            is CellInfoWcdma -> v.cellIdentity.let { i ->
                ScannedCell("WCDMA", code(3, { i.mccString }) { i.mcc }, code(2, { i.mncString }) { i.mnc }, i.cid.orNull()?.toLong(), i.lac.orNull(),
                    i.psc.orNull(), i.uarfcn.orNull(), v.cellSignalStrength.dbm, v.isRegistered)
            }
            is CellInfoCdma -> ScannedCell("CDMA", cid = v.cellIdentity.basestationId.orNull()?.toLong(),
                area = v.cellIdentity.networkId.orNull(), pci = v.cellIdentity.systemId.orNull(),
                dbm = v.cellSignalStrength.dbm, registered = v.isRegistered)
            else -> if (Build.VERSION.SDK_INT >= 29 && v is CellInfoNr) (v.cellIdentity as CellIdentityNr).let { i ->
                val nrSig = v.cellSignalStrength as CellSignalStrengthNr
                ScannedCell("NR", i.mccString.orEmpty(), i.mncString.orEmpty(), i.nci.takeIf { it != Long.MAX_VALUE }, i.tac.orNull(),
                    i.pci.orNull(), i.nrarfcn.orNull(), optionalReading { nrSig.ssRsrp } ?: optionalReading { nrSig.csiRsrp } ?: nrSig.dbm, v.isRegistered,
                    timingAdvance = if (Build.VERSION.SDK_INT >= 34 && v.isRegistered)
                        CellType.NR.validTa(optionalReading { nrSig.timingAdvanceMicros }) else null,
                    quality = CellQuality(
                        rsrq = optionalReading { nrSig.ssRsrq },
                        snrTenths = optionalReading { nrSig.ssSinr }?.takeIf { it in -23..40 }?.times(10),
                    ).validated(CellType.NR))
            } else null
        }
    } catch (_: Exception) {
        null
    }
}

// Only user-facing permission/status messages belong in records that may later be exported.
internal fun scanFailureNote(cellError: Throwable?, wifiError: Throwable?): String = buildList {
    fun addFailure(name: String, error: Throwable?) {
        if (error == null) return
        val reason = (error as? UserError)?.message ?: "扫描失败，请稍后重试。"
        add("$name 未采集，$reason")
    }
    addFailure("基站", cellError)
    addFailure("Wi-Fi", wifiError)
}.joinToString("\n")
