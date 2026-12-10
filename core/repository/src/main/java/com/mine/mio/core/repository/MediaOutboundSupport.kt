package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.ServerSettingDao
import com.mine.mio.core.database.entity.ServerSettingEntity
import com.mine.mio.core.domain.repository.MediaLink
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.requestEndpoint
import com.mine.mio.core.model.supportsRelayedImages
import com.mine.mio.core.network.media.MediaGatewayError
import com.mine.mio.core.repository.util.AtomicFileIo
import com.mine.mio.core.repository.util.SynchronizedLruCache
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.time.Instant

// 媒体外发链路支撑（由原 MediaOutboundLinks / MediaShareLinks / MediaOutboundSettings 三份碎屑归并）。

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

/** Share links stay in private device storage and outside the media backup. */
internal class MediaShareLinks(private val directory: File) {
    fun find(reference: String): MediaLink? = synchronized(this) {
        val raw = AtomicFileIo.readTextOrNull(recordFile(reference)) ?: return@synchronized null
        val value = Json.parseToJsonElement(raw).jsonObject
        MediaLink(
            value.getValue("url").jsonPrimitive.content,
            Instant.parse(value.getValue("expiresAt").jsonPrimitive.content),
        )
    }

    fun store(reference: String, link: MediaLink) = synchronized(this) {
        val value = buildJsonObject {
            put("url", link.url)
            put("expiresAt", requireNotNull(link.expiresAt).toString())
        }
        AtomicFileIo.writeText(recordFile(reference), value.toString())
    }

    private fun recordFile(reference: String): File {
        val (storage, id) = cloudIds(reference)
        return File(directory, "$storage-$id.json")
    }
}

// 媒体外发与图床配置：落盘 mio.db server_setting（namespace = media_settings），彻底脱离客户端 DataStore。
internal class MediaOutboundSettings(
    private val dao: ServerSettingDao,
) {
    private val mutex = Mutex()

    suspend fun enabled(provider: Provider, modelKey: String, wireId: String): Boolean {
        if (modelKey.isBlank() || !provider.supportsRelayedImages()) return false
        return dao.getValue(NAMESPACE, key(provider, modelKey)) == destination(provider, wireId)
    }

    suspend fun set(provider: Provider, modelKey: String, wireId: String, enabled: Boolean) {
        require(modelKey.isNotBlank() && provider.supportsRelayedImages())
        mutex.withLock {
            val k = key(provider, modelKey)
            if (enabled) {
                dao.upsert(ServerSettingEntity(NAMESPACE, k, destination(provider, wireId), System.currentTimeMillis()))
            } else {
                dao.delete(NAMESPACE, k)
            }
        }
    }

    private fun key(provider: Provider, modelKey: String) = "image_urls/${provider.id}/$modelKey"

    private fun destination(provider: Provider, wireId: String) =
        "${provider.requestEndpoint().removeSuffix("/")}|$wireId"

    companion object {
        const val NAMESPACE = "media_settings"
    }
}
