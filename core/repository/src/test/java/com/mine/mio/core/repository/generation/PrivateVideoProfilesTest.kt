package com.mine.mio.core.repository.generation

import com.mine.mio.core.database.dao.MediaProfileDao
import com.mine.mio.core.database.di.inMemoryMioDatabase
import com.mine.mio.core.model.generation.VideoProfile
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class PrivateVideoProfilesTest {
    @TempDir lateinit var dir: File
    private class TestVault {
        var key: SecretKey? = null
        val keys = VideoProfileKeys({ key }, { key ?: KeyGenerator.getInstance("AES").run {
            init(256); generateKey().also { key = it }
        } })
    }
    private fun fixture(test: suspend (MediaProfileDao) -> Unit) = runBlocking {
        val db = inMemoryMioDatabase()
        try { test(db.mediaProfileDao()) }
        finally { db.close() }
    }
    private suspend fun MediaProfileDao.read(id: String): String? = getById(id)?.payloadJson

    @Test fun editAndDeleteOneProfileKeepsOtherSecretsAndEndpoints() = fixture { store ->
        val repo = VideoProfiles(store, TestVault().keys)
        val first = VideoProfile("one", "同名", "https://one.test/api/v3", "ep-one")
        val second = first.copy(id = "two", baseUrl = "https://two.test/api/v3")
        repo.save(first, "secret-A")
        repo.save(second, "secret-B")
        assertFalse(store.read("one")!!.contains("secret-A"))
        repo.save(first.copy(wireId = "ep-three"), "rotated")
        assertEquals("ep-three", repo.access("one")!!.profile.wireId)
        assertEquals("rotated", repo.access("one")!!.apiKey)
        repo.save(first.copy(wireId = ""), "")
        assertEquals("", repo.access("one")!!.apiKey)
        assertFalse(store.read("one")!!.contains("sealedKey"))
        repo.delete("one")
        assertNull(repo.access("one"))
        assertEquals(second, repo.profiles.first().single())
        assertEquals("secret-B", repo.access("two")!!.apiKey)
    }

    @Test fun wrongRecordForeignDeviceAndCorruptCiphertextCannotYieldTheKey() {
        val keys = TestVault().keys
        val sealed = keys.seal("first", "private-key")
        assertNotEquals(sealed, keys.seal("first", "private-key"))
        assertEquals("private-key", keys.open("first", sealed)); assertEquals("", keys.open("second", sealed))
        val otherDevice = TestVault().keys.also { it.seal("first", "unrelated") }
        assertEquals("", otherDevice.open("first", sealed))
        for (invalid in listOf("", "not-base64", "AAAA", sealed.dropLast(4))) assertEquals("", keys.open("first", invalid))
    }
}
