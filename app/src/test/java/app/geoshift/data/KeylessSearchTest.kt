package app.geoshift.data

import app.geoshift.core.LatLon
import app.geoshift.data.net.KeylessSearch
import app.geoshift.data.net.OpenGeocoder
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test
import java.net.SocketTimeoutException

class KeylessSearchTest {
    private val point = LatLon(39.9, 116.4)
    private val hits = listOf(Place("北京站", "北京市", point))

    @Test fun primarySuccessUsesLocalCacheUntilExpiryOrMove() {
        var calls = 0
        var now = 0L
        val engine = KeylessSearch({ _, _ -> calls++; hits }, { error("unexpected fallback") }, { now })
        repeat(2) { assertEquals(hits, engine.search("北京站", point)) }
        assertEquals(1, calls)
        engine.search("北京站", LatLon(31.2, 121.5))
        assertEquals(2, calls)
        now += 300_000
        engine.search("北京站", point)
        assertEquals(3, calls)
    }

    @Test fun timeoutUsesBackupAndCachesResult() {
        var calls = 0
        val engine = KeylessSearch({ _, _ -> throw SocketTimeoutException() }, {
            calls++
            assertEquals("北京站", it)
            OpenGeocoder.parseNominatim("""[{"lat":"39.9","lon":"116.4","name":"北京站","display_name":"北京站, 北京市"}]""")
        })
        repeat(2) { assertEquals(hits, engine.search("北京站", point)) }
        assertEquals(1, calls)
    }

    @Test fun emptyOrInvalidResponseFallsBack() {
        for (body in listOf("""{"features":[]}""", "<html>", "{}", """{"features":[{}]}""")) {
            val engine = KeylessSearch({ _, _ -> OpenGeocoder.parsePhoton(body) }, { hits })
            assertEquals(hits, engine.search("北京站", point))
        }
    }

    @Test fun onlyTwoValidEmptyResponsesMeanNoResults() {
        val engine = KeylessSearch({ _, _ -> emptyList() }, { emptyList() })
        assertTrue(engine.search("x", point).isEmpty())
        val partial = KeylessSearch({ _, _ -> emptyList() }, { throw UserError("429") })
        assertThrows(UserError::class.java) { partial.search("x", point) }
    }

    @Test fun failureIsNotCached() {
        var down = true
        val engine = KeylessSearch({ _, _ -> if (down) throw UserError("503") else hits }, {
            OpenGeocoder.parseNominatim("""[{"name":"bad","lat":91,"lon":0}]""")
        })
        assertThrows(UserError::class.java) { engine.search("北京站", point) }
        down = false
        assertEquals(hits, engine.search("北京站", point))
    }

    @Test fun cancellationDoesNotStartFallback() {
        val engine = KeylessSearch({ _, _ -> throw CancellationException() }, { error("unexpected fallback") })
        assertThrows(CancellationException::class.java) { engine.search("x", point) }
    }
}
