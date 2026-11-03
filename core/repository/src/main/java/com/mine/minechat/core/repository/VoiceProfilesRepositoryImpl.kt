package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.ModelDao
import com.mine.minechat.core.database.dao.ProviderDao
import com.mine.minechat.core.database.entity.ModelEntity
import com.mine.minechat.core.database.entity.ProviderEntity
import com.mine.minechat.core.domain.repository.VoiceProfilesRepository
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.ProviderKind
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.core.model.VoiceProtocol
import com.mine.minechat.core.repository.security.ApiKeyCipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * 语音配置仓库（M5）：**存储 = provider + model**，不再是 DataStore JSON。
 *
 * ## 一行语音配置 = 一个 provider（连接+密钥）+ 一个 model（TTS/ASR 能力）
 *
 * - `VoiceProfile.id` 直接作 `model.id`（稳定）；
 * - `provider` 按 `(baseUrl, apiKey)` 复用：同一服务下配多条音色/模型只存一份 key；
 * - 语音专属字段（protocol/path/voice/format/maxChars）落 `model.capability_config` JSON；
 * - **密钥只住 `provider.api_key`**（Keystore 加密），`capability_config` 里绝不出现 key。
 *
 * ## 读
 *
 * `combine(provider, model)` 现拼 `VoiceProfile` DTO，网络层（TtsRepository/AsrRepository）
 * 与 UI 的入参形状零变化。
 *
 * ## 写（整体覆盖）
 *
 * 先按连接匹配/新建 provider，再 upsert model；随后删掉本表里不再出现的 TTS/ASR model，
 * 最后清掉「没有任何 model 的旧 provider」（被聊天下挂着的 provider 自然保留）。
 */
class VoiceProfilesRepositoryImpl(
    private val providerDao: ProviderDao,
    private val modelDao: ModelDao,
    private val cipher: ApiKeyCipher,
    private val tx: TransactionRunner,
) : VoiceProfilesRepository {

    override val profiles: Flow<List<VoiceProfile>> =
        combine(providerDao.observeAll(), modelDao.observeAll()) { providers, models ->
            val byId = providers.associateBy { it.id }
            val order = providers.withIndex().associate { (index, provider) -> provider.id to index }
            models.asSequence()
                .filter { it.type == ModelType.TTS.name || it.type == ModelType.ASR.name }
                .mapNotNull { model ->
                    val provider = byId[model.providerId] ?: return@mapNotNull null
                    // 只认语音专用渠道：MODEL 提供商下即使混进 TTS/ASR 行也不归语音页（防御）
                    if (provider.kind != ProviderKind.VOICE.name) return@mapNotNull null
                    model.toVoiceProfile(provider) to (order[model.providerId] ?: Int.MAX_VALUE)
                }
                .sortedWith(compareBy({ it.second }, { it.first.name }))
                .map { it.first }
                .toList()
        }.flowOn(Dispatchers.IO)

    override suspend fun save(profiles: List<VoiceProfile>) {
        tx.run {
            val existing = modelDao.getByTypes(VOICE_TYPES)
            val oldProviderIds = existing.map { it.providerId }.toSet()
            val providers = providerDao.getAll()
                .filter { it.kind == ProviderKind.VOICE.name }
                .toMutableList()
            var nextSortOrder = (providerDao.maxSortOrder() ?: -1) + 1
            val writtenModelIds = mutableSetOf<String>()

            profiles.forEach { profile ->
                val modelId = profile.id.ifBlank { UUID.randomUUID().toString() }
                writtenModelIds += modelId
                val provider = providers.firstOrNull { it.matches(profile) }
                    ?: ProviderEntity(
                        id = UUID.randomUUID().toString(),
                        name = profile.name.ifBlank { profile.displayName },
                        type = ProviderType.OpenAI.name,
                        baseUrl = profile.baseUrl,
                        apiKey = cipher.encrypt(profile.apiKey),
                        path = "",
                        enabled = true,
                        sortOrder = nextSortOrder++,
                        kind = ProviderKind.VOICE.name,
                    ).also {
                        providers += it
                        providerDao.upsert(it)
                    }
                modelDao.upsert(profile.toEntity(modelId, provider.id))
            }

            existing.filterNot { it.id in writtenModelIds }.forEach { modelDao.deleteById(it.id) }
            (oldProviderIds + existing.map { it.providerId }).distinct().forEach { providerId ->
                val provider = providerDao.getById(providerId)
                // 只回收语音渠道：MODEL 提供商即便当下没有模型也不归语音页处置
                if (provider != null && provider.kind == ProviderKind.VOICE.name &&
                    modelDao.countByProvider(providerId) == 0
                ) {
                    providerDao.deleteById(providerId)
                }
            }
        }
    }

    /**
     * 连接匹配：同协议族（语音恒 OpenAI 兼容）+ 同 baseUrl + 同明文 key。
     * 密文每次随机 IV 不可直接比，故先解密；空 key（自建不鉴权）按空串匹配。
     */
    private fun ProviderEntity.matches(profile: VoiceProfile): Boolean =
        kind == ProviderKind.VOICE.name &&
            type == ProviderType.OpenAI.name &&
            baseUrl == profile.baseUrl &&
            cipher.decrypt(apiKey) == profile.apiKey

    private fun ModelEntity.toVoiceProfile(provider: ProviderEntity): VoiceProfile {
        val config = decodeCapability(capabilityConfig)
        return VoiceProfile(
            id = id,
            name = displayName,
            kind = if (type == ModelType.ASR.name) VoiceKind.ASR else VoiceKind.TTS,
            protocol = config.protocolOrDefault(),
            baseUrl = provider.baseUrl,
            apiKey = cipher.decrypt(provider.apiKey),
            path = config.path,
            model = wireId,
            voice = config.voice,
            // 格式空值回落按协议默认（OpenAI 兼容 mp3 / MiMo wav）而非全局常量——MiMo 不吃 mp3
            format = config.format.ifBlank { config.protocolOrDefault().defaultTtsFormat },
            maxCharsPerSegment = config.maxCharsPerSegment
                .takeIf { it > 0 } ?: VoiceProfile.DEFAULT_MAX_CHARS_PER_SEGMENT,
            enabled = enabled,
        )
    }

    private fun VoiceProfile.toEntity(modelId: String, providerId: String): ModelEntity = ModelEntity(
        id = modelId,
        wireId = model,
        displayName = name.ifBlank { displayName },
        providerId = providerId,
        type = kind.name,
        inputModalities = if (kind == VoiceKind.TTS) "TEXT" else "AUDIO",
        outputModalities = if (kind == VoiceKind.TTS) "AUDIO" else "TEXT",
        abilities = "",
        contextTokens = 0,
        thinkingConfig = "",
        capabilityConfig = encodeCapability(this),
        // 启用中标志落本列（「该方向正在使用哪一条」），不进 capability_config JSON
        enabled = enabled,
    )

    private fun encodeCapability(profile: VoiceProfile): String = buildJsonObject {
        put("protocol", profile.protocol.name)
        put("path", profile.path)
        put("voice", profile.voice)
        put("format", profile.format)
        put("maxCharsPerSegment", profile.maxCharsPerSegment)
    }.toString()

    private fun decodeCapability(raw: String): VoiceCapability {
        if (raw.isBlank()) return VoiceCapability()
        val obj = runCatching { voiceJson.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: return VoiceCapability()
        return VoiceCapability(
            protocol = obj["protocol"]?.jsonPrimitive?.contentOrNull ?: VoiceProtocol.DEFAULT.name,
            path = obj["path"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            voice = obj["voice"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            format = obj["format"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            maxCharsPerSegment = obj["maxCharsPerSegment"]?.jsonPrimitive?.intOrNull
                ?: VoiceProfile.DEFAULT_MAX_CHARS_PER_SEGMENT,
        )
    }

    /** 落 capability_config 的形状；以后 IMAGE/VIDEO 另开 DTO，不扩宽本表。 */
    private data class VoiceCapability(
        val protocol: String = VoiceProtocol.DEFAULT.name,
        val path: String = "",
        val voice: String = "",
        val format: String = "",
        val maxCharsPerSegment: Int = VoiceProfile.DEFAULT_MAX_CHARS_PER_SEGMENT,
    ) {
        /** 坏枚举值回落默认协议。 */
        fun protocolOrDefault(): VoiceProtocol =
            runCatching { VoiceProtocol.valueOf(protocol) }.getOrDefault(VoiceProtocol.DEFAULT)
    }

    private companion object {
        val VOICE_TYPES = listOf(ModelType.TTS.name, ModelType.ASR.name)
        val voiceJson = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        }
    }
}
