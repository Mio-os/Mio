package com.mine.minechat.core.repository.generation

import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.PreferencesSerializer
import com.mine.minechat.core.datastore.AdvancedImageProfileStore
import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.domain.generation.AdvancedImageGenerationService
import com.mine.minechat.core.domain.generation.ImageConfigurationError
import com.mine.minechat.core.domain.repository.AdvancedImageAccess
import com.mine.minechat.core.domain.repository.AdvancedImageGenerationRepository
import com.mine.minechat.core.model.generation.AdvancedImageProfile
import com.mine.minechat.core.model.generation.AdvancedImageProtocol
import com.mine.minechat.core.model.generation.formats
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class PrivateImageProfilesTest {
    @TempDir lateinit var dir: File
    private class TestVault {
        var key: SecretKey? = null
        val keys = ImageProfileKeys({ key }, { key ?: KeyGenerator.getInstance("AES").run {
            init(256); generateKey().also { key = it }
        } })
    }
    private fun fixture(test: suspend (AdvancedImageProfileStore) -> Unit) = runBlocking {
        val job = SupervisorJob()
        val file = dir.resolve("images.preferences_pb").toOkioPath()
        try { test(AdvancedImageProfileStore(PreferenceDataStoreFactory.create(
            storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) { file }, scope = CoroutineScope(Dispatchers.IO + job)))) }
        finally { job.cancelAndJoin() }
    }

    @Test fun sameNameAndModelStillUseOnlyTheirOwnEndpointAndCredential() = fixture { store ->
        val profiles = AdvancedImageProfiles(store, TestVault().keys)
        val first = AdvancedImageProfile("1", "same", "https://one.test/v1beta", "wire")
        val second = first.copy(id = "2", baseUrl = "https://two.test/gateway")
        profiles.save(first, "key-first"); profiles.save(second, "key-second")
        assertEquals(listOf(first, second), profiles.profiles.first())
        val calls = mutableListOf<Pair<String, String>>()
        val service = AdvancedImageGenerationService(profiles, object : AdvancedImageGenerationRepository {
            override suspend fun <T> consume(access: AdvancedImageAccess, prompt: String, aspectRatio: String,
                deliver: suspend (ImageBytes) -> T): T {
                calls += access.profile.baseUrl to access.apiKey
                return deliver(ImageBytes { it.write(1) })
            }
        })
        for (id in listOf("2", "1")) service.generate(id, "cat", null) {}
        profiles.save(first.copy(baseUrl = "https://three.test"), "rotated-key")
        service.generate("1", "cat", null) {}; profiles.delete("1"); service.generate("2", "cat", null) {}
        assertNull(profiles.access("1"))
        assertEquals(listOf(second.baseUrl to "key-second", first.baseUrl to "key-first",
            "https://three.test" to "rotated-key", second.baseUrl to "key-second"), calls)
        assertFalse(store.read("2")!!.contains("key-second")); assertFalse(profiles.access("2").toString().contains("key-second"))
    }

    @Test fun legacyRowAndRestoredUnreadableKeyNeverTransmitOrFallBack() = fixture { store ->
        val vault = TestVault(); val profiles = AdvancedImageProfiles(store, vault.keys)
        store.write("old", """{"id":"old","providerId":"any-general-provider","wireId":"wire","name":"kept"}""")
        val old = profiles.profiles.first().single()
        assertEquals("old", old.id); assertEquals("", old.baseUrl); assertEquals("", profiles.access("old")!!.apiKey)
        val service = AdvancedImageGenerationService(profiles, object : AdvancedImageGenerationRepository {
            override suspend fun <T> consume(access: AdvancedImageAccess, prompt: String, aspectRatio: String,
                deliver: suspend (ImageBytes) -> T): T = error("unexpected transmission")
        })
        suspend fun assertUnconfigured() { assertTrue(runCatching { service.generate("old", "cat", null) {} }.exceptionOrNull() is ImageConfigurationError) }
        assertUnconfigured()
        val configured = old.copy(baseUrl = "https://private.test")
        profiles.save(old, "key")
        assertUnconfigured()
        profiles.save(configured.copy(wireId = ""), "key")
        assertUnconfigured()
        profiles.save(configured, "")
        assertFalse(store.read("old")!!.contains("sealedKey"))
        assertUnconfigured()
        for (badKey in listOf("  ", "line\nbreak")) assertTrue(runCatching { profiles.save(configured, badKey) }.isFailure)
        profiles.save(configured, "own-secret"); assertFalse(store.read("old")!!.contains("providerId"))
        val record = store.read("old"); val failing = AdvancedImageProfiles(store, ImageProfileKeys({ null }, { error("vault unavailable") }))
        assertTrue(runCatching { failing.save(configured, "new-secret") }.isFailure); assertEquals(record, store.read("old"))
        vault.key = null; assertUnconfigured(); profiles.save(configured, "replacement")
        assertEquals("replacement", profiles.access("old")!!.apiKey)
    }

    @Test fun allProtocolsRoundTripAndLegacyKeepsItsEncryptedKey() = fixture { store ->
        val profiles = AdvancedImageProfiles(store, TestVault().keys)
        for (protocol in AdvancedImageProtocol.entries) {
            val profile = AdvancedImageProfile(protocol.name, "同名", "https://private.test", "wire", protocol = protocol)
            profiles.save(profile, "key-${protocol.name}")
            val row = store.read(profile.id)!!
            assertTrue(row.contains("\"protocol\":\"${protocol.name}\"")); assertFalse(row.contains("key-"))
            if (protocol == AdvancedImageProtocol.GEMINI) store.write(profile.id, row.replace(",\"protocol\":\"GEMINI\"", ""))
            assertEquals(profile, profiles.access(profile.id)!!.profile)
            assertEquals("key-${protocol.name}", profiles.access(profile.id)!!.apiKey)
        }
        assertEquals(AdvancedImageProtocol.entries.size, profiles.profiles.first().size)
        store.write("unknown", """{"id":"unknown","name":"x","wireId":"m","protocol":"UNKNOWN"}""")
        assertTrue(runCatching { profiles.access("unknown") }.isFailure)
    }

    @Test fun protocolRejectsUnsupportedRatioBeforeTransport() = fixture { store ->
        val profiles = AdvancedImageProfiles(store, TestVault().keys)
        val service = AdvancedImageGenerationService(profiles, object : AdvancedImageGenerationRepository {
            override suspend fun <T> consume(access: AdvancedImageAccess, prompt: String, aspectRatio: String,
                deliver: suspend (ImageBytes) -> T): T = error("unexpected network access")
        })
        for (protocol in AdvancedImageProtocol.entries) {
            profiles.save(AdvancedImageProfile("id", "x", "https://private.test", "m", protocol = protocol), "key")
            for (ratio in (AdvancedImageProfile.ratios + "0:1") - protocol.formats.keys) {
                assertTrue(runCatching { service.generate("id", "cat", ratio) {} }.exceptionOrNull() is ImageConfigurationError)
            }
        }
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
