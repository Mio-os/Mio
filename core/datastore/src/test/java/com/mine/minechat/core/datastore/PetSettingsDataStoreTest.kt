package com.mine.minechat.core.datastore

import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mine.minechat.core.model.PetBinding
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
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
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

    @Test fun `legacy selection upgrades with a stable code and preserves first accepted session`() = runBlocking {
        val preferences = preferences()
        preferences.edit {
            it[stringPreferencesKey("assistant")] = "assistant"
            it[stringPreferencesKey("model_path")] = "one/model.model3.json"
        }
        val store = PetSettingsDataStore(preferences)
        val legacy = store.settings.first()
        assertNull(legacy.bindingCode)
        val pending = PetBinding("assistant", null)
        assertEquals(pending, legacy.binding)
        val model = requireNotNull(legacy.modelPath)

        store.bind(pending, model)
        val code = store.settings.first().bindingCode
        assertNotNull(code)
        store.bind(pending, model)
        assertEquals(code, store.settings.first().bindingCode)
        assertTrue(store.saveSessionIfPending(pending, code, "accepted"))
        assertFalse(store.saveSessionIfPending(pending, code, "duplicate"))
        assertEquals(PetBinding("assistant", "accepted"), store.settings.first().binding)
        assertEquals(code, store.settings.first().bindingCode)
    }

    @Test fun `accepted old request cannot claim a newer binding for the same assistant`() = runBlocking {
        val store = PetSettingsDataStore(preferences())
        val binding = PetBinding("assistant", null)
        store.bind(binding, "old/model.model3.json")
        val oldCode = store.settings.first().bindingCode
        store.bind(binding, "new/model.model3.json")

        assertFalse(store.saveSessionIfPending(binding, oldCode, "old-session"))
        val current = store.settings.first()
        assertEquals(binding, current.binding)
        assertEquals("new/model.model3.json", current.modelPath)
        assertNotEquals(oldCode, current.bindingCode)
    }
}
