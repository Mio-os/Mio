package com.mine.minechat.core.repository

import android.content.SharedPreferences
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.model.Modality
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.requestEndpoint
import com.mine.minechat.core.model.supportsRelayedImages
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class MediaOutboundSettings(
    private val preferences: SharedPreferences,
    private val providers: ProviderRepository,
    private val models: ModelRepository,
) {
    private val mutex = Mutex()

    suspend fun enabled(provider: Provider, modelKey: String, wireId: String): Boolean {
        if (modelKey.isBlank() || !provider.supportsRelayedImages()) return false
        migrate()
        return preferences.getString(key(provider, modelKey), null) == destination(provider, wireId)
    }

    suspend fun set(provider: Provider, modelKey: String, wireId: String, enabled: Boolean) {
        require(modelKey.isNotBlank() && provider.supportsRelayedImages())
        migrate()
        mutex.withLock {
            val edit = preferences.edit()
            val key = key(provider, modelKey)
            if (enabled) edit.putString(key, destination(provider, wireId)) else edit.remove(key)
            check(edit.commit())
        }
    }

    private suspend fun migrate() = mutex.withLock {
        val endpoint = preferences.getString("outboundEndpoint", "").orEmpty()
        val wire = preferences.getString("outboundModel", "").orEmpty()
        if (endpoint.isBlank() && wire.isBlank()) return@withLock
        val matching = providers.providers.first().filter {
            it.supportsRelayedImages() && it.requestEndpoint().removeSuffix("/") == endpoint
        }.flatMap { provider ->
            models.getByProvider(provider.id).filter { it.wireId == wire && it.type == ModelType.CHAT }
                .map { provider to it }
        }.singleOrNull()?.takeIf { (_, model) -> Modality.IMAGE in model.inputModalities }
        val edit = preferences.edit().remove("outboundEndpoint").remove("outboundModel")
        matching?.let { (provider, model) ->
            edit.putString(key(provider, model.id), destination(provider, model.wireId))
        }
        check(edit.commit())
    }

    private fun key(provider: Provider, modelKey: String) = "image_urls/${provider.id}/$modelKey"

    private fun destination(provider: Provider, wireId: String) =
        "${provider.requestEndpoint().removeSuffix("/")}|$wireId"
}
