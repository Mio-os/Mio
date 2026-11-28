package com.mine.mio.core.repository

import com.mine.mio.core.domain.repository.MediaLink
import com.mine.mio.core.network.media.MediaGatewayError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class MediaOutboundLinksTest {
    @Test fun validLinkIsReusedAndExpiryRenewsWithoutForcingUpload() = runBlocking {
        var now = Instant.EPOCH
        val repairs = mutableListOf<Boolean>()
        val cache = MediaOutboundLinks({ true }) { now }
        fun renew(repair: Boolean) = link(repairs.size.also { repairs += repair }, now)
        val first = cache.resolve("bucket/photo", ::renew)
        assertEquals(first, cache.resolve("bucket/photo", ::renew))
        now = now.plusSeconds(60)
        assertNotEquals(first, cache.resolve("bucket/photo", ::renew))
        assertEquals(listOf(false, false), repairs)
    }

    @Test fun missingObjectUnderValidLinkRequestsRepair() = runBlocking {
        var exists = true
        val cache = MediaOutboundLinks({ exists }) { Instant.EPOCH }
        cache.resolve("bucket/photo") { link(1) }
        exists = false
        assertEquals(link(2), cache.resolve("bucket/photo") { missing ->
            assertTrue(missing)
            link(2)
        })
    }

    @Test fun permissionErrorNeverTriggersRepairOrFallback() = runBlocking {
        val cache = MediaOutboundLinks({ throw MediaGatewayError(403) }) { Instant.EPOCH }
        val first = cache.resolve("bucket/photo") { link(1) }
        assertEquals(403, assertThrows(MediaGatewayError::class.java) {
            runBlocking { cache.resolve("bucket/photo") { error("unexpected upload") } }
        }.code)
        assertEquals(link(1), first)
    }

    @Test fun distinctStorageScopesNeverReuseSignedLinks() = runBlocking {
        val cache = MediaOutboundLinks({ true }) { Instant.EPOCH }
        assertNotEquals(cache.resolve("bucket-a/hash") { link(1) }, cache.resolve("bucket-b/hash") { link(2) })
    }

    @Test fun concurrentSendsRenewOnlyOnce() = runBlocking {
        var renewed = 0
        val cache = MediaOutboundLinks({ true }) { Instant.EPOCH }
        val received = (1..12).map {
            async(Dispatchers.IO) { cache.resolve("shared") { link(++renewed) } }
        }.awaitAll()
        assertEquals(List(12) { link(1) }, received)
        assertEquals(1, renewed)
    }

    @Test fun onlyExplicit404RepairsOriginal() {
        assertEquals("restored", repairMissing({ throw MediaGatewayError(404) }, { "restored" }))
        assertEquals(503, assertThrows(MediaGatewayError::class.java) {
            repairMissing({ throw MediaGatewayError(503) }, { error("unexpected repair") })
        }.code)
    }

    private fun link(number: Int, now: Instant = Instant.EPOCH) =
        MediaLink("https://media.example/$number", now.plusSeconds(60))
}
