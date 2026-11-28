package com.mine.mio.core.repository

import com.mine.mio.core.domain.repository.MediaLink
import com.mine.mio.core.network.media.MediaGatewayError
import com.mine.mio.core.repository.util.SynchronizedLruCache
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant

internal class MediaOutboundLinks(
    private val available: (String) -> Boolean,
    private val now: () -> Instant = Instant::now,
) {
    private val cache = SynchronizedLruCache<String, MediaLink>(128)
    private val locks = Array(16) { Mutex() }

    suspend fun resolve(key: String, renew: (confirmedMissing: Boolean) -> MediaLink): MediaLink =
        locks[(key.hashCode() and Int.MAX_VALUE) % locks.size].withLock {
            val existing = cache.get(key)?.takeIf { it.isCurrent(now().plusSeconds(15)) }
            val missing = if (existing != null) {
                if (available(existing.url)) return@withLock existing
                true
            } else false
            renew(missing).also { cache.put(key, it) }
        }
}

internal inline fun <T> repairMissing(resolve: () -> T, repair: () -> T): T =
    try { resolve() } catch (failure: MediaGatewayError) {
        if (failure.code != 404) throw failure
        repair()
    }
