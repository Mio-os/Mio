package com.mine.minechat.core.datastore

import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mine.minechat.core.model.PetBinding
import com.mine.minechat.core.model.PetRenderResolution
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
import org.junit.jupiter.api.Assertions.assertFalse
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
        }
        val store = PetSettingsDataStore(preferences)
        val legacy = store.settings.first()
        assertEquals(PetBinding("assistant", "fixed-session"), legacy.binding)
        assertEquals(PetRenderResolution.Display, legacy.resolution)
        store.setAutoSpeak(false)
        store.setResolution(PetRenderResolution.High)
        val reopened = PetSettingsDataStore(preferences)
        val fixed = reopened.settings.first()
        assertEquals(legacy.binding, fixed.binding)
        assertEquals(legacy.modelPath, fixed.modelPath)
        assertFalse(fixed.autoSpeak)
        assertEquals(PetRenderResolution.High, fixed.resolution)

        val assistant = PetBinding("assistant", null)
        reopened.bind(assistant)
        assertEquals(fixed.copy(binding = assistant), store.settings.first())
    }

    @Test fun `changing or removing a model only affects its own preference`() = runBlocking {
        val store = PetSettingsDataStore(preferences())
        val binding = PetBinding("assistant", "fixed-session")
        store.bind(binding)
        store.setAutoSpeak(false)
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
}
