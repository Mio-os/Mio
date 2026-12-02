package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.ServerSettingDao
import com.mine.mio.core.database.entity.ServerSettingEntity
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.requestEndpoint
import com.mine.mio.core.model.supportsRelayedImages
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
