package com.mine.minechat.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import com.mine.minechat.core.model.CustomTheme
import com.mine.minechat.core.model.ThemeSettings
import java.nio.file.Path
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class CustomThemeStoreTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun `legacy JSON reads and update selects in one transaction`() = withStore { store, preferences ->
        preferences.edit {
            it[customThemesKey] = """[{"id":"old","name":"Old","lightSchemeArgb":[4278190080]}]"""
            it[themeIdKey] = ThemeSettings.DEFAULT_THEME_ID
        }
        val old = store.read(preferences.data.first()).single()
        assertEquals(listOf(0xFF000000L), old.lightSchemeArgb)
        preferences.writes = 0
        assertTrue(store.update(old.copy(name = "Edited")))
        assertEquals(1, preferences.writes)
        val saved = preferences.data.first()
        assertEquals("old", saved[themeIdKey])
        assertEquals(old.copy(name = "Edited"), store.read(saved).single())
    }

    @Test
    fun `concurrent creates preserve both records and deleting a theme cannot resurrect it`() =
        withStore { store, preferences ->
            val first = CustomTheme(id = "first")
            val second = CustomTheme(id = "second")
            val createFirst = launch { store.create(first) }
            store.create(second)
            createFirst.join()
            assertEquals(setOf(first, second), store.read(preferences.data.first()).toSet())

            store.update(first)
            store.delete(first.id)
            assertFalse(store.update(first.copy(name = "Stale draft")))
            val saved = preferences.data.first()
            assertEquals(listOf(second), store.read(saved))
            assertEquals(ThemeSettings.DEFAULT_THEME_ID, saved[themeIdKey])
        }

    @Test
    fun `an unreadable old value survives a failed write`() = withStore { store, preferences ->
        preferences.edit { it[customThemesKey] = "invalid json" }
        val failure = runCatching { store.create(CustomTheme(id = "new")) }.exceptionOrNull()
        assertTrue(failure is SerializationException)
        assertEquals("invalid json", preferences.data.first()[customThemesKey])
    }

    private fun withStore(block: suspend CoroutineScope.(CustomThemeStore, CountingStore) -> Unit) = runBlocking {
        val storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) {
                directory.resolve("theme.preferences_pb").toOkioPath()
            }
            val preferences = CountingStore(
                PreferenceDataStoreFactory.create(storage = storage, scope = storeScope),
            )
            block(CustomThemeStore(preferences), preferences)
        } finally {
            storeScope.cancel()
        }
    }

    private class CountingStore(private val delegate: DataStore<Preferences>) : DataStore<Preferences> by delegate {
        var writes = 0
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
            writes++
            return delegate.updateData(transform)
        }
    }
}
