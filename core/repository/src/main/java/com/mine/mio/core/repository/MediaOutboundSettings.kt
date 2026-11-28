package com.mine.mio.core.repository

import com.mine.mio.core.datastore.SyncMirrorPrefs
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.model.Modality
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.requestEndpoint
import com.mine.mio.core.model.supportsRelayedImages
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class MediaOutboundSettings(
    private val prefs: SyncMirrorPrefs,
    private val providers: ProviderRepository,
    private val models: ModelRepository,
    private val prefsFile: String = MEDIA_SETTINGS_PREFS,
) {
    private val mutex = Mutex()

    suspend fun enabled(provider: Provider, modelKey: String, wireId: String): Boolean {
        if (modelKey.isBlank() || !provider.supportsRelayedImages()) return false
        migrate()
        return prefs.getString(prefsFile, key(provider, modelKey), null) == destination(provider, wireId)
    }

    suspend fun set(provider: Provider, modelKey: String, wireId: String, enabled: Boolean) {
        require(modelKey.isNotBlank() && provider.supportsRelayedImages())
        migrate()
        mutex.withLock {
            val k = key(provider, modelKey)
            check(prefs.edit(prefsFile, commit = true) {
                if (enabled) putString(k, destination(provider, wireId)) else remove(k)
            })
        }
    }

    private suspend fun migrate() = mutex.withLock {
        val endpoint = prefs.getString(prefsFile, "outboundEndpoint", "").orEmpty()
        val wire = prefs.getString(prefsFile, "outboundModel", "").orEmpty()
        if (endpoint.isBlank() && wire.isBlank()) return@withLock
        val matching = providers.providers.first().filter {
            it.supportsRelayedImages() && it.requestEndpoint().removeSuffix("/") == endpoint
        }.flatMap { provider ->
            models.getByProvider(provider.id).filter { it.wireId == wire && it.type == ModelType.CHAT }
                .map { provider to it }
        }.singleOrNull()?.takeIf { (_, model) -> Modality.IMAGE in model.inputModalities }
        check(prefs.edit(prefsFile, commit = true) {
            remove("outboundEndpoint")
            remove("outboundModel")
            matching?.let { (provider, model) ->
                putString(key(provider, model.id), destination(provider, model.wireId))
            }
        })
    }

    private fun key(provider: Provider, modelKey: String) = "image_urls/${provider.id}/$modelKey"

    private fun destination(provider: Provider, wireId: String) =
        "${provider.requestEndpoint().removeSuffix("/")}|$wireId"

    companion object {
        const val MEDIA_SETTINGS_PREFS = "media_settings"
    }
}
