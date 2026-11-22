package com.mine.minechat.core.datastore

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mine.minechat.core.model.PetBinding
import com.mine.minechat.core.model.PetSettings
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val Context.petSettings by preferencesDataStore(name = "pet_settings")

class PetSettingsDataStore(context: Context) {
    private val store = context.applicationContext.petSettings
    private val assistant = stringPreferencesKey("assistant")
    private val session = stringPreferencesKey("session")
    private val autoSpeak = booleanPreferencesKey("auto_speak")
    private val model = stringPreferencesKey("model_path")

    val settings = store.data.map { prefs ->
        PetSettings(
            binding = prefs[assistant]?.let { PetBinding(it, prefs[session]) },
            autoSpeak = prefs[autoSpeak] ?: true,
            modelPath = prefs[model],
        )
    }.distinctUntilChanged()

    suspend fun bind(binding: PetBinding) {
        store.edit { prefs ->
            prefs[assistant] = binding.assistantId
            val id = binding.sessionId
            if (id == null) prefs.remove(session) else prefs[session] = id
        }
    }

    suspend fun saveSessionIfPending(binding: PetBinding, sessionId: String) {
        store.edit { prefs ->
            if (prefs[assistant] == binding.assistantId && prefs[session] == binding.sessionId) {
                prefs[session] = sessionId
            }
        }
    }

    suspend fun setAutoSpeak(enabled: Boolean) {
        store.edit { it[autoSpeak] = enabled }
    }

    suspend fun selectModel(path: String) {
        store.edit { it[model] = path }
    }
}
