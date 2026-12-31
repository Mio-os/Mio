package com.mine.mio.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mine.mio.core.model.PET_SIZE_PERCENT_MAX
import com.mine.mio.core.model.PET_SIZE_PERCENT_MIN
import com.mine.mio.core.model.PetBinding
import com.mine.mio.core.model.PetSettings
import com.mine.mio.core.model.PetSize
import com.mine.mio.core.model.PetSpeechSettings
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class PetSettingsDataStore(private val store: DataStore<Preferences>) {
    private val assistant = stringPreferencesKey("assistant")
    private val session = stringPreferencesKey("session")
    private val model = stringPreferencesKey("model_path")
    private val size = stringPreferencesKey("pet_size")
    private val sizePercent = intPreferencesKey("pet_size_percent")
    private val autoRoam = booleanPreferencesKey("auto_roam")
    private val ttsProfile = stringPreferencesKey("tts_profile")
    private val ttsAutoSpeak = booleanPreferencesKey("tts_auto_speak")
    private val showInApp = booleanPreferencesKey("show_in_app")
    private val showOutsideApp = booleanPreferencesKey("show_outside_app")

    val settings = store.data.map { prefs ->
        val legacySize = PetSize.entries.firstOrNull { it.name == prefs[size] } ?: PetSize.Medium
        val percent = (prefs[sizePercent] ?: legacySize.percent)
            .coerceIn(PET_SIZE_PERCENT_MIN, PET_SIZE_PERCENT_MAX)
        PetSettings(
            binding = prefs[assistant]?.let { PetBinding(it, prefs[session]) },
            modelPath = prefs[model],
            size = legacySize,
            sizePercent = percent,
            autoRoam = prefs[autoRoam] ?: true,
            speech = PetSpeechSettings(prefs[ttsProfile], prefs[ttsAutoSpeak] == true),
            showInApp = prefs[showInApp] ?: true,
            showOutsideApp = prefs[showOutsideApp] ?: false,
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

    suspend fun setSize(value: PetSize) {
        store.edit {
            it[size] = value.name
            it[sizePercent] = value.percent
        }
    }

    suspend fun setSizePercent(percent: Int) {
        val clamped = percent.coerceIn(PET_SIZE_PERCENT_MIN, PET_SIZE_PERCENT_MAX)
        store.edit { it[sizePercent] = clamped }
    }

    suspend fun setAutoRoam(enabled: Boolean) {
        store.edit { it[autoRoam] = enabled }
    }

    suspend fun bindTts(profileId: String?) {
        store.edit { prefs ->
            if (profileId == null) {
                prefs.remove(ttsProfile)
                prefs.remove(ttsAutoSpeak)
            } else prefs[ttsProfile] = profileId
        }
    }

    suspend fun setAutoSpeak(enabled: Boolean) {
        store.edit { prefs ->
            if (enabled && prefs[ttsProfile] != null) prefs[ttsAutoSpeak] = true else prefs.remove(ttsAutoSpeak)
        }
    }

    suspend fun setShowInApp(enabled: Boolean) {
        store.edit { it[showInApp] = enabled }
    }

    suspend fun setShowOutsideApp(enabled: Boolean) {
        store.edit { it[showOutsideApp] = enabled }
    }
}
