package com.mine.minechat.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mine.minechat.core.model.PetBinding
import com.mine.minechat.core.model.PetSettings
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.petSettings by preferencesDataStore(name = "pet_settings")

class PetSettingsDataStore internal constructor(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.petSettings)
    private val assistant = stringPreferencesKey("assistant")
    private val session = stringPreferencesKey("session")
    private val autoSpeak = booleanPreferencesKey("auto_speak")
    private val model = stringPreferencesKey("model_path")
    private val code = stringPreferencesKey("binding_code")

    val settings = store.data.map { prefs ->
        PetSettings(
            binding = prefs[assistant]?.let { PetBinding(it, prefs[session]) },
            autoSpeak = prefs[autoSpeak] ?: true,
            modelPath = prefs[model],
            bindingCode = prefs[code],
        )
    }.distinctUntilChanged()

    suspend fun bind(binding: PetBinding, modelPath: String) {
        store.edit { prefs ->
            if (prefs[assistant] != binding.assistantId || prefs[session] != binding.sessionId ||
                prefs[model] != modelPath || prefs[code] == null
            ) {
                prefs[code] = UUID.randomUUID().toString()
            }
            prefs[assistant] = binding.assistantId
            val id = binding.sessionId
            if (id == null) prefs.remove(session) else prefs[session] = id
            prefs[model] = modelPath
        }
    }

    suspend fun saveSessionIfPending(binding: PetBinding, bindingCode: String?, sessionId: String): Boolean {
        var saved = false
        store.edit { prefs ->
            if (binding.sessionId == null && prefs[assistant] == binding.assistantId &&
                prefs[session] == null && prefs[code] == bindingCode
            ) {
                prefs[session] = sessionId
                saved = true
            }
        }
        return saved
    }

    suspend fun setAutoSpeak(enabled: Boolean) {
        store.edit { it[autoSpeak] = enabled }
    }
}
