package com.paper.reader

import com.paper.reader.reader.comic.PageMemoryCache
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class PageMemoryCacheTests {

    private fun cache() = PageMemoryCache<String>(
        maxBytes = 1024,
        maxEntries = 8,
        sizeOfEntry = { it.length },
        isUsable = { true }
    )

    @Test
    fun joinedLoad_cancelledByItsOwner_isLoadedByTheWaiter() = runTest {
        val cache = cache()
        val prefetchStarted = CompletableDeferred<Unit>()
        // A prefetch starts loading page 2, then its scope is cancelled (spreads rebuilt).
        val prefetch = launch {
            cache.getOrLoad(2) {
                prefetchStarted.complete(Unit)
                awaitCancellation()
            }
        }
        prefetchStarted.await()
        // The visible page asks for the same page and joins the prefetch's request.
        val visible = async(start = CoroutineStart.UNDISPATCHED) { cache.getOrLoad(2) { "page 2" } }
        prefetch.cancel()

        assertEquals("page 2", visible.await())
    }

    @Test
    fun concurrentRequests_shareOneLoad() = runTest {
        val cache = cache()
        var loads = 0
        val gate = CompletableDeferred<Unit>()
        val first = async { cache.getOrLoad(0) { loads++; gate.await(); "page 0" } }
        val second = async { cache.getOrLoad(0) { loads++; "other" } }
        testScheduler.runCurrent()
        gate.complete(Unit)

        assertEquals("page 0", first.await())
        assertEquals("page 0", second.await())
        assertEquals(1, loads)
    }
}
