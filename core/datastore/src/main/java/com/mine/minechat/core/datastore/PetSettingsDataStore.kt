package com.mine.minechat.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mine.minechat.core.model.PetBinding
import com.mine.minechat.core.model.PetRenderResolution
import com.mine.minechat.core.model.PetSettings
import com.mine.minechat.core.model.PetSpeechSettings
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val Context.petSettings by preferencesDataStore(name = "pet_settings")

class PetSettingsDataStore internal constructor(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.petSettings)
    private val assistant = stringPreferencesKey("assistant")
    private val session = stringPreferencesKey("session")
    private val model = stringPreferencesKey("model_path")
    private val resolution = stringPreferencesKey("render_resolution")

    val settings = store.data.map { prefs ->
        PetSettings(
            binding = prefs[assistant]?.let { PetBinding(it, prefs[session]) },
            modelPath = prefs[model],
            resolution = PetRenderResolution.entries.firstOrNull { it.name == prefs[resolution] }
                ?: PetRenderResolution.Display,
        )
    }.distinctUntilChanged()

    suspend fun bind(binding: PetBinding) {
        store.edit { prefs ->
            prefs[assistant] = binding.assistantId
            val id = binding.sessionId
            if (id == null) prefs.remove(session) else prefs[session] = id
        }
    }

    suspend fun selectModel(path: String?) {
        store.edit { prefs ->
            if (path == null) prefs.remove(model) else prefs[model] = path
        }
    }

    fun observeSpeech(assistantId: String) = store.data.map { prefs ->
        PetSpeechSettings(prefs[ttsKey(assistantId)], prefs[autoSpeakKey(assistantId)] == true)
    }.distinctUntilChanged()

    suspend fun bindTts(assistantId: String, profileId: String?) {
        val key = ttsKey(assistantId)
        store.edit { prefs ->
            if (profileId == null) {
                prefs.remove(key)
                prefs.remove(autoSpeakKey(assistantId))
            } else prefs[key] = profileId
        }
    }

    suspend fun setAutoSpeak(assistantId: String, enabled: Boolean) {
        store.edit { prefs ->
            val key = autoSpeakKey(assistantId)
            if (enabled && prefs[ttsKey(assistantId)] != null) prefs[key] = true else prefs.remove(key)
        }
    }

    suspend fun setResolution(value: PetRenderResolution) {
        store.edit { it[resolution] = value.name }
    }

    private fun ttsKey(assistantId: String) = stringPreferencesKey("tts_profile:$assistantId")
    private fun autoSpeakKey(assistantId: String) = booleanPreferencesKey("auto_speak:$assistantId")
}
