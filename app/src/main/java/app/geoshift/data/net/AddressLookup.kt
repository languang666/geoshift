package app.geoshift.data.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/** A blocking DNS/socket call may outlive cancellation. Bound the caller's wait independently. */
internal suspend fun CoroutineScope.keylessAddress(
    timeoutMs: Long = 6000L,
    lookup: suspend () -> String,
): String {
    val request = async { lookup() }
    return try {
        withTimeoutOrNull(timeoutMs) { request.await() }.orEmpty()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        ""
    } finally {
        request.cancel()
    }
}

/** Only a request that can start now consumes a slot. Cancelled waiters leave no backlog. */
internal class AddressRateLimit {
    private var next = 0L

    @Synchronized
    fun waitMs(now: Long): Long {
        if (now < next) return next - now
        next = now + 1100L
        return 0L
    }
}
