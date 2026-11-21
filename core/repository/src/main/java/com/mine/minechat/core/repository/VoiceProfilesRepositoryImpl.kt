package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.ModelDao
import com.mine.minechat.core.database.dao.ProviderDao
import com.mine.minechat.core.database.entity.ModelEntity
import com.mine.minechat.core.database.entity.ProviderEntity
import com.mine.minechat.core.domain.repository.GeminiVoice
import com.mine.minechat.core.domain.repository.sameVoiceConnection
import com.mine.minechat.core.domain.repository.VoiceProfilesRepository
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.ProviderKind
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.TtsPlaybackMode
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

// 语音配置仓库：存储 = provider + model；一行配置 = 一个 provider（连接+密钥，按 baseUrl+key 复用）
// + 一个 model（TTS/ASR），语音专属字段落 capability_config JSON，密钥只住 provider.api_key；
// save 整体覆盖：匹配/新建 provider → upsert model → 删不再出现的 model → 清无主语音 provider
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
                    // 只认语音专用渠道（MODEL 提供商下的 TTS/ASR 行不归语音页）
                    if (provider.kind != ProviderKind.VOICE.name) return@mapNotNull null
                    model.toVoiceProfile(provider) to (order[model.providerId] ?: Int.MAX_VALUE)
                }
                .sortedWith(compareBy({ it.second }, { it.first.name }))
                .map { it.first }
                .toList()
        }.flowOn(Dispatchers.IO)

    override suspend fun selectVoice(expected: VoiceProfile, voice: GeminiVoice): Boolean = tx.run {
        val model = modelDao.getById(expected.id) ?: return@run false
        val provider = providerDao.getById(model.providerId) ?: return@run false
        val current = model.toVoiceProfile(provider)
        if (!current.sameVoiceConnection(expected)) return@run false
        val config = encodeCapability(current.copy(voice = voice.id, voiceDisplayName = voice.displayName))
        modelDao.upsert(model.copy(capabilityConfig = config))
        true
    }

    override suspend fun save(profiles: List<VoiceProfile>) {
        tx.run {
            val providers = providerDao.getAll()
                .filter { it.kind == ProviderKind.VOICE.name }
                .toMutableList()
            val voiceIds = providers.mapTo(mutableSetOf()) { it.id }
            val existing = modelDao.getByTypes(VOICE_TYPES).filter { it.providerId in voiceIds }
            val oldProviderIds = existing.map { it.providerId }.toSet()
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
            oldProviderIds.forEach { providerId ->
                val provider = providerDao.getById(providerId)
                // 只回收语音渠道：MODEL 提供商即便没有模型也不归语音页处置
                if (provider != null && provider.kind == ProviderKind.VOICE.name &&
                    modelDao.countByProvider(providerId) == 0
                ) {
                    providerDao.deleteById(providerId)
                }
            }
        }
    }

    // 连接匹配：同协议族 + 同 baseUrl + 同明文 key（密文随机 IV 不可比，先解密；空 key 按空串匹配）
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
            voiceDisplayName = config.voiceDisplayName,
            // 风格指令（MiMo 的 user message）；老数据无此键 = 空串 = 不发 user
            instruction = config.instruction,
            // 格式空值回落协议默认（MiMo 不吃 mp3）
            format = config.format.ifBlank { config.protocolOrDefault().defaultTtsFormat },
            maxCharsPerSegment = config.maxCharsPerSegment
                .takeIf { it > 0 } ?: VoiceProfile.DEFAULT_MAX_CHARS_PER_SEGMENT,
            enabled = enabled,
            ttsPlaybackMode = config.ttsPlaybackMode,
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
        contextTokens = 0,
        thinkingConfig = "",
        capabilityConfig = encodeCapability(this),
        // 启用中标志落本列，不进 capability_config JSON
        enabled = enabled,
    )

    private fun encodeCapability(profile: VoiceProfile): String = buildJsonObject {
        put("protocol", profile.protocol.name)
        put("path", profile.path)
        put("voice", profile.voice)
        if (profile.voiceDisplayName.isNotBlank()) put("voiceDisplayName", profile.voiceDisplayName)
        put("instruction", profile.instruction)
        put("format", profile.format)
        put("maxCharsPerSegment", profile.maxCharsPerSegment)
        if (profile.kind == VoiceKind.TTS) put("ttsPlaybackMode", profile.ttsPlaybackMode.name)
    }.toString()

    private fun decodeCapability(raw: String): VoiceCapability {
        if (raw.isBlank()) return VoiceCapability()
        val obj = runCatching { voiceJson.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: return VoiceCapability()
        return VoiceCapability(
            protocol = obj["protocol"]?.jsonPrimitive?.contentOrNull ?: VoiceProtocol.DEFAULT.name,
            path = obj["path"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            voice = obj["voice"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            voiceDisplayName = obj["voiceDisplayName"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            instruction = obj["instruction"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            format = obj["format"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            maxCharsPerSegment = obj["maxCharsPerSegment"]?.jsonPrimitive?.intOrNull
                ?: VoiceProfile.DEFAULT_MAX_CHARS_PER_SEGMENT,
            ttsPlaybackMode = TtsPlaybackMode.entries.firstOrNull {
                it.name == obj["ttsPlaybackMode"]?.jsonPrimitive?.contentOrNull
            } ?: TtsPlaybackMode.Batch,
        )
    }

    // 落 capability_config 的形状；以后 IMAGE/VIDEO 另开 DTO
    private data class VoiceCapability(
        val protocol: String = VoiceProtocol.DEFAULT.name,
        val path: String = "",
        val voice: String = "",
        val voiceDisplayName: String = "",
        val instruction: String = "",
        val format: String = "",
        val maxCharsPerSegment: Int = VoiceProfile.DEFAULT_MAX_CHARS_PER_SEGMENT,
        val ttsPlaybackMode: TtsPlaybackMode = TtsPlaybackMode.Batch,
    ) {
        // 坏枚举值回落默认协议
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
