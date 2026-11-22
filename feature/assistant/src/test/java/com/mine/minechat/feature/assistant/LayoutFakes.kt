package com.mine.minechat.feature.assistant

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PetSettingsRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.domain.repository.VoiceProfilesRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.PetBinding
import com.mine.minechat.core.model.PetRenderResolution
import com.mine.minechat.core.model.PetSettings
import com.mine.minechat.core.model.PetSpeechSettings
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.core.model.WorldBook
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

// 布局冒烟测试用的仓库替身（只服务 `*LayoutTest`）：读给种子 / 空集合，写落内存。

// 助手仓库：内存表 + 响应式流（布局页靠 assistants 取首帧数据）。
internal class LayoutAssistantRepository(seed: List<Assistant> = emptyList()) : AssistantRepository {

    private val stored = seed.associateBy { it.id }.toMutableMap()

    override val assistants = MutableStateFlow(seed)

    override fun assistantsSnapshot(): List<Assistant> = assistants.value

    override suspend fun assistantsNow(): List<Assistant> = assistants.value

    override suspend fun getById(id: String): Assistant? = stored[id]

    override suspend fun upsert(assistant: Assistant) {
        stored[assistant.id] = assistant
        assistants.value = stored.values.toList()
    }

    override suspend fun delete(id: String) {
        stored.remove(id)
        assistants.value = stored.values.toList()
    }

    override suspend fun copy(id: String): Assistant? {
        val source = stored[id] ?: return null
        val copied = source.copy(id = "${source.id}-copy", name = "${source.name}（副本）")
        upsert(copied)
        return copied
    }

    override suspend fun assistantConfig(id: String): SessionConfig = SessionConfig()
    override suspend fun updateAssistantConfig(id: String, transform: (SessionConfig) -> SessionConfig) {
        val current = getById(id) ?: return
        upsert(SessionConfig.applyTo(transform(SessionConfig.of(current)), current))
    }
}

// 模型仓库：恒空（胶囊走「未选择」分支）。
internal class LayoutModelRepository : ModelRepository {
    override val models = MutableStateFlow<List<ModelInfo>>(emptyList())
    override fun modelsSnapshot(): List<ModelInfo> = emptyList()
    override suspend fun getById(id: String): ModelInfo? = null
    override suspend fun getByProvider(providerId: String): List<ModelInfo> = emptyList()
    override suspend fun upsert(model: ModelInfo) = Unit
    override suspend fun delete(id: String) = Unit
}

// 提供商仓库：恒空（"当前生效协议"回落「未知」分支）。
internal class LayoutProviderRepository : ProviderRepository {
    override val providers = MutableStateFlow<List<Provider>>(emptyList())
    override suspend fun getById(id: String): Provider? = null
    override suspend fun upsert(provider: Provider) = Unit
    override suspend fun delete(id: String) = Unit
    override suspend fun reorder(orderedIds: List<String>) = Unit
}

// 预设仓库：恒空（绑定页气泡全落「未绑定」）。
internal class LayoutPresetRepository : PresetRepository {
    override val presets = MutableStateFlow<List<TavernPreset>>(emptyList())
    override suspend fun getById(id: String): TavernPreset? = null
    override suspend fun upsert(preset: TavernPreset) = Unit
    override suspend fun delete(id: String) = Unit
}

// 世界书仓库：恒空。
internal class LayoutWorldBookRepository : WorldBookRepository {
    override val globalWorldBooks = MutableStateFlow<List<WorldBook>>(emptyList())
    override suspend fun ensurePrivateBook(assistantId: String): String = "book-$assistantId"
    override suspend fun getById(id: String): WorldBook? = null
    override suspend fun getByIds(ids: List<String>): List<WorldBook> = emptyList()
    override suspend fun getPrivateForAssistant(assistantId: String): List<WorldBook> = emptyList()
    override suspend fun upsert(worldBook: WorldBook) = Unit
    override suspend fun delete(id: String) = Unit
}

// 正则仓库：恒空。
internal class LayoutRegexRepository : RegexRepository {
    override val globalScripts = MutableStateFlow<List<RegexScript>>(emptyList())
    override fun observeByOwner(assistantId: String) = MutableStateFlow<List<RegexScript>>(emptyList())
    override fun observeByPreset(presetId: String) = MutableStateFlow<List<RegexScript>>(emptyList())
    override fun observeByGroup(groupId: String) = MutableStateFlow<List<RegexScript>>(emptyList())
    override suspend fun getByPreset(presetId: String): List<RegexScript> = emptyList()
    override suspend fun getById(id: String): RegexScript? = null
    override suspend fun getByIds(ids: List<String>): List<RegexScript> = emptyList()
    override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> = emptyList()
    override suspend fun upsert(script: RegexScript) = Unit
    override suspend fun delete(id: String) = Unit
}

// 空值助手：只给必填五项，其余全默认。
internal fun layoutAssistant(
    id: String = "a1",
    alternateGreetings: List<String> = emptyList(),
): Assistant = Assistant(
    id = id,
    name = "测试助手",
    avatar = "",
    modelId = "m1",
    alternateGreetings = alternateGreetings,
)

// 已载入 seed 的编辑 VM（Main 已设 Unconfined，load 同步完成，首帧即满载）。
internal fun loadedEditViewModel(seed: Assistant): AssistantEditViewModel {
    val repo = LayoutAssistantRepository(listOf(seed))
    return AssistantEditViewModel(repo, LayoutModelRepository(), LayoutProviderRepository(), LayoutPetSettings, LayoutVoiceProfiles)
        .also { it.load(seed.id) }
}

// 未载入的编辑 VM（空态）：页面走 assistant == null 的空壳分支，与满载态各钉一条。
internal fun emptyEditViewModel(): AssistantEditViewModel =
    AssistantEditViewModel(LayoutAssistantRepository(), LayoutModelRepository(), LayoutProviderRepository(), LayoutPetSettings, LayoutVoiceProfiles)

internal object LayoutPetSettings : PetSettingsRepository {
    override val settings = flowOf(PetSettings())
    override fun observeSpeech(assistantId: String) = flowOf(PetSpeechSettings())
    override suspend fun bind(binding: PetBinding) = Unit
    override suspend fun selectModel(path: String?) = Unit
    override suspend fun setResolution(resolution: PetRenderResolution) = Unit
    override suspend fun bindTts(assistantId: String, profileId: String?) = Unit
    override suspend fun setAutoSpeak(assistantId: String, enabled: Boolean) = Unit
}

internal object LayoutVoiceProfiles : VoiceProfilesRepository {
    override val profiles = flowOf(emptyList<VoiceProfile>())
    override suspend fun save(profiles: List<VoiceProfile>) = Unit
}
