package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.ModelDao
import com.mine.minechat.core.database.dao.ProviderDao
import com.mine.minechat.core.database.entity.ModelEntity
import com.mine.minechat.core.database.entity.ProviderEntity
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.core.model.VoiceProtocol
import com.mine.minechat.core.repository.security.ApiKeyCipher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 语音配置 → provider + model 的落盘契约。
 *
 * 钉四件事：① 同连接复用 provider（key 只存一份）；② 能力参数进 capability_config 且**不含密钥**；
 * ③ 删配置会清 model 与无主 provider；④ 读回仍是 VoiceProfile（网络层形状不变）。
 */
class VoiceProfilesRepositoryImplTest {

    private class FakeCipher : ApiKeyCipher {
        override fun encrypt(plain: String): String = if (plain.isEmpty()) "" else "enc:$plain"
        override fun decrypt(stored: String): String = stored.removePrefix("enc:")
    }

    private class FakeProviderDao : ProviderDao {
        val rows = mutableListOf<ProviderEntity>()
        private val flow = MutableStateFlow<List<ProviderEntity>>(emptyList())
        private fun refresh() { flow.value = rows.toList() }
        override fun observeAll(): Flow<List<ProviderEntity>> = flow
        override suspend fun getAll(): List<ProviderEntity> = rows.toList()
        override suspend fun getById(id: String): ProviderEntity? = rows.firstOrNull { it.id == id }
        override suspend fun upsert(provider: ProviderEntity) {
            val i = rows.indexOfFirst { it.id == provider.id }
            if (i >= 0) rows[i] = provider else rows.add(provider)
            refresh()
        }
        override suspend fun delete(provider: ProviderEntity) { rows.removeAll { it.id == provider.id }; refresh() }
        override suspend fun deleteById(id: String) { rows.removeAll { it.id == id }; refresh() }
        override suspend fun updateSortOrder(id: String, sortOrder: Int) {
            val i = rows.indexOfFirst { it.id == id }
            if (i >= 0) rows[i] = rows[i].copy(sortOrder = sortOrder)
            refresh()
        }
        override suspend fun maxSortOrder(): Int? = rows.maxOfOrNull { it.sortOrder }
    }

    private class FakeModelDao : ModelDao {
        val rows = mutableListOf<ModelEntity>()
        private val flow = MutableStateFlow<List<ModelEntity>>(emptyList())
        private fun refresh() { flow.value = rows.toList() }
        override fun observeAll(): Flow<List<ModelEntity>> = flow
        override suspend fun getByProvider(providerId: String): List<ModelEntity> =
            rows.filter { it.providerId == providerId }
        override suspend fun getByTypes(types: List<String>): List<ModelEntity> =
            rows.filter { it.type in types }
        override suspend fun countByProvider(providerId: String): Int =
            rows.count { it.providerId == providerId }
        override suspend fun getById(id: String): ModelEntity? = rows.firstOrNull { it.id == id }
        override suspend fun findIdByWire(providerId: String, wireId: String): String? =
            rows.firstOrNull { it.providerId == providerId && it.wireId == wireId }?.id
        override suspend fun upsert(model: ModelEntity) {
            val i = rows.indexOfFirst { it.id == model.id }
            if (i >= 0) rows[i] = model else rows.add(model)
            refresh()
        }
        override suspend fun deleteById(id: String) { rows.removeAll { it.id == id }; refresh() }
    }

    private fun profile(
        id: String,
        kind: VoiceKind = VoiceKind.TTS,
        key: String = "sk-1",
        model: String = "tts-1",
        voice: String = "alex",
    ) = VoiceProfile(
        id = id,
        name = "配置-$id",
        kind = kind,
        protocol = VoiceProtocol.OpenAICompat,
        baseUrl = "https://api.example.com/v1",
        apiKey = key,
        path = "/audio/speech",
        model = model,
        voice = voice,
        format = "mp3",
        maxCharsPerSegment = 3000,
    )

    private val directTx = object : TransactionRunner {
        override suspend fun <R> run(block: suspend () -> R): R = block()
    }

    private fun repo(
        providers: FakeProviderDao = FakeProviderDao(),
        models: FakeModelDao = FakeModelDao(),
    ) = Triple(
        providers,
        models,
        VoiceProfilesRepositoryImpl(providers, models, FakeCipher(), directTx),
    )

    @Test
    fun `同连接的两条配置只建一个 provider，key 只存一份且加密`() = runTest {
        val (providers, models, repo) = repo()
        repo.save(listOf(profile("t1"), profile("t2", voice = "bella")))

        assertEquals(1, providers.rows.size, "同 baseUrl + key 必须复用 provider")
        assertEquals(2, models.rows.size)
        assertTrue(providers.rows.single().apiKey.startsWith("enc:"), "落盘必须是密文")
        assertEquals("sk-1", repo.profiles.first().first { it.id == "t1" }.apiKey, "读回必须解密成明文")

        val config = models.rows.first().capabilityConfig
        assertTrue(config.contains("\"voice\""))
        assertFalse(config.contains("sk-1"), "capability_config 里绝不允许出现密钥")
    }

    @Test
    fun `删配置会删 model 并清掉无主 provider`() = runTest {
        val (providers, models, repo) = repo()
        repo.save(listOf(profile("t1"), profile("t2")))
        assertEquals(1, providers.rows.size)

        repo.save(listOf(profile("t2")))
        assertEquals(listOf("t2"), models.rows.map { it.id })
        assertEquals(1, providers.rows.size, "还有 t2 挂着，provider 不能删")

        repo.save(emptyList())
        assertTrue(models.rows.isEmpty())
        assertTrue(providers.rows.isEmpty(), "没有任何 model 的旧 provider 必须回收")
    }

    @Test
    fun `换 key 会建第二个 provider，旧的无主 provider 被回收`() = runTest {
        val (providers, models, repo) = repo()
        repo.save(listOf(profile("t1", key = "sk-1")))
        val oldProviderId = models.rows.single().providerId

        repo.save(listOf(profile("t1", key = "sk-2")))
        assertEquals(1, providers.rows.size)
        assertEquals("sk-2", repo.profiles.first().single().apiKey)
        assertFalse(providers.rows.single().id == oldProviderId, "连接变了 = 换 provider 行")
        assertNotNull(models.rows.single().providerId)
    }

    @Test
    fun `ASR 落 AUDIO 输入、TTS 落 AUDIO 输出`() = runTest {
        val (_, models, repo) = repo()
        repo.save(listOf(profile("t1", kind = VoiceKind.TTS), profile("a1", kind = VoiceKind.ASR, model = "whisper-1")))

        val tts = models.rows.first { it.type == ModelType.TTS.name }
        val asr = models.rows.first { it.type == ModelType.ASR.name }
        assertEquals("TEXT", tts.inputModalities)
        assertEquals("AUDIO", tts.outputModalities)
        assertEquals("AUDIO", asr.inputModalities)
        assertEquals("TEXT", asr.outputModalities)
    }

    @Test
    fun `空 key 的自建服务也能存`() = runTest {
        val (providers, _, repo) = repo()
        repo.save(listOf(profile("t1", key = "")))
        assertEquals("", providers.rows.single().apiKey)
        assertEquals("", repo.profiles.first().single().apiKey)
    }
}
