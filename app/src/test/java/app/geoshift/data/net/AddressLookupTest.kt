package app.geoshift.data.net

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class AddressLookupTest {
    @Test fun rapidTapsDoNotReserveFutureSlots() {
        val limit = AddressRateLimit()
        assertEquals(0L, limit.waitMs(1000))
        repeat(100) { assertEquals(1000L, limit.waitMs(1100)) }
        assertEquals(0L, limit.waitMs(2100))
    }

    @Test fun failureDoesNotPreventRetry() = runBlocking {
        val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            assertEquals("", worker.keylessAddress { error("offline") })
            assertEquals("人民广场", worker.keylessAddress { "人民广场" })
        } finally { worker.cancel() }
    }

    @Test(timeout = 3000) fun deadlineReturnsEvenWhenWorkerIgnoresCancellation() = runBlocking {
        val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val release = CompletableDeferred<Unit>()
        try {
            assertEquals("", worker.keylessAddress(100) {
                withContext(NonCancellable) { release.await() }
                "stale"
            })
        } finally {
            release.complete(Unit)
            worker.cancel()
        }
    }

    @Test fun switchingPointsCancelsLookup() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val caller = launch {
                worker.keylessAddress {
                    started.complete(Unit)
                    try { awaitCancellation() } finally { stopped.complete(Unit) }
                }
                fail("A cancelled lookup must not publish a result")
            }
            withTimeout(2000) {
                started.await()
                caller.cancelAndJoin()
                stopped.await()
            }
        } finally { worker.cancel() }
    }
}
