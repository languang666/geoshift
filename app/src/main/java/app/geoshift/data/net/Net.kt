package app.geoshift.data.net

import app.geoshift.BuildConfig
import app.geoshift.core.Geo
import app.geoshift.core.LatLon
import app.geoshift.core.RoutePlan
import app.geoshift.core.SimConfig
import app.geoshift.core.TerrainElevation
import app.geoshift.data.Place
import app.geoshift.data.RoadProfile
import app.geoshift.data.UserError
import app.geoshift.data.fail
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

/** HTTPS GET; returns the body of a 2xx reply (or of [allowStatus]). Errors are [UserError]s in Chinese. */
fun httpText(url: String, allowStatus: Int = -1, maxBytes: Int = 8 * 1024 * 1024): String =
    httpTextSync(url, allowStatus, maxBytes, null) {}

/** Cancellable coroutine variant of [httpText] that disconnects the socket immediately on cancellation. */
suspend fun httpTextSuspend(
    url: String, allowStatus: Int = -1, maxBytes: Int = 8 * 1024 * 1024,
    connectMs: Int = 8000, readMs: Int = 15000,
): String =
    withContext(Dispatchers.IO) {
        val connRef = AtomicReference<HttpURLConnection?>()
        val handle = currentCoroutineContext()[Job]?.invokeOnCompletion { connRef.get()?.disconnect() }
        try {
            httpTextSync(url, allowStatus, maxBytes, connRef, connectMs, readMs) { currentCoroutineContext().ensureActive() }
        } finally {
            handle?.dispose()
        }
    }

private inline fun httpTextSync(
    url: String,
    allowStatus: Int,
    maxBytes: Int,
    connRef: AtomicReference<HttpURLConnection?>?,
    connectMs: Int = 8000,
    readMs: Int = 15000,
    checkActive: () -> Unit,
): String {
    checkActive()
    val connection = try {
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = connectMs
            readTimeout = readMs
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", "Geoshift/${BuildConfig.VERSION_NAME} (Android; app.geoshift; +https://github.com/languang666/geoshift)")
            setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.5")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        checkActive()
        fail("网络请求失败（${e.javaClass.simpleName}）。")
    }
    connRef?.set(connection)
    try {
        checkActive()
        val code = try {
            connection.responseCode
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            checkActive()
            fail("连接失败（${e.javaClass.simpleName}），请检查网络后重试。")
        }
        if (code !in 200..299 && code != allowStatus) fail(if (code == 429) "请求太频繁，请稍后再试。" else "服务暂时不可用（HTTP $code），请稍后重试。")
        val stream = (if (code in 200..299) connection.inputStream else connection.errorStream) ?: fail("服务没有返回内容（HTTP $code）。")
        stream.use {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                checkActive()
                val n = try {
                    it.read(buffer)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    checkActive()
                    fail("读取响应失败（${e.javaClass.simpleName}），请重试。")
                }
                if (n < 0) break
                total += n
                if (total > maxBytes) fail("响应过大。")
                out.write(buffer, 0, n)
            }
            return out.toString("UTF-8")
        }
    } finally {
        connRef?.set(null)
        connection.disconnect()
    }
}

private fun enc(v: String) = URLEncoder.encode(v, "UTF-8")

/** Keyless search (Photon) and address lookup (Nominatim) on OpenStreetMap data. */
object OpenGeocoder {
    private val rateLimit = AddressRateLimit()

    internal val keyless = KeylessSearch(
        photon = { query, near -> parsePhoton(searchText(photonUrl(query, near))) },
        fallback = { query ->
            awaitSlot { Thread.sleep(it) }
            val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=10&accept-language=zh-CN,zh,en&q=${enc(query)}"
            parseNominatim(searchText(url))
        },
    )

    private fun searchText(url: String) =
        httpTextSync(url, -1, 1024 * 1024, null, connectMs = 3500, readMs = 5000) {}

    fun search(query: String, near: LatLon?): List<Place> = parsePhoton(httpText(photonUrl(query, near)))

    private fun photonUrl(query: String, near: LatLon?): String {
        val bias = near?.let { String.format(Locale.ROOT, "&lat=%.5f&lon=%.5f&zoom=12&location_bias_scale=0", it.lat, it.lon) }.orEmpty()
        // lang=default: names as the map shows them (lang=zh falls back to English for most places).
        return "https://photon.komoot.io/api/?limit=15&lang=default&q=${enc(query)}$bias"
    }

    internal fun parseNominatim(body: String): List<Place> {
        val hits = JSONArray(body)
        val places = (0 until hits.length()).mapNotNull { i ->
            val hit = hits.optJSONObject(i) ?: return@mapNotNull null
            val point = LatLon(hit.optDouble("lat"), hit.optDouble("lon"))
            if (!point.valid) return@mapNotNull null
            val address = hit.optString("display_name").trim()
            val name = hit.optString("name").trim().ifEmpty { address.substringBefore(',') }
            if (name.isBlank()) return@mapNotNull null
            Place(name, address.removePrefix(name).trimStart(',', ' '), point)
        }.distinctBy { it.name to it.address }
        if (hits.length() > 0 && places.isEmpty()) fail("备用搜索返回的地点数据无效。")
        return places
    }

    internal fun parsePhoton(body: String): List<Place> {
        val features = JSONObject(body).getJSONArray("features")
        val places = (0 until features.length()).mapNotNull { i ->
            val f = features.optJSONObject(i) ?: return@mapNotNull null
            val c = f.optJSONObject("geometry")?.optJSONArray("coordinates") ?: return@mapNotNull null
            val p = LatLon(c.optDouble(1), c.optDouble(0)).takeIf { it.valid } ?: return@mapNotNull null
            val props = f.optJSONObject("properties") ?: JSONObject()
            val name = props.optString("name").ifEmpty { props.optString("street") }.ifEmpty { return@mapNotNull null }
            Place(name, address(props, name), p)
        }.distinctBy { it.name to it.address }
        if (features.length() > 0 && places.isEmpty()) fail("搜索返回的地点数据无效。")
        return places
    }

    private inline fun awaitSlot(wait: (Long) -> Unit) {
        while (true) {
            val remaining = rateLimit.waitMs(android.os.SystemClock.elapsedRealtime())
            if (remaining == 0L) return
            wait(remaining)
        }
    }

    fun reverse(p: LatLon): String {
        awaitSlot { Thread.sleep(it) }
        val raw = runCatching {
            httpText(String.format(Locale.ROOT,
                "https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=18&accept-language=zh-CN,zh,en&lat=%.6f&lon=%.6f", p.lat, p.lon))
        }.getOrNull() ?: return ""
        return parseReverse(raw)
    }

    suspend fun reverseSuspend(p: LatLon): String {
        awaitSlot { delay(it) }
        val raw = try {
            httpTextSuspend(String.format(Locale.ROOT,
                "https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=18&accept-language=zh-CN,zh,en&lat=%.6f&lon=%.6f", p.lat, p.lon),
                maxBytes = 256 * 1024, connectMs = 3000, readMs = 4000)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            return ""
        }
        return parseReverse(raw)
    }

    internal fun parseReverse(raw: String): String {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return ""
        if (json.has("error")) return ""
        fun JSONObject.field(key: String) = if (isNull(key)) "" else optString(key).trim()
        val full = json.field("display_name")
        val a = json.optJSONObject("address") ?: return full
        val country = a.field("country_code")
        // Preserve the provider's local order and separators outside Chinese addresses.
        if (country.isNotEmpty() && !country.equals("cn", true) && full.isNotEmpty()) return full
        fun fields(vararg keys: String) = keys.map { a.field(it) }.filter { it.isNotBlank() }
        val region = fields("province", "state", "prefecture", "city", "municipality")
        val district = fields("city_district", "county", "district", "borough")
        val local = fields("town", "township", "suburb", "village", "quarter", "neighbourhood", "residential")
        val street = listOf("road", "pedestrian", "footway", "path")
            .firstNotNullOfOrNull { a.field(it).ifBlank { null } }.orEmpty()
        val number = a.field("house_number")
        val name = json.field("name").ifBlank { a.field("building") }
        // A municipality can occur twice in display_name, with an otherwise missing district between.
        val missingDistrict = if (district.isEmpty() && country.equals("cn", true)) {
            full.split(',').map { it.trim() }.asReversed()
                .dropWhile { it !in region }
                .takeWhile { it !in local && it != street && it != name && it != number }
                .firstOrNull { it !in region && !it.endsWith("小区") && (it.endsWith("区") || it.endsWith("县")) }
        } else null
        val parts = (region + district + listOfNotNull(missingDistrict) + local + listOf(street, number))
            .filter { it.isNotBlank() }.distinct()
        if (street.isBlank() && number.isBlank() && name.isBlank() && full.isNotEmpty()) return full
        val base = parts.joinToString("")
        if (name.isBlank() || name in parts) return base.ifBlank { full }
        return if (number.lastOrNull()?.isDigit() == true) "$base · $name" else base + name
    }

    private fun address(props: JSONObject, name: String): String {
        val parts = listOf("state", "city", "district", "county", "street", "housenumber")
            .map { props.optString(it).trim() }.filter { it.isNotEmpty() && it != name }.distinct()
        return if (props.optString("countrycode").equals("CN", true)) parts.joinToString("")
        else (parts.reversed() + listOfNotNull(props.optString("country").takeIf { it.isNotEmpty() })).joinToString(", ")
    }
}

/** Public exit-IP location; [position] is WGS-84 when known. */
data class IpResult(val ip: String, val place: String, val position: LatLon?, val source: String)

object IpLocator {
    /** ipwho.is: worldwide, keyless. */
    fun lookup(): IpResult {
        val r = runCatching { JSONObject(httpText("https://ipwho.is/", maxBytes = 256 * 1024)) }.getOrElse { if (it is UserError) throw it else fail("IP 定位服务返回了无法识别的内容。") }
        if (!r.optBoolean("success", true) && r.has("message")) fail("IP 定位服务返回错误：${r.optString("message")}")
        val clean = { s: String -> s.takeUnless { it == "[]" }.orEmpty().trim() }
        val country = clean(r.optString("country"))
        val region = clean(r.optString("region"))
        val city = clean(r.optString("city"))
        val place = listOf(country, if (region == city) "" else region, city).filter { it.isNotEmpty() }.joinToString(" · ")
        val p = LatLon(r.optDouble("latitude", Double.NaN), r.optDouble("longitude", Double.NaN)).takeIf { it.valid }
        return IpResult(r.optString("ip"), place, p, "ipwho.is")
    }
}

/**
 * Snaps route sections to real roads: AMap route planning with the user's key (better road data in China),
 * otherwise the public OSRM servers of FOSSGIS (OpenStreetMap). Coordinates in and out are WGS-84.
 */
class RoadRouter(private val amap: AmapSdk) {
    val source get() = if (amap.ready) "高德" else "OpenStreetMap"
    private val cache = object : LinkedHashMap<String, List<LatLon>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<LatLon>>) = size > 200
    }
    private var lastAmap = 0L

    fun clear() {
        synchronized(cache) { cache.clear() }
    }

    /** Road path across all [waypoints] in order. Batches OSRM multi-point requests in chunks of 50. */
    fun route(profile: RoadProfile, waypoints: List<LatLon>): List<LatLon> {
        if (waypoints.size < 2 || !profile.road) return waypoints
        if (!amap.ready && waypoints.size > 2) {
            cachedOsrmMulti(profile, waypoints)?.let { return it }
            val road = join(chunkWaypoints(waypoints).map { chunk -> osrmMany(profile, chunk) })
            return finishOsrmMulti(profile, waypoints, road)
        }
        return join(waypoints.zipWithNext { a, b -> section(profile, a, b) })
    }

    /** Coroutine-cancellable variant of [route]. */
    suspend fun routeSuspend(profile: RoadProfile, waypoints: List<LatLon>): List<LatLon> {
        if (waypoints.size < 2 || !profile.road) return waypoints
        if (!amap.ready && waypoints.size > 2) {
            cachedOsrmMulti(profile, waypoints)?.let { return it }
            val chunks = chunkWaypoints(waypoints)
            val road = join(chunks.map { chunk -> osrmManySuspend(profile, chunk) })
            return finishOsrmMulti(profile, waypoints, road)
        }
        return join(waypoints.zipWithNext { a, b -> sectionSuspend(profile, a, b) })
    }

    private fun cachedOsrmMulti(profile: RoadProfile, waypoints: List<LatLon>): List<LatLon>? {
        val multiKey = osrmMultiKey(profile, waypoints)
        synchronized(cache) { cache[multiKey]?.let { return it } }
        val allCached = waypoints.zipWithNext().all { (a, b) ->
            val k = String.format(Locale.ROOT, "osrm|%s|%.6f,%.6f|%.6f,%.6f", profile.osrm, a.lat, a.lon, b.lat, b.lon)
            synchronized(cache) { cache.containsKey(k) }
        }
        return if (allCached) join(waypoints.zipWithNext { a, b -> section(profile, a, b) }) else null
    }

    private fun finishOsrmMulti(profile: RoadProfile, waypoints: List<LatLon>, road: List<LatLon>): List<LatLon> {
        val path = ArrayList<LatLon>(road.size + 2)
        path.add(waypoints.first())
        for (p in road) if (Geo.distance(path.last(), p) > 0.5) path.add(p)
        if (Geo.distance(path.last(), waypoints.last()) > 0.5) path.add(waypoints.last()) else path[path.lastIndex] = waypoints.last()
        synchronized(cache) { cache[osrmMultiKey(profile, waypoints)] = path }
        return path
    }

    private fun osrmMultiKey(profile: RoadProfile, waypoints: List<LatLon>) =
        "osrm-many|${profile.osrm}|" + waypoints.joinToString(";") { String.format(Locale.ROOT, "%.6f,%.6f", it.lat, it.lon) }

    /** Road path from a to b, starting at a and ending at b. Blocking. */
    fun section(profile: RoadProfile, a: LatLon, b: LatLon): List<LatLon> {
        if (!profile.road) return listOf(a, b)
        val useAmap = amap.ready
        val key = sectionKey(useAmap, profile, a, b)
        synchronized(cache) { cache[key]?.let { return it } }
        val road = if (useAmap) {
            try { viaAmap(profile, a, b) } catch (e: AmapSdk.AmapError) {
                // Overseas sections: AMap refuses them; OpenStreetMap covers them.
                if (e.outOfCoverage) osrm(profile, a, b) else throw UserError(e.message ?: "高德路径规划失败。")
            }
        } else osrm(profile, a, b)
        return cacheSection(key, a, b, road)
    }

    /** Coroutine-cancellable variant of [section]. */
    suspend fun sectionSuspend(profile: RoadProfile, a: LatLon, b: LatLon): List<LatLon> {
        if (!profile.road) return listOf(a, b)
        val useAmap = amap.ready
        val key = sectionKey(useAmap, profile, a, b)
        synchronized(cache) { cache[key]?.let { return it } }
        val road = if (useAmap) {
            try { viaAmapSuspend(profile, a, b) } catch (e: AmapSdk.AmapError) {
                if (e.outOfCoverage) osrmSuspend(profile, a, b) else throw UserError(e.message ?: "高德路径规划失败。")
            }
        } else osrmSuspend(profile, a, b)
        return cacheSection(key, a, b, road)
    }

    private fun sectionKey(useAmap: Boolean, profile: RoadProfile, a: LatLon, b: LatLon) =
        String.format(Locale.ROOT, "%s|%s|%.6f,%.6f|%.6f,%.6f", if (useAmap) "amap" else "osrm", profile.osrm, a.lat, a.lon, b.lat, b.lon)

    private fun cacheSection(key: String, a: LatLon, b: LatLon, road: List<LatLon>): List<LatLon> {
        val path = ArrayList<LatLon>(road.size + 2)
        path.add(a)
        for (p in road) if (Geo.distance(path.last(), p) > 0.5) path.add(p)
        if (Geo.distance(path.last(), b) > 0.5) path.add(b) else path[path.lastIndex] = b
        synchronized(cache) { cache[key] = path }
        return path
    }

    private fun reserveAmapSlotMs(): Long = synchronized(this) {
        val now = android.os.SystemClock.elapsedRealtime()
        val slot = maxOf(now, lastAmap + 350L)
        lastAmap = slot
        slot - now
    }

    private fun viaAmap(profile: RoadProfile, a: LatLon, b: LatLon): List<LatLon> {
        val wait = reserveAmapSlotMs()
        if (wait > 0) Thread.sleep(wait)
        return amap.direction(profile, a, b)
    }

    private suspend fun viaAmapSuspend(profile: RoadProfile, a: LatLon, b: LatLon): List<LatLon> {
        val wait = reserveAmapSlotMs()
        if (wait > 0) delay(wait)
        return withContext(Dispatchers.IO) { amap.direction(profile, a, b) }
    }

    private fun osrm(profile: RoadProfile, a: LatLon, b: LatLon): List<LatLon> =
        osrmMany(profile, listOf(a, b))

    private suspend fun osrmSuspend(profile: RoadProfile, a: LatLon, b: LatLon): List<LatLon> =
        osrmManySuspend(profile, listOf(a, b))

    private fun osrmUrl(profile: RoadProfile, waypoints: List<LatLon>): String {
        val coordsParam = waypoints.joinToString(";") { String.format(Locale.ROOT, "%.6f,%.6f", it.lon, it.lat) }
        return "https://routing.openstreetmap.de/routed-${profile.osrm}/route/v1/driving/$coordsParam?overview=full&geometries=geojson"
    }

    private fun osrmMany(profile: RoadProfile, waypoints: List<LatLon>): List<LatLon> =
        parseOsrm(httpText(osrmUrl(profile, waypoints), allowStatus = 400))

    private suspend fun osrmManySuspend(profile: RoadProfile, waypoints: List<LatLon>): List<LatLon> =
        parseOsrm(httpTextSuspend(osrmUrl(profile, waypoints), allowStatus = 400))

    private fun parseOsrm(body: String): List<LatLon> {
        val json = runCatching { JSONObject(body) }.getOrElse { if (it is UserError) throw it else fail("道路服务返回了无法识别的内容。") }
        if (json.optString("code") != "Ok")
            fail(if (json.optString("code") == "NoRoute") "这两点之间没有找到道路，可改用「手选」逐点连接。" else "道路服务错误：${json.optString("message", json.optString("code"))}")
        val coords = json.optJSONArray("routes")?.optJSONObject(0)?.optJSONObject("geometry")?.optJSONArray("coordinates")
            ?: fail("这两点之间没有找到道路，可改用「手选」逐点连接。")
        return (0 until coords.length()).mapNotNull { i ->
            val c = coords.optJSONArray(i) ?: return@mapNotNull null
            LatLon(c.optDouble(1), c.optDouble(0)).takeIf { it.valid }
        }
    }

    companion object {
        private const val OSRM_CHUNK_SIZE = 50

        /** Splits long waypoint lists into overlapping slices of at most [maxPoints] (preserving shared endpoints). */
        internal fun chunkWaypoints(waypoints: List<LatLon>, maxPoints: Int = OSRM_CHUNK_SIZE): List<List<LatLon>> {
            if (waypoints.size <= maxPoints || maxPoints < 2) return listOf(waypoints)
            val chunks = ArrayList<List<LatLon>>()
            var start = 0
            val step = maxPoints - 1
            while (start < waypoints.lastIndex) {
                val end = minOf(start + maxPoints, waypoints.size)
                chunks.add(waypoints.subList(start, end))
                if (end == waypoints.size) break
                start += step
            }
            return chunks
        }

        /** Joins sections end to start (each starts where the previous ends). */
        fun join(sections: List<List<LatLon>>): List<LatLon> {
            val out = ArrayList<LatLon>()
            for (s in sections) for (p in s) if (out.isEmpty() || out.last() != p) out.add(p)
            return out
        }
    }
}

/**
 * Keyless ground MSL elevation lookup backed by Open-Meteo Elevation API (Copernicus DEM GLO-90),
 * with LRU caching and silent null fallback so offline/rate-limited scenarios fall back to
 * [TerrainElevation.estimateMsl].
 */
object ElevationLookup {
    @Serializable
    private data class ElevationResponse(val elevation: List<Double?> = emptyList())

    private val pointCache = object : LinkedHashMap<String, Double>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Double>) = size > 256
    }
    private val routeCache = object : LinkedHashMap<String, List<Int>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Int>>) = size > 32
    }

    private fun pointKey(p: LatLon) = String.format(Locale.ROOT, "%.3f,%.3f", p.lat, p.lon)

    fun cachedPoint(p: LatLon): Double? {
        if (!p.valid) return null
        val key = pointKey(p)
        return synchronized(pointCache) { pointCache[key] }
    }

    fun cachedRoute(routeHash: String): List<Int>? {
        if (routeHash.isEmpty()) return null
        return synchronized(routeCache) { routeCache[routeHash] }
    }

    fun clear() {
        synchronized(pointCache) { pointCache.clear() }
        synchronized(routeCache) { routeCache.clear() }
    }

    /** Parses Open-Meteo `{"elevation":[...]}` payload; returns null on malformed or out-of-range data. */
    internal fun parseElevations(raw: String): List<Double>? = runCatching {
        val list = SimConfig.JSON.decodeFromString(ElevationResponse.serializer(), raw).elevation
        if (list.isEmpty()) return null
        val out = ArrayList<Double>(list.size)
        for (v in list) {
            if (v == null || !v.isFinite() || v !in -500.0..9000.0) return null
            out.add(v)
        }
        out
    }.getOrNull()

    suspend fun fetchPoint(p: LatLon): Double? {
        if (!p.valid) return null
        cachedPoint(p)?.let { return it }
        val url = String.format(
            Locale.ROOT,
            "https://api.open-meteo.com/v1/elevation?latitude=%.5f&longitude=%.5f",
            p.lat,
            p.lon,
        )
        val raw = try {
            httpTextSuspend(url, maxBytes = 256 * 1024)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            return null
        }
        val elev = parseElevations(raw)?.singleOrNull() ?: return null
        synchronized(pointCache) { pointCache[pointKey(p)] = elev }
        return elev
    }

    suspend fun fetchRoute(plan: RoutePlan): List<Int>? {
        if (plan.points.isEmpty()) return null
        val hash = RoutePlan.idOf(plan.points)
        cachedRoute(hash)?.let { return it }
        val samples = TerrainElevation.sampleRoutePoints(plan, maxSamples = 32)
        if (samples.isEmpty()) return null
        val lats = samples.joinToString(",") { String.format(Locale.ROOT, "%.5f", it.lat) }
        val lons = samples.joinToString(",") { String.format(Locale.ROOT, "%.5f", it.lon) }
        val url = "https://api.open-meteo.com/v1/elevation?latitude=$lats&longitude=$lons"
        val raw = try {
            httpTextSuspend(url, maxBytes = 256 * 1024)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            return null
        }
        val parsed = parseElevations(raw)?.takeIf { it.size == samples.size } ?: return null
        val rounded = parsed.map { it.roundToInt().coerceIn(-500, 9000) }
        synchronized(routeCache) { routeCache[hash] = rounded }
        return rounded
    }
}
