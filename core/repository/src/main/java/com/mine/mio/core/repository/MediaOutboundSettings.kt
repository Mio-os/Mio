package com.mine.mio.core.repository

import com.mine.mio.core.datastore.SyncMirrorPrefs
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.requestEndpoint
import com.mine.mio.core.model.supportsRelayedImages
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class MediaOutboundSettings(
    private val prefs: SyncMirrorPrefs,
    private val prefsFile: String = MEDIA_SETTINGS_PREFS,
) {
    private val mutex = Mutex()

    suspend fun enabled(provider: Provider, modelKey: String, wireId: String): Boolean {
        if (modelKey.isBlank() || !provider.supportsRelayedImages()) return false
        return prefs.getString(prefsFile, key(provider, modelKey), null) == destination(provider, wireId)
    }

    suspend fun set(provider: Provider, modelKey: String, wireId: String, enabled: Boolean) {
        require(modelKey.isNotBlank() && provider.supportsRelayedImages())
        mutex.withLock {
            val k = key(provider, modelKey)
            check(prefs.edit(prefsFile, commit = true) {
                if (enabled) putString(k, destination(provider, wireId)) else remove(k)
            })
        }
    }

    private fun key(provider: Provider, modelKey: String) = "image_urls/${provider.id}/$modelKey"

    private fun destination(provider: Provider, wireId: String) =
        "${provider.requestEndpoint().removeSuffix("/")}|$wireId"

    companion object {
        const val MEDIA_SETTINGS_PREFS = "media_settings"
    }
}
