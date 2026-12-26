package app.geoshift.data

import android.Manifest
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.Settings.canDrawOverlays
import app.geoshift.BuildConfig
import app.geoshift.core.carrierName
import app.geoshift.core.CellSpec
import app.geoshift.core.CellType
import app.geoshift.core.Geo
import app.geoshift.core.GnssProfile
import app.geoshift.core.LatLon
import app.geoshift.core.Repeat
import app.geoshift.core.CoordinateSystem
import app.geoshift.core.validStages
import app.geoshift.core.RouteAnchor
import app.geoshift.core.RoutePlan
import app.geoshift.core.SimConfig
import app.geoshift.core.TerrainElevation
import app.geoshift.core.mockFlag
import app.geoshift.core.simplifyRoute
import app.geoshift.data.net.AmapSdk
import app.geoshift.data.net.ElevationLookup
import app.geoshift.data.net.IpLocator
import app.geoshift.data.net.OpenGeocoder
import app.geoshift.data.net.keylessAddress
import app.geoshift.data.net.RoadRouter
import app.geoshift.service.AutoCaptureService
import app.geoshift.service.JoystickService
import app.geoshift.service.SimulationService
import app.geoshift.xposed.Diag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToLong

enum class RecordKind(val label: String) { PLACES("位置"), ROUTES("路线"), WIFI("Wi-Fi 预设"), CELLS("基站预设"), ENVIRONMENTS("环境") }

/**
 * The app's single engine: state, records and every operation the UI and services perform.
 * Operations validate their input and throw [UserError] with a Chinese message. Blocking
 * operations must run off the main thread.
 */
class Geoshift private constructor(context: Context) {
    val app: Context = context.applicationContext
    val store = Store(app)
    internal val autoArea = AutoArea()
    internal val history = LocalHistory(this)
    val bridge = FrameworkBridge(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val amapSdk = AmapSdk(app) { store.sdkKey.value }
    private val amap get() = amapSdk
    val router = RoadRouter(amap)
    val scanner = DeviceScanner(app) { capabilities() }
    private val autoCaptureLock = Any()
    private var nextAutoCaptureSession = 0L
    private var autoCaptureSession: Long? = null
    private val _joystickGeneration = MutableStateFlow(0L)
    internal val joystickGeneration = _joystickGeneration.asStateFlow()

    private val _caps = MutableStateFlow(Capabilities())
    val caps: StateFlow<Capabilities> = _caps.asStateFlow()

    /** Whether Geoshift's own screen is showing; the service clock slows down while it is not. */
    @Volatile var uiVisible = false

    private val plans = object : LinkedHashMap<String, RoutePlan>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RoutePlan>) = size > 32
    }

    private val crashFile = File(app.filesDir, "last_crash.txt")
    private val resumeLatch = CountDownLatch(1)

    /** Finishes before anything is written to the hooks (see [resumeAfterRestart]). */
    private val resumed: Deferred<Unit>

    init {
        installCrashHandler()
        scope.launch { history.watch() }
        bridge.onBind = { pushNow() }
        bridge.register()
        resumed = scope.async {
            try {
                runCatching { resumeAfterRestart() }.onFailure {
                    if (it !is CancellationException) {
                        android.util.Log.e("Geoshift", "resumeAfterRestart failed", it)
                        runCatching { store.log("恢复状态失败：${it.javaClass.simpleName} ${it.message.orEmpty()}".trim()) }
                    }
                }
            } finally {
                resumeLatch.countDown()
            }
        }
        // Every change the hooks care about goes out as soon as it happens.
        scope.launch {
            resumed.await()
            combine(store.settings, store.runtime) { s, r -> s to r }.conflate().collectLatest { (s, r) ->
                try {
                    bridge.push(simConfig(s, r), ::routePoints, joystick = r.joystick)
                } catch (e: UserError) {
                    store.log(e.message.orEmpty())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    android.util.Log.e("Geoshift", "sync xposed config failed", e)
                    store.log("同步配置异常 [${e.javaClass.simpleName}] ${e.message.orEmpty()}".trim())
                }
            }
        }
        scope.launch {
            resumed.await()
            combine(store.settings, store.runtime) { s, r -> elevationQueryKey(s, r) to (s to r) }
                .distinctUntilChanged { a, b -> a.first == b.first }
                .collectLatest { (_, sr) -> refreshElevationAsync(sr.first, sr.second) }
        }
    }

    private data class ElevationQueryKey(
        val active: Boolean,
        val enabled: Boolean,
        val routeMode: Boolean,
        val routeId: String,
        val routeHash: String,
        val gridLat: Long,
        val gridLon: Long,
    )

    private fun elevationQueryKey(s: Settings, r: Runtime): ElevationQueryKey {
        val active = s.privacyAccepted && s.autoAltitude && r.positionSet && (!s.lowPerformanceMode || r.enabled)
        val inRoute = r.routeMode && r.routeId.isNotEmpty()
        val routeHash = if (active && inRoute) plan(r.routeId)?.contentHash.orEmpty() else ""
        val gridLat = if (!active || inRoute || !r.position.valid) 0L else (r.position.lat * 200.0).roundToLong()
        val gridLon = if (!active || inRoute || !r.position.valid) 0L else (r.position.lon * 200.0).roundToLong()
        return ElevationQueryKey(active, r.enabled, inRoute, if (inRoute) r.routeId else "", routeHash, gridLat, gridLon)
    }

    private suspend fun refreshElevationAsync(s: Settings, r: Runtime) {
        if (!s.privacyAccepted || !s.autoAltitude || !r.positionSet) return
        if (s.lowPerformanceMode && !r.enabled) return
        if (r.routeMode && r.routeId.isNotEmpty()) {
            val routePlan = plan(r.routeId) ?: return
            val hash = routePlan.contentHash
            if (r.routeElevationHash == hash && r.routeElevations.isNotEmpty()) return
            val elevs = ElevationLookup.cachedRoute(hash) ?: run {
                delay(if (r.enabled) 150L else 350L)
                ElevationLookup.fetchRoute(routePlan)
            } ?: return
            var updated = false
            store.updateRuntime(persist = false) { cur ->
                if (!store.settings.value.autoAltitude || !cur.routeMode || cur.routeId != r.routeId) return@updateRuntime cur
                updated = true
                cur.copy(
                    routeElevations = elevs,
                    routeElevationHash = hash,
                    autoElevation = elevs.firstOrNull()?.toDouble() ?: cur.autoElevation,
                    autoElevationPoint = routePlan.points.firstOrNull() ?: cur.autoElevationPoint,
                )
            }
            if (updated && running && !store.settings.value.xposed) SimulationService.nudge()
            return
        }
        val target = r.position
        if (!target.valid) return
        val prev = r.autoElevationPoint
        if (r.autoElevation != null && prev != null && prev.valid && Geo.distance(target, prev) < 350.0) return
        val elev = ElevationLookup.cachedPoint(target) ?: run {
            delay(if (r.enabled) 250L else 450L)
            ElevationLookup.fetchPoint(target)
        } ?: return
        var updated = false
        store.updateRuntime(persist = false) { cur ->
            if (!store.settings.value.autoAltitude || cur.routeMode || !cur.positionSet) return@updateRuntime cur
            if (Geo.distance(cur.position, target) >= 2_000.0) return@updateRuntime cur
            updated = true
            cur.copy(autoElevation = elev, autoElevationPoint = target)
        }
        if (updated && running && !store.settings.value.xposed) SimulationService.nudge()
    }

    private fun installCrashHandler() {
        if (!crashHandlerInstalled.compareAndSet(false, true)) return
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            try {
                android.util.Log.e("Geoshift", "Uncaught exception on ${thread.name}", e)
                val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                val stack = Diag.formatStack(e, maxFrames = 30, maxChars = 4000)
                val body = buildString {
                    appendLine("Time: $ts")
                    appendLine("App: Geoshift $VERSION (code ${BuildConfig.VERSION_CODE})")
                    appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                    appendLine("Build: ${Build.DISPLAY}")
                    appendLine("Thread: ${thread.name}")
                    append(stack)
                }
                runCatching {
                    crashFile.parentFile?.mkdirs()
                    crashFile.writeText(body)
                }
            } finally {
                previous?.uncaughtException(thread, e)
            }
        }
    }

    /** Waits off the main thread for cold-start hook recovery to finish. */
    fun awaitResumed(timeoutMs: Long = 3000L) {
        runCatching { resumeLatch.await(timeoutMs, TimeUnit.MILLISECONDS) }
    }

    /** Suspends until cold-start hook recovery has completed. */
    suspend fun awaitResumedSuspend() {
        resumed.await()
    }

    private fun pushNow() = scope.launch {
        resumed.await()
        runCatching {
            bridge.push(simConfig(store.settings.value, store.runtime.value), ::routePoints, store.runtime.value.joystick)
        }.onFailure {
            if (it !is CancellationException) {
                android.util.Log.e("Geoshift", "pushNow failed", it)
                runCatching { store.log(it.message ?: "同步配置失败：${it.javaClass.simpleName}") }
            }
        }
    }

    /**
     * The app's process can be killed in the background while the simulation goes on: system_server
     * keeps injecting (Xposed), and Android keeps a dead app's test providers (mock). A fresh process
     * starts as "not simulating", so without this, merely reopening the app would switch a running
     * Xposed simulation off, and a dead mock simulation would leave GPS frozen until a restart.
     */
    private suspend fun resumeAfterRestart() {
        // Wait for Store to finish loading settings & routes from disk before checking privacy/routes,
        // otherwise a fast cold start would see defaults and push active=false to stop a live simulation.
        store.ready.first { it }
        val s = store.settings.value
        if (!s.privacyAccepted || store.runtime.value.enabled) return
        if (!s.xposed) { SimulationService.removeLeftoverProviders(app); return }
        // system_server may be slow to answer right after this process starts; a missed answer here
        // would make the first push below switch the running simulation off.
        var answered = false
        for (attempt in 1..5) {
            if (bridge.ping()) { answered = true; break }
            delay(400L * attempt)
        }
        if (!answered) return
        val c = bridge.hookConfig ?: return
        // What system_server reports is what it acts on now: a config from an earlier boot was already
        // dropped when it loaded. Comparing boot moments again here broke after hours of simulating,
        // once network time had nudged the wall clock by more than the tolerance.
        if (!c.active) return
        // A playing route whose points are gone cannot be shown or continued: let it stop.
        val route = c.route
        val saved = route?.let { a -> store.routes.items.value.firstOrNull { it.id == a.routeId } }
        if (route != null && saved == null) return
        val restoredWifiScan = c.wifiScan.ifEmpty { listOfNotNull(c.wifi) }
        val restoredRouteHash = if (route != null && c.routeElevations.isNotEmpty()) {
            route.contentHash.ifEmpty { saved?.playback?.contentHash.orEmpty() }
        } else {
            ""
        }
        var restored = false
        store.updateRuntime { r ->
            if (r.enabled || !store.settings.value.privacyAccepted) return@updateRuntime r
            restored = true
            r.copy(enabled = true, paused = c.paused, mode = if (route != null) SimMode.ROUTE else SimMode.POINT,
                position = c.position, positionSet = true, bearing = c.bearing, speed = if (route == null) c.speed else 0.0,
                anchor = route, noiseSeed = c.noiseSeed,
                routeId = saved?.id ?: r.routeId, routeName = saved?.name ?: r.routeName, repeat = route?.repeat ?: r.repeat,
                wifi = c.wifi ?: primaryWifi(restoredWifiScan) ?: r.wifi, wifiScan = restoredWifiScan.ifEmpty { r.wifiScan },
                wifiEnabled = c.wifi != null || restoredWifiScan.isNotEmpty(),
                cells = c.cells.ifEmpty { r.cells }, cellEnabled = c.cells.isNotEmpty(),
                gnssProfile = c.gnssProfile,
                autoElevation = c.resolvedElevation, autoElevationPoint = c.resolvedElevationPoint,
                routeElevations = c.routeElevations, routeElevationHash = restoredRouteHash)
        }
        if (!restored) return
        store.log("应用重新启动，已接续仍在运行的模拟")
        // From the background this may be refused; the main screen starts it when it next shows.
        runCatching { SimulationService.start(app) }
            .onFailure { android.util.Log.w("Geoshift", "SimulationService.start on resume failed", it) }
    }

    // ---- Config for the hooks -----------------------------------------------------------------

    /** What the hooks get: nothing unless the Xposed backend is chosen. */
    fun simConfig(s: Settings, r: Runtime): SimConfig =
        if (!s.xposed || !s.privacyAccepted) SimConfig(bootAt = bridge.bootAt(), bootCount = bridge.bootCount()) else localConfig(s, r)

    /** The simulation as a config, whichever backend plays it. */
    fun localConfig(s: Settings, r: Runtime): SimConfig {
        val routePlaying = r.enabled && r.routeMode && !r.paused
        val route = r.anchor.takeIf { routePlaying }
        val footMotion = s.speed <= 5.5 && (s.customSpeed || s.speedMode == SpeedMode.WALK || s.speedMode == SpeedMode.RUN)
        val routeElevs = if (s.autoAltitude && route != null) {
            val hash = route.contentHash
            when {
                r.routeElevationHash == hash && r.routeElevations.isNotEmpty() -> r.routeElevations
                hash.isNotEmpty() -> ElevationLookup.cachedRoute(hash).orEmpty()
                else -> emptyList()
            }
        } else {
            emptyList()
        }
        val resolvedElev = if (s.autoAltitude) r.autoElevation ?: ElevationLookup.cachedPoint(r.position) else null
        val resolvedPt = if (s.autoAltitude && resolvedElev != null) {
            if (r.autoElevation != null && r.autoElevationPoint != null) r.autoElevationPoint else r.position
        } else {
            null
        }
        return SimConfig(
            bootAt = bridge.bootAt(), bootCount = bridge.bootCount(), active = r.enabled, paused = false, position = r.position,
            speed = if (route == null) r.speed else 0.0, bearing = r.bearing, route = route, footMotion = footMotion,
            noiseSeed = r.noiseSeed, accuracy = s.accuracy, altitude = s.altitude, jitter = s.jitter, interval = s.interval,
            hideEnvironment = s.hideEnvironment, gnss = s.gnss, satellites = s.satellites,
            gnssProfile = r.gnssProfile.takeIf { r.enabled },
            wifi = r.wifi.takeIf { r.wifiEnabled }, wifiScan = if (r.wifiEnabled) r.wifiScan else emptyList(),
            cells = if (r.cellEnabled) r.cells else emptyList(),
            selectedOnly = s.onlySelected, packages = s.packages,
            appPoints = if (s.onlySelected) s.appPoints else emptyMap(), fixedBearing = s.fixedBearing,
            autoAltitude = s.autoAltitude, resolvedElevation = resolvedElev, resolvedElevationPoint = resolvedPt,
            routeElevations = routeElevs,
        )
    }

    private fun routePoints(id: String): List<LatLon>? = store.routes.items.value.firstOrNull { it.id == id }?.points

    /** Playback plan of a saved route (cached per route). */
    fun plan(routeId: String): RoutePlan? = synchronized(plans) {
        plans[routeId]?.let { return it }
        val saved = store.routes.items.value.firstOrNull { it.id == routeId } ?: return null
        saved.playback.also { plans[routeId] = it }
    }

    // ---- Capabilities -------------------------------------------------------------------------

    fun capabilities(includePing: Boolean = true): Capabilities {
        val c = app
        fun granted(p: String) = c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        val lm = c.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        bridge.refreshFramework()
        val locationOn = runCatching {
            if (lm == null) false
            else if (Build.VERSION.SDK_INT >= 28) lm.isLocationEnabled
            else lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }.getOrDefault(false)
        val caps = Capabilities(
            preciseLocation = granted(Manifest.permission.ACCESS_FINE_LOCATION),
            backgroundLocation = Build.VERSION.SDK_INT >= 29 && granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
            locationEnabled = locationOn,
            notifications = Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS),
            overlay = canDrawOverlays(c),
            phone = c.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY),
            mockSelected = runCatching {
                (c.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager)
                    .checkOpNoThrow(AppOpsManager.OPSTR_MOCK_LOCATION, Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED
            }.getOrDefault(false),
            nearbyWifi = Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.NEARBY_WIFI_DEVICES),
            framework = bridge.framework.value,
            hookActive = (includePing && bridge.ping()) || bridge.hookActive,
        )
        _caps.value = caps
        return caps
    }

    // ---- Simulation ---------------------------------------------------------------------------

    private val running get() = store.runtime.value.enabled

    fun ensureReady() {
        val s = store.settings.value
        if (!s.privacyAccepted) fail("请先阅读并同意使用说明。")
        if (s.xposed && bridge.framework.value == null) bridge.awaitFramework(1500L)
        val c = capabilities()
        if (!c.preciseLocation) fail("请先授予精确位置权限。")
        if (!c.locationEnabled) fail("请先打开系统定位开关。")
        if (s.xposed) {
            if (c.framework == null) fail("未连接到 Xposed 框架：请在框架管理器中启用 Geoshift。")
            if (!c.hookActive) fail("Geoshift 模块尚未在系统框架中运行：请确认作用域包含「系统框架」并重启手机。")
        } else if (!c.mockSelected) {
            fail("请在开发者选项的「选择模拟位置信息应用」中选择 Geoshift。")
        }
    }

    /**
     * Validates service readiness without tearing down a running system_server simulation if
     * XposedServiceHelper is still finishing its cold-start async bind.
     */
    fun ensureServiceReady() {
        val s = store.settings.value
        if (s.xposed && bridge.framework.value == null) bridge.awaitFramework(2500L)
        val c = capabilities(includePing = true)
        val readiness = checkServiceReadiness(s, c)
        if (readiness == ServiceReadiness.READY_PENDING_FRAMEWORK) {
            store.log("系统模块仍在运行，等待 Xposed 框架服务重连")
        }
    }

    private val _realPosition = MutableStateFlow<LatLon?>(null)
    /** The phone's last known real position (kept while simulating, when it cannot be read). */
    val realPosition: StateFlow<LatLon?> = _realPosition.asStateFlow()

    /** Quick, non-blocking refresh of [realPosition] from the system's last fixes; only while not simulating. */
    @SuppressLint("MissingPermission")
    fun refreshRealPosition() {
        if (running || app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        val best = runCatching { lm.getProviders(true) }.getOrDefault(emptyList())
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .filter { !it.mockFlag }
            .maxByOrNull { it.elapsedRealtimeNanos } ?: return
        LatLon(best.latitude, best.longitude).takeIf { it.valid }?.let { _realPosition.value = it }
    }

    /**
     * Real position (simulation must be off). Listens to GPS, network and fused providers at once and
     * takes the first fresh non-mock fix; indoors, where GPS rarely locks, network/fused answer in a
     * few seconds. If nothing fresh arrives within 15 s, falls back to a recent (≤ 2 min) last fix.
     */
    @SuppressLint("MissingPermission")
    fun deviceLocation(): LatLon {
        if (app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) fail("请先授予精确位置权限。")
        if (running) fail("请先停止模拟，再获取原始位置。")
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = buildList {
            add(LocationManager.GPS_PROVIDER)
            if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }.filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        if (providers.isEmpty()) fail("请先打开系统定位。")
        val start = SystemClock.elapsedRealtimeNanos()
        val latch = CountDownLatch(1)
        val result = AtomicReference<android.location.Location?>()
        val listener = LocationListener { fix ->
            if (fix.elapsedRealtimeNanos >= start && !fix.mockFlag && result.compareAndSet(null, fix)) latch.countDown()
        }
        var registered = 0
        try {
            for (p in providers) {
                runCatching { lm.requestLocationUpdates(p, 0L, 0f, listener, Looper.getMainLooper()) }
                    .onSuccess { registered++ }
                    .onFailure { if (it is SecurityException) throw it }
            }
            if (registered > 0) latch.await(15, TimeUnit.SECONDS)
        } catch (_: SecurityException) {
            fail("位置权限已撤销，请重新授予精确位置权限。")
        } finally {
            runCatching { lm.removeUpdates(listener) }
        }
        val fix = result.get() ?: providers
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .filter { !it.mockFlag && start - it.elapsedRealtimeNanos < TimeUnit.MINUTES.toNanos(2) }
            .maxByOrNull { it.elapsedRealtimeNanos }
            ?: fail("暂时获取不到位置：请确认系统定位已开启（建议打开 WLAN 扫描提升室内定位），或到窗边 / 室外重试。")
        return LatLon(fix.latitude, fix.longitude).also { _realPosition.value = it }
    }

    fun setLocation(p: LatLon) {
        Validate.coordinate(p)
        // Choosing a point means point simulation from here: a selected route would otherwise start
        // (and a playing one would pull the position back) the next time the simulation runs.
        store.updateRuntime {
            val movedAway = !it.position.valid || Geo.distance(it.position, p) > 500.0
            val jumpedFar = running && movedAway
            val nextSeed = if (jumpedFar) SecureRandom().nextLong() else it.noiseSeed
            val nextEnv = if (movedAway) "" else it.environmentName
            val nextGnss = if (movedAway) null else it.gnssProfile
            if (it.routeMode) it.copy(position = p, positionSet = true, error = "", mode = SimMode.POINT, anchor = null, paused = false, speed = 0.0, progress = 0.0, routeIndex = 0, noiseSeed = nextSeed, environmentName = nextEnv, gnssProfile = nextGnss)
            else it.copy(position = p, positionSet = true, error = "", noiseSeed = nextSeed, environmentName = nextEnv, gnssProfile = nextGnss)
        }
        if (running) SimulationService.nudge()
    }

    /** Reissue the current point without restarting the session or touching a playing route. */
    internal fun confirmPoint(request: PointConfirmation): String {
        fun checkTarget() {
            if (!request.current(store.runtime.value, store.settings.value.backend))
                fail("模拟位置或模式已改变，请重新确认。")
        }
        checkTarget()
        ensureReady()
        if (request.backend == Backend.XPOSED) {
            val sentAt = synchronized(bridge) {
                val r = store.runtime.value
                val settings = store.settings.value
                if (!request.current(r, settings.backend)) fail("模拟位置已改变，请重新确认。")
                val start = SystemClock.elapsedRealtime()
                bridge.push(simConfig(settings, r), ::routePoints, r.joystick, force = true)
                start
            }
            // SET queues work in system_server. Release the push lock before waiting for the echo.
            repeat(10) {
                SystemClock.sleep(150)
                checkTarget()
                if (bridge.ping() && request.moduleMatches(bridge.hookConfig, sentAt)) {
                    checkTarget()
                    return "模块已确认此位置"
                }
            }
            fail("未收到匹配的模块回执，请检查模块连接后重试。")
        }
        if (app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            fail("请先授予精确位置权限。")
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        checkTarget()
        val sentNs = SystemClock.elapsedRealtimeNanos()
        SimulationService.nudge()
        repeat(20) {
            SystemClock.sleep(100)
            checkTarget()
            val fix = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            if (fix != null && request.gpsMatches(LatLon(fix.latitude, fix.longitude), fix.mockFlag, fix.elapsedRealtimeNanos, sentNs))
                return "系统 GPS 已确认此位置"
        }
        fail("未读到匹配的新模拟 GPS 位置，请检查系统定位后重试。")
    }

    fun startPoint(p: LatLon? = null) {
        if (p != null) {
            setLocation(p)
        } else if (!store.runtime.value.positionSet) {
            if (autoArea.enabled.value.isNotEmpty()) fail("自动查询已开启，请先在地图选点。")
            val real = _realPosition.value ?: fail("请先在地图上点选一个位置。")
            setLocation(real)
        }
        ensureReady()
        store.updateRuntime { it.copy(mode = SimMode.POINT, positionSet = true) }
        start()
    }

    fun selectRoute(id: String) {
        if (running) fail("请先停止当前模拟，再切换路线。")
        val route = store.routes.find(id)
        Validate.route(route.points)
        store.updateRuntime { it.copy(mode = SimMode.ROUTE, routeId = id, routeName = route.name, position = route.points.first(), positionSet = true, progress = 0.0, routeIndex = 0, environmentName = "", gnssProfile = null) }
        // A route drawn for driving plays at driving speed, and so on (unless the user set a speed).
        route.profile.speed?.takeUnless { store.settings.value.customSpeed }?.let { speed ->
            if (store.settings.value.speedMode != speed) {
                store.updateSettings { it.copy(speedMode = speed) }
                store.log("按路线出行方式切换为${speed.label}速度（${speed.metresPerSecond} m/s）")
            }
        }
    }

    fun startRoute(id: String? = null) {
        ensureReady()
        if (id != null) {
            if (running) stop()
            selectRoute(id)
        }
        val r = store.runtime.value
        if (r.routeId.isEmpty() || plan(r.routeId) == null) fail("请先选择一条路线。")
        store.updateRuntime { it.copy(mode = SimMode.ROUTE) }
        start()
    }

    /** Stops background auto-capture before entering any simulation mode. */
    private fun stopAutoCaptureForSimulation() {
        synchronized(autoCaptureLock) {
            if (autoCaptureSession != null) {
                setAutoCapture(false)
                store.log("进入模拟模式，已自动停止环境自动采集")
            }
        }
    }

    /** Starts (or restarts) the current mode from its beginning. */
    fun start() {
        stopAutoCaptureForSimulation()
        val s = store.settings.value
        val before = store.runtime.value
        val target = if (before.routeMode) plan(before.routeId)?.points?.firstOrNull() ?: before.position else before.position
        val lookup = if (!before.enabled && s.xposed && s.privacyAccepted && autoArea.enabled.value.isNotEmpty())
            autoArea.prepare(target, Build.VERSION.SDK_INT) else null
        val now = SystemClock.elapsedRealtime()
        store.updateRuntime { current ->
            if (lookup != null && (current != before || store.settings.value.backend != s.backend ||
                    !store.settings.value.privacyAccepted)) fail("查询期间模拟状态已变化，请重新开始。")
            val r = lookup?.invoke(current) ?: current
            _joystickGeneration.value++
            val routePlan = if (r.routeMode) plan(r.routeId) else null
            val first = routePlan?.points?.firstOrNull() ?: r.position
            if (lookup != null && first != target) fail("路线起点已变化，请重新开始。")
            val hash = routePlan?.contentHash.orEmpty()
            val anchor = if (r.routeMode) RouteAnchor(r.routeId, 0.0, now, s.speed, r.repeat, trafficSeed(s), hash, routePlan?.stages.orEmpty()) else null
            r.copy(enabled = true, paused = false, error = "", anchor = anchor, position = first, positionSet = true, progress = 0.0,
                routeIndex = 0, noiseSeed = SecureRandom().nextLong())
        }
        SimulationService.start(app)
    }

    /** A new set of red lights for each start; null when traffic is off. */
    private fun trafficSeed(s: Settings): Long? = if (s.trafficLights) SecureRandom().nextLong() else null

    fun stop() {
        stopSimulationRuntime()
        SimulationService.stop(app)
    }

    internal fun stopSimulationRuntime(error: String? = null) {
        autoArea.cancel()
        store.updateSettings(::stopSatelliteSettings)
        store.updateRuntime {
            _joystickGeneration.value++
            stopRuntime(it).copy(error = error ?: it.error)
        }
    }

    fun stopEverything() {
        setAutoCapture(false)
        stop()
        JoystickService.command(app, false)
    }

    fun seekRoute(id: String, fraction: Double) {
        val plan = plan(id) ?: return
        val now = SystemClock.elapsedRealtime()
        store.updateRuntime { r ->
            val anchor = r.anchor ?: return@updateRuntime r
            if (!r.enabled || !r.routeMode || anchor.routeId != id || !fraction.isFinite()) return@updateRuntime r
            val length = plan.track(anchor.repeat).length
            val along = length * fraction.coerceIn(0.0, if (anchor.repeat == Repeat.LOOP) 0.999999 else 1.0)
            val distance = if (anchor.repeat == Repeat.BOUNCE && plan.live(anchor, r.paused, now).reversed) 2 * length - along else along
            val next = anchor.copy(distance = distance, at = now)
            val position = plan.live(next, true, now)
            _joystickGeneration.value++
            r.copy(anchor = next, position = position.point, progress = position.progress, speed = 0.0,
                routeIndex = position.index, paused = r.paused || position.finished)
        }
        SimulationService.nudge()
    }

    fun pauseRoute(pause: Boolean) {
        val r = store.runtime.value
        if (!r.enabled || !r.routeMode) return
        // At the end, "continue" would stop again at once: play the route again from the start.
        if (!pause && r.routeFinished) { start(); return }
        val now = SystemClock.elapsedRealtime()
        val plan = r.anchor?.let { plan(it.routeId) } ?: return
        // Read the anchor inside the update: the service may have just re-anchored it (speed change).
        store.updateRuntime {
            val anchor = it.anchor?.takeIf { a -> a.routeId == plan.id } ?: return@updateRuntime it
            if (pause) {
                val live = plan.live(anchor, it.paused, now)
                it.copy(
                    paused = true,
                    speed = 0.0,
                    position = live.point,
                    progress = live.progress,
                    routeIndex = live.index,
                    anchor = anchor.copy(distance = plan.distanceAt(anchor, it.paused, now), at = now),
                )
            } else {
                _joystickGeneration.value++
                val resumed = anchor.copy(at = now)
                val live = plan.live(resumed, false, now)
                it.copy(
                    paused = false,
                    speed = 0.0,
                    position = live.point,
                    progress = live.progress,
                    routeIndex = live.index,
                    anchor = resumed,
                )
            }
        }
        SimulationService.nudge()
    }

    /** Exits active/paused route playback and keeps simulating the current coordinates in point mode. */
    fun exitRouteToPoint() {
        val r = store.runtime.value
        if (!r.routeMode) return
        store.updateRuntime {
            if (!it.routeMode) return@updateRuntime it
            _joystickGeneration.value++
            exitRouteModeRuntime(it)
        }
        store.log("已结束路线模拟，保持当前位置")
        SimulationService.nudge()
    }

    /** Once / loop / back-and-forth; while playing, the route continues from where it is. */
    fun setRepeat(mode: Repeat) {
        val now = SystemClock.elapsedRealtime()
        store.updateRuntime { r ->
            val anchor = r.anchor
            val plan = anchor?.let { plan(it.routeId) }
            if (r.enabled && r.routeMode && anchor != null && plan != null)
                r.copy(repeat = mode, anchor = anchor.copy(distance = plan.reanchor(anchor, r.paused, now, mode), at = now, repeat = mode))
            else r.copy(repeat = mode)
        }
        SimulationService.nudge()
    }

    /** Moves a playing route forward to now and records where it is (for the UI and test providers). */
    fun advanceRoute(): Boolean {
        val r = store.runtime.value
        val anchor = r.anchor ?: return false
        if (!r.enabled || !r.routeMode || r.paused) return false
        val plan = plan(anchor.routeId) ?: return false
        val now = SystemClock.elapsedRealtime()
        val s = store.settings.value
        var a = anchor
        if (kotlin.math.abs(a.speed - s.speed) > 1e-9 || (a.traffic != null) != s.trafficLights) {
            // Speed or traffic setting changed: continue from here with the new setting.
            a = a.copy(distance = plan.distanceAt(a, false, now), at = now, speed = s.speed,
                traffic = if (s.trafficLights) a.traffic ?: SecureRandom().nextLong() else null)
        }
        val p = plan.live(a, false, now)
        // Computed from a snapshot: a pause, repeat change or stop on another thread meanwhile wins,
        // otherwise writing this stale anchor back would make the route jump.
        val snapshot = anchor
        fun Runtime.unchanged() = this.anchor == snapshot && enabled && routeMode && !paused
        if (p.finished) {
            var done = false
            store.updateRuntime {
                if (!it.unchanged()) return@updateRuntime it
                done = true
                it.copy(position = p.point, progress = 1.0, routeIndex = p.index, paused = true, speed = 0.0,
                    anchor = a.copy(distance = plan.total, at = now))
            }
            if (done) store.log("路线已完成，保持终点位置；可重新开始或停止。")
            return true
        }
        store.updateRuntime(persist = a !== anchor) {
            if (!it.unchanged()) return@updateRuntime it
            it.copy(position = p.point, bearing = p.bearing, speed = plan.speedAt(a, p, now), progress = p.progress, routeIndex = p.index, anchor = a)
        }
        return true
    }

    fun joystick(enabled: Boolean) {
        if (enabled) {
            ensureReady()
            if (!canDrawOverlays(app)) fail("请先在系统设置中允许显示悬浮窗。")
        }
        JoystickService.command(app, enabled)
    }

    /** One joystick step: move [metres] towards [heading]. Auto-pauses active route playback cleanly. */
    internal fun joystickStep(metres: Double, heading: Double, speed: Double, generation: Long) {
        if (generation != joystickGeneration.value) return
        val nowMs = SystemClock.elapsedRealtime()
        var pausedRouteNow = false
        store.updateRuntime(persist = metres <= 0) { r ->
            if (generation != joystickGeneration.value) return@updateRuntime r
            val routePlan = if (r.enabled && r.routeMode && !r.paused && metres > 0) r.anchor?.let { plan(it.routeId) } else null
            val (next, pausedNow) = stepRuntimeWithJoystick(r, metres, heading, speed, nowMs, routePlan)
            if (pausedNow) pausedRouteNow = true
            next
        }
        if (pausedRouteNow) store.log("摇杆接管移动，路线模拟已自动暂停（可在悬浮窗继续）")
        if (running && (!store.settings.value.xposed || pausedRouteNow)) SimulationService.nudge()
    }

    fun clearRoute() {
        val r = store.runtime.value
        if (r.enabled && r.routeMode) stop()
        store.updateRuntime {
            it.copy(
                mode = SimMode.POINT, routeId = "", routeName = "", anchor = null, paused = false,
                progress = 0.0, routeIndex = 0, routeElevations = emptyList(), routeElevationHash = "",
            )
        }
    }

    fun clearPoint() {
        if (running) stop()
        val fallback = _realPosition.value
        store.updateRuntime {
            it.copy(
                mode = SimMode.POINT, routeId = "", routeName = "", anchor = null, paused = false,
                position = fallback ?: it.position, positionSet = false,
                progress = 0.0, routeIndex = 0, speed = 0.0, environmentName = "", gnssProfile = null,
            )
        }
    }

    fun clearSimulation() {
        stop()
        JoystickService.command(app, false)
        val fallback = _realPosition.value
        store.updateRuntime {
            it.copy(
                mode = SimMode.POINT, routeId = "", routeName = "", progress = 0.0, routeIndex = 0,
                position = fallback ?: it.position, positionSet = false,
                wifiEnabled = false, cellEnabled = false, environmentName = "", gnssProfile = null, speed = 0.0,
            )
        }
    }

    // ---- Records ------------------------------------------------------------------------------

    private fun newId() = UUID.randomUUID().toString()

    fun savePlace(name: String, p: LatLon, address: String = ""): String {
        Validate.coordinate(p)
        return newId().also { store.places.put(SavedPlace(it, Validate.name(name), p, address)) }
    }

    fun renamePlace(id: String, name: String) = store.places.replaceInPlace(store.places.find(id).copy(name = Validate.name(name)))

    fun saveRoute(name: String, points: List<LatLon>, waypoints: List<LatLon> = emptyList(), profile: RoadProfile = RoadProfile.STRAIGHT): String {
        // Long road routes can exceed the point limit; drop points that do not change the shape.
        val kept = simplifyRoute(points, Validate.MAX_ROUTE_POINTS)
        if (kept.size < points.size) store.log("路线点较多，已精简为 ${kept.size} 个点")
        Validate.route(kept)
        return newId().also { store.routes.put(SavedRoute(it, Validate.name(name), kept, if (profile.road) waypoints else emptyList(), profile)) }
    }

    fun updateStages(id: String, stages: List<app.geoshift.core.RouteStage>) {
        if (!validStages(stages)) fail("分段参数无效")
        store.transaction {
            val current = store.runtime.value
            if (current.enabled && current.routeMode && current.routeId == id) fail("请先停止路线播放")
            store.routes.replaceInPlace(store.routes.find(id).copy(stages = stages))
        }
        synchronized(plans) { plans.remove(id) }
    }

    fun updateRoute(id: String, name: String, points: List<LatLon>, waypoints: List<LatLon> = emptyList(), profile: RoadProfile = RoadProfile.STRAIGHT) {
        val existing = store.routes.find(id)
        val validName = Validate.name(name)
        val kept = simplifyRoute(points, Validate.MAX_ROUTE_POINTS)
        if (kept.size < points.size) store.log("路线点较多，已精简为 ${kept.size} 个点")
        Validate.route(kept)
        store.routes.replaceInPlace(existing.copy(name = validName, points = kept, waypoints = if (profile.road) waypoints else emptyList(), profile = profile))
        synchronized(plans) { plans.remove(id) }
        bridge.invalidateRoute(id)
        val r = store.runtime.value
        if (r.routeId == id) {
            if (r.enabled && r.routeMode) stop()
            store.updateRuntime {
                if (it.routeId != id) it
                else if (it.routeMode) it.copy(routeName = validName, position = kept.first(), anchor = null, paused = false, progress = 0.0, routeIndex = 0, routeElevations = emptyList(), routeElevationHash = "")
                else it.copy(routeName = validName, routeElevations = emptyList(), routeElevationHash = "")
            }
        }
    }

    fun moveRecordToTop(kind: RecordKind, id: String) = list(kind).moveToTop(id)

    fun moveRecord(kind: RecordKind, id: String, delta: Int) = list(kind).moveBy(id, delta)

    fun delete(kind: RecordKind, ids: Set<String>) {
        when (kind) {
            RecordKind.ROUTES -> {
                val r = store.runtime.value
                if (r.routeId in ids) {
                    if (r.enabled && r.routeMode) stop()
                    store.updateRuntime { it.copy(mode = SimMode.POINT, routeId = "", routeName = "", anchor = null, paused = false, progress = 0.0, routeIndex = 0) }
                }
                synchronized(plans) { ids.forEach { plans.remove(it) } }
                ids.forEach { bridge.invalidateRoute(it) }
            }
            RecordKind.WIFI -> {
                if (store.runtime.value.wifiPresetId in ids) {
                    store.updateRuntime { it.copy(wifiEnabled = false, wifi = null, wifiScan = emptyList(), wifiPresetId = "") }
                }
            }
            RecordKind.CELLS -> {
                if (store.runtime.value.cellPresetId in ids) {
                    store.updateRuntime { it.copy(cellEnabled = false, cells = emptyList(), cellPresetId = "") }
                }
            }
            else -> {}
        }
        store.transaction {
            store.database.recycle(kind.name, ids)
            list(kind).remove(ids)
        }
    }

    private fun list(kind: RecordKind): RecordList<*> = when (kind) {
        RecordKind.PLACES -> store.places
        RecordKind.ROUTES -> store.routes
        RecordKind.WIFI -> store.wifiPresets
        RecordKind.CELLS -> store.cellPresets
        RecordKind.ENVIRONMENTS -> store.environments
    }

    // ---- Wi-Fi / cells / satellites -----------------------------------------------------------

    private fun requireXposed(feature: String) {
        val s = store.settings.value
        if (!s.privacyAccepted) fail("请先阅读并同意使用须知。")
        if (!s.xposed) fail("${feature}需要在设置中切换到 Xposed 模式。")
        if (!capabilities().hookActive) fail("未检测到 Geoshift 系统模块：请在 Xposed 框架中启用 Geoshift 并重启手机。")
    }

    fun saveWifiPreset(name: String, ssid: String, bssid: String, id: String? = null, scan: ScannedWifi? = null): String {
        Validate.wifi(ssid, bssid)
        val mac = bssid.trim().lowercase(Locale.ROOT)
        val source = scan?.takeIf { it.ssid == ssid && it.bssid.equals(mac, true) }
        return (id ?: newId()).also {
            store.wifiPresets.put(WifiPreset(it, Validate.name(name), source?.ssid ?: ssid.trim(), mac, scan = source))
        }
    }

    fun applyWifiPreset(id: String) {
        val p = store.wifiPresets.find(id)
        requireXposed("Wi-Fi 模拟")
        stopAutoCaptureForSimulation()
        store.updateRuntime { it.copy(wifi = p.spec, wifiScan = listOf(p.spec), wifiPresetId = id, wifiEnabled = true, environmentName = "") }
    }

    fun applyWifiGroup(ids: List<String>) {
        val group = wifiGroup(ids.map(store.wifiPresets::find))
        requireXposed("Wi-Fi 模拟")
        stopAutoCaptureForSimulation()
        store.updateRuntime { it.copy(wifi = group.first(), wifiScan = group, wifiPresetId = "", wifiEnabled = true, environmentName = "") }
    }

    fun setWifiEnabled(enabled: Boolean) {
        if (enabled) {
            requireXposed("Wi-Fi 模拟")
            val r = store.runtime.value
            if (r.wifi == null && r.wifiScan.isEmpty()) fail("请先选择或创建 Wi-Fi 预设。")
            stopAutoCaptureForSimulation()
        }
        store.updateRuntime {
            val nextWifi = if (enabled && it.wifi == null) primaryWifi(it.wifiScan) else it.wifi
            it.copy(wifi = nextWifi, wifiEnabled = enabled)
        }
    }

    /** Applies every scanned Wi-Fi access point at once so apps see the full nearby AP scan list. */
    fun applyScannedWifi(scanned: List<ScannedWifi>): String {
        requireXposed("Wi-Fi 模拟")
        val wifiScan = buildSimWifiScan(scanned)
        if (wifiScan.isEmpty()) fail("没有可用的 Wi-Fi 热点。")
        val primary = primaryWifi(wifiScan)
        stopAutoCaptureForSimulation()
        store.updateRuntime { it.copy(wifi = primary, wifiScan = wifiScan, wifiPresetId = "", wifiEnabled = true, environmentName = "") }
        store.log("已应用扫描到的 ${wifiScan.size} 个 Wi-Fi 热点")
        return "已模拟全部 ${wifiScan.size} 个扫描到的 Wi-Fi 热点"
    }

    fun saveCellPreset(name: String, cell: CellSpec, id: String? = null): String {
        if (cell.type == CellType.NR && android.os.Build.VERSION.SDK_INT < 29) fail("5G NR 基站模拟需要 Android 10 或更高版本。")
        Validate.cell(cell)
        return (id ?: newId()).also { store.cellPresets.put(CellPreset(it, Validate.name(name), cell)) }
    }

    fun applyCellPreset(id: String) {
        val p = store.cellPresets.find(id)
        if (!p.cell.registered) fail("邻区需要组合主小区使用。")
        if (p.cell.type == CellType.NR && Build.VERSION.SDK_INT < 29) fail("5G NR 基站模拟需要 Android 10 或更高版本。")
        requireXposed("基站模拟")
        stopAutoCaptureForSimulation()
        store.updateRuntime { it.copy(cells = listOf(p.cell), cellPresetId = id, cellEnabled = true, environmentName = "") }
    }

    fun applyCellGroup(ids: List<String>) {
        val group = cellGroup(ids.map(store.cellPresets::find), Build.VERSION.SDK_INT)
        requireXposed("基站模拟")
        stopAutoCaptureForSimulation()
        store.updateRuntime { it.copy(cells = group, cellPresetId = "", cellEnabled = true, environmentName = "") }
    }

    fun setCellEnabled(enabled: Boolean) {
        if (enabled) {
            requireXposed("基站模拟")
            if (store.runtime.value.cells.isEmpty()) fail("请先选择或创建基站预设。")
            stopAutoCaptureForSimulation()
        }
        store.updateRuntime { it.copy(cellEnabled = enabled) }
    }

    /** Applies all scanned serving and neighboring cells at once. */
    fun applyScannedCells(scanned: List<ScannedCell>): String {
        requireXposed("基站模拟")
        val cells = buildSimCells(scanned, Build.VERSION.SDK_INT)
        if (cells.isEmpty()) fail("没有可模拟的基站小区。")
        stopAutoCaptureForSimulation()
        store.updateRuntime { it.copy(cells = cells, cellPresetId = "", cellEnabled = true, environmentName = "") }
        store.log("已应用扫描到的 ${cells.size} 个基站小区")
        return "已模拟全部 ${cells.size} 个扫描到的基站小区"
    }

    fun setGnss(enabled: Boolean, count: Int) {
        if (enabled) {
            requireXposed("卫星模拟")
            if (Build.VERSION.SDK_INT < 30) fail("卫星状态模拟需要 Android 11 或更新版本。")
            stopAutoCaptureForSimulation()
        }
        if (count !in 4..32) fail("卫星数量应为 4–32。")
        store.updateSettings { it.copy(gnss = enabled, satellites = count) }
        if (store.runtime.value.gnssProfile != null) {
            store.updateRuntime { it.copy(gnssProfile = null) }
        }
    }

    fun scanWifi(): List<ScanRow<ScannedWifi>> = scanner.wifi().map {
        ScanRow(it.ssid.ifBlank { wifiPresetName("", "", it.bssid) }, "${it.bssid} · ${it.summary()}", it)
    }

    fun scanCells(): List<ScanRow<ScannedCell>> = scanner.cells().map { c ->
        val carrierText = if (c.mcc.isNotBlank() && c.mnc.isNotBlank()) " · ${carrier(c.mcc, c.mnc)} (${c.mcc}-${c.mnc})" else ""
        val title = "${c.type}$carrierText${if (c.registered) " · 已注册" else " · 邻区"}"
        val subtitle = formatCellMetrics(c.type, c.mcc, c.mnc, c.area, c.cid, c.pci, c.channel, c.measuredDbm, includeCarrier = false,
            registered = c.registered, bandwidthKhz = c.bandwidthKhz, timingAdvance = c.timingAdvance, quality = c.quality)
        ScanRow(title, listOf(c.subscriptionLabel, subtitle).filter { it.isNotEmpty() }.joinToString("\n"), c)
    }

    // ---- Environments -------------------------------------------------------------------------

    /**
     * Records where the phone really is together with what it hears there: a fresh real position
     * (GPS / fused / network), cell and Wi-Fi scan, plus a bounded GNSS indoor/outdoor reception
     * profile. Loading the record later puts all signals back together so they agree.
     */
    fun captureEnvironment(
        name: String,
        autoNameFromLocation: Boolean = false,
        timeText: String = "",
        folder: String = "",
    ): String {
        val r = store.runtime.value
        if (r.enabled || r.wifiEnabled || r.cellEnabled || store.settings.value.gnss || r.autoCapture) {
            fail("请先停止当前模拟或自动采集，再手动记录环境。")
        }
        val cleanFolder = folder.trim().let { if (it.isEmpty()) "" else Validate.folderName(it) }
        if (!autoNameFromLocation && name.isNotBlank()) Validate.name(name)
        val gnssProbe = runCatching { scanner.startGnssProbe() }.getOrNull()
        val (here, cells, wifi, gnss, scanNote) = try {
            val pos = deviceLocation()
            val c = runCatching { scanner.cells() }
            val w = runCatching { scanner.wifi() }
            val g = runCatching { gnssProbe?.awaitResult() }.getOrNull()
            CapturedSignals(pos, c.getOrDefault(emptyList()), w.getOrDefault(emptyList()), g,
                scanFailureNote(c.exceptionOrNull(), w.exceptionOrNull()))
        } finally {
            runCatching { gnssProbe?.close() }
        }
        val now = System.currentTimeMillis()
        val finalName = if (autoNameFromLocation || name.isBlank()) {
            val stamp = timeText.ifBlank { SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(now)) }
            val freshAddr = reverseGeocodeOnce(here)
            when {
                freshAddr.isNotBlank() -> buildDefaultEnvironmentName(freshAddr, stamp)
                name.isNotBlank() && !name.startsWith("位置环境 ") -> Validate.name(name)
                else -> buildDefaultEnvironmentName("", stamp)
            }
        } else {
            Validate.name(name)
        }
        val record = EnvironmentRecord(
            newId(),
            finalName,
            here,
            createdAt = now,
            cells = cells,
            wifi = wifi,
            gnss = gnss,
            deviceDistance = 0.0,
            note = scanNote,
            folder = cleanFolder,
            autoCaptured = false,
        )
        val nearby = store.transaction {
            val duplicate = store.environments.items.value.any {
                now - it.createdAt in 0..300000L && Geo.distance(here, it.position) < 10
            }
            if (cleanFolder.isNotEmpty()) store.updateEnvironmentFolders { (it + cleanFolder).distinct() }
            store.environments.put(record)
            duplicate
        }
        val gnssNote = gnss?.let { " · 卫星 ${it.scene.label}（${it.visibleSatellites} 颗）" }
            ?: " · 未获取卫星数据，请检查 GPS 和精确位置权限并在开阔处重试"
        val partial = if (scanNote.isEmpty()) "" else "（部分扫描失败，详见记录）"
        return "环境已记录$partial，$finalName · 基站 ${cells.size} 个 · Wi-Fi ${wifi.size} 个$gnssNote，可在「收藏 · 环境」查看" +
            if (nearby) "。附近 10 米内已有 5 分钟内的记录。" else ""
    }

    private data class CapturedSignals(
        val position: LatLon,
        val cells: List<ScannedCell>,
        val wifi: List<ScannedWifi>,
        val gnss: GnssProfile?,
        val scanNote: String,
    )

    fun renameEnvironment(id: String, name: String) =
        store.environments.replaceInPlace(store.environments.find(id).copy(name = Validate.name(name)))

    // ---- Environment folders & auto-capture --------------------------------------------------

    fun createEnvironmentFolder(name: String): String {
        val clean = Validate.folderName(name)
        val existing = store.environmentFolders.value + store.environments.items.value.mapNotNull { it.folder.trim().takeIf(String::isNotEmpty) }
        if (clean in existing) fail("文件夹「$clean」已存在。")
        if (existing.distinct().size >= Validate.MAX_FOLDERS) fail("文件夹数量已达上限（${Validate.MAX_FOLDERS}）。")
        store.updateEnvironmentFolders { it + clean }
        return clean
    }

    fun renameEnvironmentFolder(oldName: String, newName: String) = store.transaction {
        val oldClean = oldName.trim()
        if (oldClean.isEmpty()) fail("不能重命名「未分组」。")
        val nextClean = Validate.folderName(newName)
        if (oldClean == nextClean) return@transaction
        val existing = (store.environmentFolders.value + store.environments.items.value.mapNotNull { it.folder.trim().takeIf(String::isNotEmpty) }).distinct()
        if (nextClean in existing) fail("文件夹「$nextClean」已存在。")
        store.updateEnvironmentFolders { list ->
            val mapped = list.map { if (it == oldClean) nextClean else it }
            if (nextClean in mapped) mapped else mapped + nextClean
        }
        store.environments.updateAll { if (it.folder == oldClean) it.copy(folder = nextClean) else it }
    }

    fun deleteEnvironmentFolder(name: String) = store.transaction {
        val clean = name.trim()
        if (clean.isEmpty()) return@transaction
        store.updateEnvironmentFolders { it.filter { f -> f != clean } }
        store.environments.updateAll { if (it.folder == clean) it.copy(folder = "") else it }
    }

    fun moveEnvironmentsToFolder(ids: Set<String>, folder: String) = store.transaction {
        if (ids.isEmpty()) return@transaction
        val clean = folder.trim().let { if (it.isEmpty()) "" else Validate.folderName(it) }
        if (clean.isNotEmpty()) {
            store.updateEnvironmentFolders { list -> if (clean in list) list else list + clean }
        }
        store.environments.updateAll { if (it.id in ids) it.copy(folder = clean) else it }
    }

    fun setAutoCapture(enabled: Boolean) {
        if (!enabled) {
            synchronized(autoCaptureLock) {
                autoCaptureSession = null
                store.updateRuntime(persist = false) { it.copy(autoCapture = false) }
                AutoCaptureService.stop(app)
            }
            return
        }
        val c = capabilities(includePing = false)
        synchronized(autoCaptureLock) {
            if (autoCaptureSession != null) return
            if (!store.settings.value.privacyAccepted) fail("请先阅读并同意使用说明。")
            if (!autoCaptureAllowed()) fail("请先停止当前模拟（定位/卫星/Wi-Fi/基站）再开启自动采集。")
            if (!c.preciseLocation) fail("请先授予精确位置权限。")
            if (!c.locationEnabled) fail("请先打开系统定位开关。")
            val folders = (store.environmentFolders.value + store.environments.items.value.map { it.folder.trim() })
                .filter { it.isNotEmpty() }.toSet()
            if (AUTO_CAPTURE_FOLDER !in folders && folders.size >= Validate.MAX_FOLDERS) {
                fail("环境文件夹已达上限，请先腾出一个文件夹以开启自动采集。")
            }
            store.updateEnvironmentFolders { it + AUTO_CAPTURE_FOLDER }
            val session = ++nextAutoCaptureSession
            autoCaptureSession = session
            try {
                AutoCaptureService.start(app, session)
            } catch (e: Exception) {
                autoCaptureSession = null
                throw e
            }
        }
    }

    private fun autoCaptureAllowed(): Boolean {
        val r = store.runtime.value
        val s = store.settings.value
        return s.privacyAccepted && !r.enabled && !r.wifiEnabled && !r.cellEnabled && !s.gnss
    }

    internal fun activateAutoCapture(session: Long): Boolean = synchronized(autoCaptureLock) {
        if (autoCaptureSession != session || !autoCaptureAllowed()) return@synchronized false
        store.updateRuntime(persist = false) { it.copy(autoCapture = true, autoCaptureCount = 0, autoCaptureLastAt = 0L) }
        true
    }

    internal fun finishAutoCapture(session: Long) = synchronized(autoCaptureLock) {
        if (autoCaptureSession == session) {
            autoCaptureSession = null
            store.updateRuntime(persist = false) { it.copy(autoCapture = false) }
        }
    }

    internal fun saveAutoCapturedEnvironment(
        session: Long,
        position: LatLon,
        cells: List<ScannedCell>,
        wifi: List<ScannedWifi>,
        gnss: GnssProfile?,
        scanNote: String = "",
    ): Boolean {
        Validate.coordinate(position)
        synchronized(autoCaptureLock) {
            if (autoCaptureSession != session || !autoCaptureAllowed()) return false
        }
        val now = System.currentTimeMillis()
        val stamp = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(now))
        val addr = reverseGeocodeOnce(position)
        val finalName = buildDefaultEnvironmentName(addr, stamp)
        val record = EnvironmentRecord(
            id = newId(),
            name = finalName,
            position = position,
            createdAt = now,
            cells = cells,
            wifi = wifi,
            gnss = gnss,
            deviceDistance = 0.0,
            note = scanNote,
            folder = AUTO_CAPTURE_FOLDER,
            autoCaptured = true,
        )
        return synchronized(autoCaptureLock) {
            if (autoCaptureSession != session || !autoCaptureAllowed()) return@synchronized false
            val maxRecords = store.settings.value.autoCaptureMaxRecords
            store.environments.putPruning(record) { selectPrunedAutoCaptureIds(it, maxRecords) }
            store.updateRuntime(persist = false) {
                it.copy(autoCaptureCount = it.autoCaptureCount + 1, autoCaptureLastAt = now)
            }
            true
        }
    }

    fun clearAutoCapturedEnvironments(): Int {
        val ids = store.environments.items.value.filter { it.autoCaptured }.map { it.id }.toSet()
        if (ids.isNotEmpty()) store.environments.remove(ids)
        return ids.size
    }

    fun environmentStorageStats(): Triple<Int, Int, Long> {
        val all = store.environments.items.value
        val autoCount = all.count { it.autoCaptured }
        return Triple(all.size, autoCount, store.environmentsStorageBytes())
    }

    // ---- Consistency checks & environment replay ----------------------------------------------

    fun checkEnvironmentConsistency(id: String): List<ConsistencyWarning> {
        val e = store.environments.find(id)
        val cells = buildSimCells(e.cells, Build.VERSION.SDK_INT)
        val wifiScan = buildSimWifiScan(e.wifi)
        return checkEnvironmentConsistency(cells, wifiScan.size, scanner.currentRadioState())
    }

    fun checkCellConsistency(cells: List<CellSpec>): List<ConsistencyWarning> =
        checkEnvironmentConsistency(cells, 0, scanner.currentRadioState())

    fun checkWifiConsistency(wifiCount: Int): List<ConsistencyWarning> =
        checkEnvironmentConsistency(emptyList(), wifiCount, scanner.currentRadioState())

    /** Loads the location, cells, Wi-Fi and GNSS reception profile of a record and starts simulating together. */
    fun applyEnvironment(id: String, target: LatLon? = null): String {
        requireXposed("位置环境载入")
        ensureReady()
        val e = store.environments.find(id)
        Validate.coordinate(target ?: e.position)
        val cells = buildSimCells(e.cells, Build.VERSION.SDK_INT)
        val wifiScan = buildSimWifiScan(e.wifi)
        if (target != null && cells.isEmpty() && wifiScan.isEmpty() && e.gnss == null)
            fail("这条记录没有可借用的环境信息。")
        stopAutoCaptureForSimulation()
        val wifi = primaryWifi(wifiScan)
        val nextSeed = SecureRandom().nextLong()
        store.updateRuntime {
            _joystickGeneration.value++
            applyEnvironmentRuntime(it, e, cells, wifi, wifiScan, nextSeed, target)
        }
        SimulationService.start(app)
        val gnssNote = e.gnss?.let { " · 卫星 ${it.scene.label}" }.orEmpty()
        if (target != null) {
            val message = "已在选中位置借用「${e.name}」· 基站 ${cells.size} 个 · Wi-Fi ${wifiScan.size} 个$gnssNote"
            store.log(message)
            return message
        }
        store.log("已载入并开始模拟环境：${e.name}（基站 ${cells.size} 个 · Wi-Fi ${wifiScan.size} 个$gnssNote）")
        return "已开始模拟环境「${e.name}」· 基站 ${cells.size} 个 · Wi-Fi ${if (wifiScan.isNotEmpty()) "${wifiScan.size} 个热点" else "未采集"}$gnssNote"
    }

    // ---- Settings -----------------------------------------------------------------------------

    fun setFixedBearing(degrees: Int?) {
        val settings = store.updateSettings { it.copy(fixedBearing = degrees?.mod(360)) }
        if (running && !settings.xposed) SimulationService.nudge()
    }

    fun updateSettings(change: (Settings) -> Settings) {
        var privacyRevoked = false
        var nudgeMock = false
        store.updateSettings { old ->
            val next = change(old)
            Validate.inRange(next.interval.toDouble(), 100.0, 60000.0, "上报间隔应为 100–60,000 毫秒。")
            Validate.inRange(next.speedMultiplier, 0.01, 1000.0, "速度倍率应为 0.01–1000。")
            Validate.inRange(next.customSpeedKmh, 0.0, 3600.0, "速度应为 0–3,600 km/h。")
            Validate.inRange(next.accuracy, 0.0, 1_000_000.0, "精度范围为 0–1,000,000 米。")
            Validate.inRange(next.altitude, -12000.0, 100000.0, "海拔范围为 -12,000–100,000 米。")
            Validate.inRange(next.joystickLockSeconds.toDouble(), 1.0, 10.0, "摇杆自动锁定时间应为 1–10 秒。")
            Validate.inRange(next.autoCaptureIntervalSec.toDouble(), 15.0, 3600.0, "自动采集间隔应为 15–3,600 秒。")
            Validate.inRange(next.autoCaptureDistanceMeters.toDouble(), 10.0, 5000.0, "移动距离阈值应为 10–5,000 米。")
            Validate.inRange(next.autoCaptureMaxRecords.toDouble(), 20.0, Validate.MAX_ENVIRONMENTS.toDouble(), "自动采集保留上限应为 20–${Validate.MAX_ENVIRONMENTS} 条。")
            Validate.packages(next.packages)
            next.appPoints.forEach { (pkg, point) ->
                if (pkg !in next.packages) fail("独立位置只能用于选中的应用。")
                Validate.coordinate(point)
            }
            if (next.backend != old.backend) {
                if (running) fail("请先停止当前模拟。")
                if (!next.xposed) store.updateRuntime { it.copy(wifiEnabled = false, cellEnabled = false) }
            }
            privacyRevoked = old.privacyAccepted && !next.privacyAccepted
            nudgeMock = running && !next.xposed && (next.altitude != old.altitude || next.autoAltitude != old.autoAltitude)
            if (next.xposed) next else next.copy(gnss = false)
        }
        if (privacyRevoked || !store.settings.value.xposed) autoArea.clear()
        if (privacyRevoked) {
            setAutoCapture(false)
            stop()
            JoystickService.command(app, false)
        } else if (nudgeMock) {
            SimulationService.nudge()
        }
    }

    fun clearLogs() {
        store.clearLogs()
        runCatching { crashFile.delete() }
    }

    fun clearAll() {
        autoArea.clear()
        history.clear()
        setAutoCapture(false)
        stop()
        JoystickService.command(app, false)
        val routeIds = store.routes.items.value.map { it.id }
        store.transaction {
            RecordKind.entries.forEach { list(it).clear() }
            store.updateEnvironmentFolders { emptyList() }
            store.database.purge()
        }
        // The selected route, caches and environment overrides are gone with the rest.
        store.updateRuntime {
            it.copy(
                mode = SimMode.POINT, routeId = "", routeName = "", anchor = null, paused = false,
                positionSet = false, progress = 0.0, routeIndex = 0, speed = 0.0,
                wifiEnabled = false, wifi = null, wifiScan = emptyList(), wifiPresetId = "",
                cellEnabled = false, cells = emptyList(), cellPresetId = "", environmentName = "", gnssProfile = null,
                autoElevation = null, autoElevationPoint = null, routeElevations = emptyList(), routeElevationHash = "",
            )
        }
        store.updateSettings { it.copy(gnss = false) }
        synchronized(plans) { plans.clear() }
        routeIds.forEach { bridge.invalidateRoute(it) }
        router.clear()
        ElevationLookup.clear()
        clearLogs()
    }

    // ---- Search -------------------------------------------------------------------------------

    private fun requireOnline() {
        if (!store.settings.value.privacyAccepted) fail("请先阅读并同意隐私说明，再使用在线地图或搜索。")
    }

    /** "lat, lon" goes straight to that point; AMap with a key, otherwise OpenStreetMap near [near]. */
    fun search(query: String, near: LatLon? = null): List<Place> {
        val raw = query.trim()
        val system = CoordinateSystem.prefix(raw)
        val pair = if (system == null) raw else raw.dropWhile { it.isLetterOrDigit() || it == '-' }.trimStart(' ', ':', '：')
        COORDINATES.find(pair)?.let { m ->
            val p = LatLon(m.groupValues[1].toDouble(), m.groupValues[2].toDouble())
            val input = system ?: CoordinateSystem.WGS
            val point = input.toWgs(p) ?: fail("坐标超出范围")
            return listOf(Place(String.format(Locale.ROOT, "%.6f, %.6f", p.lat, p.lon), "坐标（${input.label}）", point, coordinateOnly = true))
        }
        if (system != null) fail("请输入坐标系、纬度和经度，例如 GCJ-02 31.23,121.47")
        val q = query.trim()
        if (q.isEmpty() || q.length > 200) fail("请输入 1–200 字的地点关键词。")
        requireOnline()
        if (!amap.ready) return OpenGeocoder.keyless.search(q, near)
        // AMap has almost no overseas places; try OpenStreetMap before reporting nothing.
        return amap.search(q, near).ifEmpty { runCatching { OpenGeocoder.search(q, near) }.getOrDefault(emptyList()) }
    }

    /** Addresses already looked up, per ~1 m cell: the selected point and the simulated one share them. */
    private val addressCache = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > 200
    }

    fun clearMapMemory() {
        synchronized(addressCache) { addressCache.clear() }
        router.clear()
        ElevationLookup.clear()
        synchronized(plans) { plans.clear() }
    }

    private fun addressKey(p: LatLon) = String.format(
        Locale.ROOT, "%d:%b:%.5f,%.5f", sdkKeyRevision.value, amap.ready, p.lat, p.lon,
    )

    /**
     * Cancellable suspend version of [reverseGeocode]: uses coroutine [delay] between retries so
     * tapping another point cancels the stale lookup immediately without blocking a thread.
     */
    suspend fun reverseGeocodeSuspend(p: LatLon): String {
        if (!store.settings.value.privacyAccepted) return ""
        val key = addressKey(p)
        synchronized(addressCache) { addressCache[key] }?.let { return it }
        if (!amap.ready) {
            val result = scope.keylessAddress { OpenGeocoder.reverseSuspend(p) }
            if (result.isNotBlank()) synchronized(addressCache) { addressCache[key] = result }
            return result
        }
        var result = ""
        for (attempt in 0 until 3) {
            if (attempt > 0) delay(1500L * attempt)
            result = lookupAddressSuspend(p)
            if (result.isNotEmpty()) break
        }
        if (result.isNotEmpty()) synchronized(addressCache) { addressCache[key] = result }
        return result
    }

    private suspend fun lookupAddressSuspend(p: LatLon): String {
        if (!amap.ready) return try { OpenGeocoder.reverseSuspend(p) } catch (e: CancellationException) { throw e } catch (_: Exception) { "" }
        return try {
            withContext(Dispatchers.IO) { amap.reverse(p) }.ifBlank { OpenGeocoder.reverseSuspend(p) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AmapSdk.AmapError) {
            if (e.outOfCoverage) try { OpenGeocoder.reverseSuspend(p) } catch (ce: CancellationException) { throw ce } catch (_: Exception) { "" } else ""
        } catch (_: Exception) {
            ""
        }
    }

    /**
     * Address of [p]: cached when known, else looked up (AMap with a key, else OpenStreetMap), retried
     * twice because the free service often times out or rate-limits. "" when nothing could be found;
     * never throws (it is looked up automatically as the position changes).
     */
    fun reverseGeocode(p: LatLon): String {
        if (!store.settings.value.privacyAccepted) return ""
        val key = addressKey(p)
        synchronized(addressCache) { addressCache[key] }?.let { return it }
        var result = ""
        for (attempt in 0 until 3) {
            if (attempt > 0) Thread.sleep(1500L * attempt)
            result = lookupAddress(p)
            if (result.isNotEmpty()) break
        }
        if (result.isNotEmpty()) synchronized(addressCache) { addressCache[key] = result }
        return result
    }

    private fun reverseGeocodeOnce(p: LatLon): String {
        if (!store.settings.value.privacyAccepted || !p.valid) return ""
        val key = addressKey(p)
        synchronized(addressCache) { addressCache[key] }?.let { return it }
        val result = lookupAddress(p)
        if (result.isNotEmpty()) synchronized(addressCache) { addressCache[key] = result }
        return result
    }

    private fun lookupAddress(p: LatLon): String {
        if (!amap.ready) return runCatching { OpenGeocoder.reverse(p) }.getOrDefault("")
        return try {
            amap.reverse(p).ifBlank { runCatching { OpenGeocoder.reverse(p) }.getOrDefault("") }
        } catch (e: AmapSdk.AmapError) {
            if (e.outOfCoverage) runCatching { OpenGeocoder.reverse(p) }.getOrDefault("") else ""
        } catch (_: Exception) {
            ""
        }
    }

    fun checkMapKey(): String {
        requireOnline()
        if (!amap.ready) fail("还没有填写高德 Key。")
        keyCheck = null
        val key = store.sdkKey.value
        try {
            amap.reverse(LatLon(39.9042, 116.4074))
            keyCheck = key to null
            router.clear()
            _sdkKeyRevision.value++
        } catch (e: AmapSdk.AmapError) {
            if (e.code.toIntOrNull() in KEY_REJECTED) {
                keyCheck = key to e.message
                _sdkKeyRevision.value++
            }
            fail(e.message.orEmpty())
        }
        return "高德 Key 验证通过，官方地图、搜索、地址和路线可用"
    }

    private val _sdkKeyRevision = MutableStateFlow(0)
    /** Increments whenever the saved AMap key is modified or re-validated. */
    val sdkKeyRevision: StateFlow<Int> = _sdkKeyRevision.asStateFlow()

    @Volatile private var keyCheck: Pair<String, String?>? = null

    /**
     * Why the saved AMap Android key cannot be used (it does not authenticate), or null when it works
     * or cannot be checked right now (no network). Checked once per key and process. Blocking.
     */
    fun amapKeyProblem(): String? {
        val key = store.sdkKey.value
        if (key.isEmpty() || !store.settings.value.privacyAccepted) return null
        keyCheck?.let { if (it.first == key) return it.second }
        val problem = try {
            amapSdk.reverse(LatLon(39.9042, 116.4074))
            null
        } catch (e: AmapSdk.AmapError) {
            // Only answers that mean "this key will never work here"; quota (1004), rate limits
            // (1005/1010) and missing search permissions (1003/1012) do not affect the map itself.
            if (e.code.toIntOrNull() in KEY_REJECTED) e.message else return null
        } catch (_: Exception) {
            return null
        }
        keyCheck = key to problem
        return problem
    }

    private val KEY_REJECTED = setOf(1001, 1002, 1008, 1009, 1013)

    /** Saves the AMap Android key; saving is also consent to the AMap SDK privacy terms. */
    fun setSdkKey(key: String) {
        val trimmed = key.trim()
        Validate.mapKey(trimmed)
        keyCheck = null
        router.clear()
        store.setSdkKey(trimmed)
        _sdkKeyRevision.value++
    }

    /** Optional custom-map-style id (from the AMap console); empty restores the default map. */
    fun setSdkStyleId(id: String) {
        store.setSdkStyleId(id)
    }

    /**
     * Advisory (manual only): the public exit IP's location against the simulated point. The module
     * cannot forge the IP; a large gap means apps that cross-check IP geolocation can still tell.
     */
    fun checkExitIp(): String {
        requireOnline()
        val r = IpLocator.lookup()
        val where = "出口 IP${if (r.ip.isNotEmpty()) " ${r.ip}" else ""} 定位：${r.place.ifEmpty { "未知" }}（${r.source}）"
        val run = store.runtime.value
        if (!run.enabled) return "$where。当前未在模拟，仅供参考。"
        val ip = r.position ?: return "$where。无法取得 IP 坐标，请自行判断是否与模拟点一致。"
        val km = Geo.distance(run.position, ip) / 1000
        val d = String.format(Locale.ROOT, "%,.0f", km)
        return when {
            km < 50 -> "$where。距模拟点约 $d km，基本一致。"
            km < 300 -> "$where。距模拟点约 $d km，偏差较大（约省级范围）。"
            else -> "$where。距模拟点约 $d km，明显不一致：钉钉等可据 IP 识别，请改用对应地区的代理/VPN。"
        }
    }

    // ---- Backup -------------------------------------------------------------------------------

    private fun openTruncatedOutput(uri: Uri) =
        (runCatching { app.contentResolver.openOutputStream(uri, "wt") }.getOrNull() ?: app.contentResolver.openOutputStream(uri))
            ?: fail("无法写入文件。")

    fun exportEnvironmentsTo(uri: Uri, ids: Set<String>) {
        val records = store.environments.items.value.filter { it.id in ids }
        if (records.isEmpty() || records.size != ids.size) fail("环境记录已变更，请重新选择。")
        val data = Backup.V3(environments = records, environmentFolders = records.map { it.folder }.filter(String::isNotBlank).distinct())
        val file = stageBackup(data, false)
        try { copyBackup(file, uri) } finally { file.delete() }
    }

    internal fun stageBackup(data: Backup.V3 = Backup.snapshot(store), gzip: Boolean = true): java.io.File {
        app.cacheDir.listFiles()?.filter { it.name.startsWith("geoshift-") &&
            (it.name.endsWith(".backup") || it.name.endsWith(".backup.gz")) &&
            System.currentTimeMillis() - it.lastModified() > 86400000L }?.forEach { it.delete() }
        val file = java.io.File.createTempFile("geoshift-", if (gzip) ".backup.gz" else ".backup", app.cacheDir)
        try {
            file.outputStream().use { BackupStreams.write(data, it, gzip) }
            return file
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
    }

    internal fun copyBackup(file: java.io.File, uri: Uri) {
        openTruncatedOutput(uri).use { out -> file.inputStream().use { it.copyTo(out) } }
        val input = app.contentResolver.openInputStream(uri) ?: fail("文件已写出，但无法回读校验。")
        if (!BackupStreams.digest(input).contentEquals(BackupStreams.digest(file.inputStream()))) {
            fail("文件校验失败，请更换存储位置重新导出。")
        }
        if (file.name.endsWith(".gz")) app.getSharedPreferences("backups", 0).edit().putLong("verified", System.currentTimeMillis()).apply()
    }

    internal fun preview(uri: Uri) = BackupStreams.read {
        app.contentResolver.openInputStream(uri) ?: fail("无法读取文件。")
    }

    internal fun restore(data: Backup.V3, fromTrash: Boolean = false): Int {
        val count = store.transaction {
            val result = Backup.import(store, data)
            if (fromTrash) {
                for ((kind, records) in with(Backup) { data.groups() }) {
                    store.database.discard(kind.name, records.map { it.id })
                }
            }
            result
        }
        data.preferences?.let { store.updateSettings(it::applyTo) }
        if (data.routes.isNotEmpty()) {
            val ids = data.routes.mapTo(HashSet()) { it.id }
            synchronized(plans) { ids.forEach { plans.remove(it) } }
            ids.forEach { bridge.invalidateRoute(it) }
            val r = store.runtime.value
            val route = data.routes.firstOrNull { it.id == r.routeId }
            if (route != null) {
                if (r.enabled && r.routeMode) stop()
                store.updateRuntime {
                    if (it.routeId != route.id) it else it.copy(
                        routeName = route.name, position = if (it.routeMode) route.points.first() else it.position,
                        progress = 0.0, routeIndex = 0, paused = false, anchor = null,
                        routeElevations = emptyList(), routeElevationHash = "")
                }
            }
        }
        return count
    }

    // ---- GPX Routes ---------------------------------------------------------------------------

    fun importGpx(uri: Uri): Pair<String, Int> {
        val bytes = app.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (out.size() + n > 8 * 1024 * 1024) fail("GPX 文件不能超过 8 MB。")
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        } ?: fail("无法读取 GPX 文件。")
        val parsed = Gpx.parse(String(bytes, Charsets.UTF_8))
        val name = parsed.name.ifBlank { "GPX 路线（${parsed.points.size} 点）" }
        val routeId = saveRoute(name, parsed.points, profile = RoadProfile.STRAIGHT)
        val actualCount = runCatching { store.routes.find(routeId).points.size }.getOrDefault(parsed.points.size)
        return name to actualCount
    }

    fun exportGpx(id: String, uri: Uri) {
        val route = store.routes.find(id)
        val xml = Gpx.export(route.name, route.points)
        openTruncatedOutput(uri).use { it.write(xml.toByteArray(Charsets.UTF_8)) }
    }

    /** Formats a shareable diagnostic snapshot with device info, all hook reports and full stacks. */
    fun buildDiagnosticReport(): String {
        val s = store.settings.value
        val r = store.runtime.value
        val c = caps.value
        val reports = bridge.reports.value
        val sessionAt = bridge.sessionStartedAt.value
        val now = System.currentTimeMillis()
        return buildString {
            appendLine("=== Geoshift 诊断报告 ===")
            appendLine("App: Geoshift $VERSION (code ${BuildConfig.VERSION_CODE})")
            appendLine("Android SDK ${Build.VERSION.SDK_INT} · ${s.backend.name} · 模拟开启=${r.enabled}")
            appendLine("低性能模式 ${if (s.lowPerformanceMode) "开启" else "关闭"}")
            appendLine("框架连接=${c.framework != null} · 模块运行=${c.hookActive}")
            for ((key, rep) in reports.entries.sortedBy { it.key }) {
                val gnssActive = s.gnss || (r.enabled && r.gnssProfile != null)
                val status = Diagnostics.classify(key, rep, r.enabled, s.hideEnvironment, r.wifiEnabled, sessionAt, now, r.cellEnabled, gnssActive)
                appendLine("检查项 ${if (rep.ok) "通过" else "异常"} · ${status.label}")
            }
            if (reports.isEmpty()) appendLine("暂无检查结果")
            appendLine("已省略设备标识、坐标、日志、堆栈和进程名称。")
        }
    }

    companion object {
        @Volatile private var instance: Geoshift? = null
        private val crashHandlerInstalled = AtomicBoolean(false)
        fun get(context: Context): Geoshift = instance ?: synchronized(this) { instance ?: Geoshift(context).also { instance = it } }

        val CARRIERS = listOf(Triple("中国移动", "460", "00"), Triple("中国联通", "460", "01"), Triple("中国电信", "460", "11"), Triple("中国广电", "460", "15"))

        fun carrier(mcc: String, mnc: String): String =
            carrierName(mcc, mnc) ?:
                if (mcc.isNotBlank() && mnc.isNotBlank() && mcc != "460") "MCC $mcc / MNC $mnc" else "未知运营商"

        val VERSION: String get() = BuildConfig.VERSION_NAME

        /** "lat, lon" typed into the search box. */
        private val COORDINATES = Regex("""^\s*(-?\d{1,2}(?:\.\d+)?)\s*[,，\s]\s*(-?\d{1,3}(?:\.\d+)?)\s*$""")
    }
}
