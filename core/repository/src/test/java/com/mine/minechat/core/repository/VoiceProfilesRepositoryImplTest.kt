package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.ModelDao
import com.mine.minechat.core.database.dao.ProviderDao
import com.mine.minechat.core.database.entity.ModelEntity
import com.mine.minechat.core.database.entity.ProviderEntity
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.ProviderKind
import com.mine.minechat.core.model.ProviderType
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

// 语音配置 → provider + model 的落盘契约：同连接复用 provider、能力参数不含密钥、
// 删配置清 model 与无主 provider、读回仍是 VoiceProfile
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
        assertEquals(ProviderKind.VOICE.name, providers.rows.single().kind, "语音行必须是 VOICE 种类")
        assertTrue(providers.rows.single().apiKey.startsWith("enc:"), "落盘必须是密文")
        assertEquals("sk-1", repo.profiles.first().first { it.id == "t1" }.apiKey, "读回必须解密成明文")

        val config = models.rows.first().capabilityConfig
        assertTrue(config.contains("\"voice\""))
        assertFalse(config.contains("sk-1"), "capability_config 里绝不允许出现密钥")
    }

    @Test
    fun `绝不复用 MODEL 提供商——同 baseUrl 与 key 也另建 VOICE 行`() = runTest {
        val providers = FakeProviderDao()
        val models = FakeModelDao()
        val repo = VoiceProfilesRepositoryImpl(providers, models, FakeCipher(), directTx)
        // 先摆一条聊天用的 MODEL 提供商：地址与 key 都和语音配置完全一致
        providers.rows += ProviderEntity(
            id = "pm",
            name = "聊天",
            type = ProviderType.OpenAI.name,
            baseUrl = "https://api.example.com/v1",
            apiKey = "enc:sk-1",
            kind = ProviderKind.MODEL.name,
        )

        repo.save(listOf(profile("t1")))

        assertEquals(2, providers.rows.size, "语音必须另建 VOICE 行，不能挂到聊天提供商")
        val voice = providers.rows.first { it.id != "pm" }
        assertEquals(ProviderKind.VOICE.name, voice.kind)
        assertEquals(voice.id, models.rows.single().providerId, "语音模型必须挂 VOICE 行")
        assertEquals("MODEL", providers.rows.first { it.id == "pm" }.kind, "聊天行不许被改写")
    }

    @Test
    fun `MODEL 提供商下混入的 TTS 行不归语音页`() = runTest {
        val providers = FakeProviderDao()
        val models = FakeModelDao()
        providers.rows += ProviderEntity(
            id = "pm",
            name = "聊天",
            type = ProviderType.OpenAI.name,
            baseUrl = "https://api.example.com/v1",
            apiKey = "enc:sk-1",
            kind = ProviderKind.MODEL.name,
        )
        models.rows += ModelEntity(
            id = "m1",
            wireId = "tts-1",
            displayName = "误挂的 TTS",
            providerId = "pm",
            type = ModelType.TTS.name,
        )
        val repo = VoiceProfilesRepositoryImpl(providers, models, FakeCipher(), directTx)

        assertTrue(repo.profiles.first().isEmpty(), "语音列表只认 VOICE 提供商的模型")
        repo.save(emptyList())
        assertEquals("m1", models.rows.single().id)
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
    fun `风格指令落 capability_config 并原样读回`() = runTest {
        val (_, models, repo) = repo()
        repo.save(listOf(profile("t1").copy(instruction = "温柔低沉的御姐音，语速略慢")))

        assertTrue(models.rows.single().capabilityConfig.contains("\"instruction\""), "指令必须进 capability_config")
        assertEquals("温柔低沉的御姐音，语速略慢", repo.profiles.first().single().instruction)
    }

    @Test
    fun `老数据没有 instruction 键时读回空串`() = runTest {
        val providers = FakeProviderDao()
        val models = FakeModelDao()
        providers.upsert(
            ProviderEntity(
                id = "pv",
                name = "语音",
                type = ProviderType.OpenAI.name,
                baseUrl = "https://api.example.com/v1",
                apiKey = "enc:sk-1",
                kind = ProviderKind.VOICE.name,
            ),
        )
        models.upsert(
            ModelEntity(
                id = "t1",
                wireId = "tts-1",
                displayName = "旧配置",
                providerId = "pv",
                type = ModelType.TTS.name,
                capabilityConfig = """{"protocol":"MiMo","path":"/chat/completions","voice":"Chloe","format":"wav","maxCharsPerSegment":3000}""",
            ),
        )
        val repo = VoiceProfilesRepositoryImpl(providers, models, FakeCipher(), directTx)

        assertEquals("", repo.profiles.first().single().instruction, "缺键 = 无指令 = 不发 user 消息")
    }

    @Test
    fun `空 key 的自建服务也能存`() = runTest {
        val (providers, _, repo) = repo()
        repo.save(listOf(profile("t1", key = "")))
        assertEquals("", providers.rows.single().apiKey)
        assertEquals("", repo.profiles.first().single().apiKey)
    }

    @Test
    fun `DeepSeek 同一连接可独立保留两条无模型音色`() = runTest {
        val (providers, models, repo) = repo()
        val base = profile("stella").copy(
            protocol = VoiceProtocol.DeepSeek,
            baseUrl = "https://api.deepseek.com/v1",
            model = "",
            path = "/tools/tts",
            voice = "stella",
            format = "wav",
            enabled = true,
        )
        repo.save(listOf(base, base.copy(id = "tide", voice = "tide", enabled = false)))

        assertEquals(1, providers.rows.size)
        assertTrue(models.rows.all { it.wireId.isEmpty() && "sk-1" !in it.capabilityConfig })
        val restored = repo.profiles.first().associateBy { it.id }
        assertEquals(setOf("stella", "tide"), restored.keys)
        assertEquals("tide", restored.getValue("tide").voice)
        assertTrue(restored.getValue("stella").ready && restored.getValue("stella").enabled)
        assertFalse(restored.getValue("tide").enabled)
    }

    @Test
    fun `启用标志落 model 的 enabled 列并随行往返`() = runTest {
        val (_, models, repo) = repo()
        repo.save(listOf(profile("t1").copy(enabled = true)))

        assertTrue(models.rows.single().enabled, "启用中标志必须落 enabled 列而不是 capability_config")
        assertTrue(repo.profiles.first().single().enabled)

        repo.save(listOf(profile("t1").copy(enabled = false)))
        assertFalse(models.rows.single().enabled)
        assertFalse(repo.profiles.first().single().enabled, "停用后读回必须是 false")
    }
}
