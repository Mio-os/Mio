package com.mine.minechat.core.datastore

import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mine.minechat.core.model.PetBinding
import com.mine.minechat.core.model.PetRenderResolution
import com.mine.minechat.core.model.PetSpeechSettings
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class PetSettingsDataStoreTest {
    @TempDir lateinit var temp: File
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun preferences() = PreferenceDataStoreFactory.create(
        storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) {
            File(temp, "pet.preferences_pb").toOkioPath()
        },
        scope = scope,
    )

    @AfterEach fun close() { scope.cancel() }

    @Test fun `an existing fixed binding and model are preserved when configuration is opened again`() = runBlocking {
        val preferences = preferences()
        preferences.edit {
            it[stringPreferencesKey("assistant")] = "assistant"
            it[stringPreferencesKey("session")] = "fixed-session"
            it[stringPreferencesKey("model_path")] = "one/model.model3.json"
            it[stringPreferencesKey("binding_code")] = "old-code"
            it[booleanPreferencesKey("auto_speak")] = true
            it[stringPreferencesKey("tts_profile:assistant")] = "old-profile"
            it[booleanPreferencesKey("auto_speak:assistant")] = true
        }
        val store = PetSettingsDataStore(preferences)
        val legacy = store.settings.first()
        assertEquals(PetBinding("assistant", "fixed-session"), legacy.binding)
        assertEquals(PetRenderResolution.Display, legacy.resolution)
        store.setResolution(PetRenderResolution.High)
        val reopened = PetSettingsDataStore(preferences)
        val fixed = reopened.settings.first()
        assertEquals(legacy.binding, fixed.binding)
        assertEquals(legacy.modelPath, fixed.modelPath)
        assertEquals(PetSpeechSettings(), fixed.speech)
        assertEquals(PetRenderResolution.High, fixed.resolution)

        val assistant = PetBinding("assistant", null)
        reopened.bind(assistant)
        assertEquals(fixed.copy(binding = assistant), store.settings.first())
    }

    @Test fun `changing or removing a model only affects its own preference`() = runBlocking {
        val store = PetSettingsDataStore(preferences())
        val binding = PetBinding("assistant", "fixed-session")
        store.bind(binding)
        store.setResolution(PetRenderResolution.Low)
        val configured = store.settings.first()

        val path = "new/model.model3.json"
        store.selectModel(path)
        assertEquals(configured.copy(modelPath = path), store.settings.first())
        store.selectModel(null)
        val removed = store.settings.first()
        assertNull(removed.modelPath)
        assertEquals(configured, removed)
    }

    @Test fun `pet playback requires an explicit profile and opt in and stays with the pet when its target changes`() = runBlocking {
        val preferences = preferences()
        val store = PetSettingsDataStore(preferences)
        val global = VoiceProfile("global", model = "tts-1", enabled = true)
        val bound = global.copy(id = "bound", enabled = false)
        val profiles = listOf(global, bound)
        store.bind(PetBinding("one", null))
        store.setAutoSpeak(true)
        store.bindTts(bound.id)
        assertNull(store.settings.first().speech.automaticProfile(profiles))

        store.setAutoSpeak(true)
        val reopened = PetSettingsDataStore(preferences)
        val selected = reopened.settings.first().speech
        assertEquals(bound, selected.automaticProfile(profiles))
        assertNull(selected.automaticProfile(listOf(global)))
        assertNull(selected.automaticProfile(listOf(bound.copy(kind = VoiceKind.ASR))))
        val nextTarget = PetBinding("two", "fixed")
        reopened.bind(nextTarget)
        val changed = reopened.settings.first()
        assertEquals(nextTarget, changed.binding)
        assertEquals(selected, changed.speech)

        reopened.setAutoSpeak(false)
        assertEquals(PetSpeechSettings(bound.id), store.settings.first().speech)
        reopened.setAutoSpeak(true)
        reopened.bindTts(null)
        assertEquals(changed.copy(speech = PetSpeechSettings()), store.settings.first())
    }

    @Test fun `in-app display defaults on and outside-app display defaults off and both persist`() = runBlocking {
        val preferences = preferences()
        val store = PetSettingsDataStore(preferences)
        val initial = store.settings.first()
        assertEquals(true, initial.showInApp)
        assertEquals(false, initial.showOutsideApp)

        store.setShowInApp(false)
        store.setShowOutsideApp(true)
        val reopened = PetSettingsDataStore(preferences).settings.first()
        assertEquals(false, reopened.showInApp)
        assertEquals(true, reopened.showOutsideApp)
    }
}
