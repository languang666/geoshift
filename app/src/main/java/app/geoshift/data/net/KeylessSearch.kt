package app.geoshift.data.net

import app.geoshift.core.LatLon
import app.geoshift.data.Place
import app.geoshift.data.UserError
import app.geoshift.data.fail
import kotlinx.coroutines.CancellationException
import org.json.JSONException
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

internal class KeylessSearch(
    private val photon: (String, LatLon?) -> List<Place>,
    private val fallback: (String) -> List<Place>,
    private val now: () -> Long = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) },
) {
    private data class Key(val query: String, val lat: Int?, val lon: Int?)
    private data class Hit(val time: Long, val places: List<Place>)
    private val cache = object : LinkedHashMap<Key, Hit>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Hit>?) = size > 32
    }

    fun search(query: String, near: LatLon?): List<Place> {
        // Keep nearby ordering local to a small map area. Never cache outages or misses.
        val key = Key(query, near?.let { (it.lat * 100).roundToInt() }, near?.let { (it.lon * 100).roundToInt() })
        synchronized(cache) { cache[key] }?.let { if (now() - it.time < 300_000) return it.places }

        val primary = attempt { photon(query, near) }
        val places = if (!primary.isNullOrEmpty()) primary else {
            val backup = attempt { fallback(query) }
            when {
                !backup.isNullOrEmpty() -> backup
                primary == null && backup == null -> fail("地点搜索服务暂时无法访问，请检查网络后重试。")
                primary == null || backup == null -> fail("部分搜索服务不可用，暂未找到地点，请稍后重试。")
                else -> return emptyList()
            }
        }
        synchronized(cache) { cache[key] = Hit(now(), places) }
        return places
    }

    // null means the provider failed. An empty list means a valid response with no matches.
    private fun attempt(request: () -> List<Place>): List<Place>? = try {
        request()
    } catch (e: CancellationException) {
        throw e
    } catch (_: IOException) {
        null
    } catch (_: JSONException) {
        null
    } catch (_: UserError) {
        null
    }
}
