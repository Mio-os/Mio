package com.mine.minechat.core.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.jupiter.api.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.io.TempDir
import java.io.File
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import okio.FileSystem
import okio.Path.Companion.toOkioPath

class AdvancedImageProfileStoreTest {
    @TempDir lateinit var dir: File
    private fun open(file: File, job: Job) = AdvancedImageProfileStore(PreferenceDataStoreFactory.create(
        storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) { file.toOkioPath() }, scope = CoroutineScope(Dispatchers.IO + job)))

    @Test fun independentRowsSurviveConcurrentWritesBackupAndReopen() = runBlocking {
        val file = dir.resolve("advanced_image_profiles.preferences_pb")
        val job = SupervisorJob()
        val store = open(file, job)
        assertTrue(store.records.first().isEmpty())
        coroutineScope { repeat(96) { index -> launch { store.write("$index", "duplicate-label-$index") } } }
        coroutineScope { repeat(96) { index -> launch { if (index % 3 == 0) store.write("$index", null)
            else if (index % 3 == 1) store.write("$index", "edited-$index") } } }
        val expected = (0 until 96).mapNotNull { when (it % 3) { 0 -> null; 1 -> "edited-$it"; else -> "duplicate-label-$it" } }.toSet()
        assertEquals(expected, store.records.first().toSet()); job.cancelAndJoin()
        val copied = file.copyTo(dir.resolve("restored.preferences_pb")); val restoredJob = SupervisorJob()
        try {
            val restored = open(copied, restoredJob)
            assertEquals(expected, restored.records.first().toSet())
        } finally { restoredJob.cancelAndJoin() }
    }
}
