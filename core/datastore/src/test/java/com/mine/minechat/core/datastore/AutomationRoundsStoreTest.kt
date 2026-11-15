package com.mine.minechat.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import java.nio.file.Path
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class AutomationRoundsStoreTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `claims isolate task and session and preserve a partial batch`() = runBlocking {
        val store = AutomationRoundsStore(object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                transform(data.value).also { data.value = it }
        })
        assertTrue(store.claim("a", "x", 2, listOf(1, 2, 3, 4), 2))
        assertFalse(store.claim("a", "x", 2, listOf(1, 2, 3, 4), 2))
        assertTrue(store.claim("a", "y", 2, listOf(2, 3), 2))
        assertTrue(store.claim("b", "x", 2, listOf(2, 3), 2))
        assertTrue(store.claim("a", "x", 2, listOf(2, 3, 4, 5), 2))
        store.deleteTask("a")
        assertTrue(store.claim("a", "x", 2, listOf(2, 3), 2))
        assertFalse(store.claim("b", "x", 2, listOf(2, 3), 2))
    }

    @Test
    fun `claim survives reopening the store`() = runBlocking {
        withStore { assertTrue(it.claim("a", "x", 1, listOf(1, 2), 2)) }
        withStore { assertFalse(it.claim("a", "x", 1, listOf(1, 2), 2)) }
    }

    @Test
    fun `concurrent evaluation can claim each batch only once`() = runBlocking {
        withStore { store ->
            val attempts = List(4) { async { store.claim("a", "x", 1, listOf(1, 2), 2) } }
            assertEquals(1, attempts.count { it.await() })
        }
    }

    private suspend fun withStore(block: suspend (AutomationRoundsStore) -> Unit) {
        val job = SupervisorJob()
        val preferences = PreferenceDataStoreFactory.create(scope = CoroutineScope(job)) {
            directory.resolve("rounds.preferences_pb").toFile()
        }
        try {
            block(AutomationRoundsStore(preferences))
        } finally {
            job.cancelAndJoin()
        }
    }
}
