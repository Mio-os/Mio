package com.mine.minechat.feature.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PetSettingsRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.VoiceProfilesRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.COMPRESS_TRIGGER_PERCENT_OFF
import com.mine.minechat.core.model.DEFAULT_COMPRESS_TRIGGER_PERCENT
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.PetSpeechSettings
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 助手单字段编辑 VM（模型配置 / 助手设定 / 提示词三子页共用）：setter 即改即落库，无保存按钮。
class AssistantEditViewModel(
    private val assistantRepo: AssistantRepository,
    private val modelRepo: ModelRepository,
    // 提供商只读清单（页面级展示保留）。
    private val providerRepo: ProviderRepository,
    private val petSettings: PetSettingsRepository,
    voiceProfiles: VoiceProfilesRepository,
) : ViewModel() {

    private val _assistant = MutableStateFlow<Assistant?>(null)
    val assistant: StateFlow<Assistant?> = _assistant.asStateFlow()

    // 全量模型清单（只读）：页面名字解析 / 压缩窗口判据用。
    val models: StateFlow<List<ModelInfo>> = modelRepo.models
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 全部提供商（只读）：解析助手绑定模型所属协议用。
    val providers: StateFlow<List<Provider>> = providerRepo.providers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val petSpeechError = MutableStateFlow<String?>(null)

    @OptIn(ExperimentalCoroutinesApi::class)
    internal val petSpeech = combine(
        assistant.map { it?.id }.distinctUntilChanged().flatMapLatest { id ->
            if (id == null) flowOf(null) else petSettings.observeSpeech(id)
        },
        voiceProfiles.profiles.map { profiles -> profiles.filter { it.kind == VoiceKind.TTS && it.ready } },
        petSpeechError,
        ::AssistantPetSpeechUiState,
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AssistantPetSpeechUiState())

    internal fun bindPetTts(profileId: String?) = savePetSpeech { petSettings.bindTts(it, profileId) }

    internal fun setPetAutoSpeak(enabled: Boolean) = savePetSpeech { petSettings.setAutoSpeak(it, enabled) }

    private fun savePetSpeech(write: suspend (String) -> Unit) {
        val id = assistant.value?.id ?: return
        viewModelScope.launch {
            petSpeechError.value = null
            try {
                write(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w("Assistant", "无法保存桌宠播报设置", e)
                petSpeechError.value = "无法保存桌宠播报设置"
            }
        }
    }

    fun load(assistantId: String) {
        viewModelScope.launch {
            _assistant.value = assistantRepo.getById(assistantId)
        }
    }

    // 首帧兜底：详情页快照随路由送入、组合期一次种进（幂等）——转场首帧即终态；
    // load() 到场以库真值接管。
    fun seed(assistant: Assistant) {
        if (_assistant.value != null) return
        _assistant.value = assistant
    }

    private fun update(transform: (Assistant) -> Assistant) {
        val current = _assistant.value ?: return
        val updated = transform(current)
        if (updated == current) return // 相等早退：同值/越界编辑不进状态、不落库
        _assistant.value = updated
        viewModelScope.launch { assistantRepo.upsert(updated) }
    }

    fun onNameChange(value: String) = update { it.copy(name = value) }

    // ---- 角色卡字段 ----
    fun onDescriptionChange(value: String) = update { it.copy(description = value) }
    fun onPersonalityChange(value: String) = update { it.copy(personality = value) }
    fun onScenarioChange(value: String) = update { it.copy(scenario = value) }
    fun onFirstMessageChange(value: String) = update { it.copy(firstMessage = value) }
    fun onMesExamplesChange(value: String) = update { it.copy(mesExamples = value) }

    // 备用开场白：按序号改单条。
    fun onAlternateGreetingChange(index: Int, value: String) = update {
        if (index < it.alternateGreetings.size) {
            it.copy(alternateGreetings = it.alternateGreetings.toMutableList().also { list -> list[index] = value })
        } else {
            it
        }
    }

    // 备用开场白：追加一条空卡片。
    fun onAddAlternateGreeting() = update { it.copy(alternateGreetings = it.alternateGreetings + "") }

    // 备用开场白：删除指定序号。
    fun onDeleteAlternateGreeting(index: Int) = update {
        if (index < it.alternateGreetings.size) {
            it.copy(alternateGreetings = it.alternateGreetings.filterIndexed { i, _ -> i != index })
        } else {
            it
        }
    }

    fun onModelSelect(id: String) = update { it.copy(modelId = id) }

    // ---- 自动压缩 ----
    fun onCompressKeepPercentChange(value: Int) = update { it.copy(compressKeepPercent = value) }

    // 压缩比（折叠区 ÷ 本值 = 摘要目标）。
    fun onCompressRatioChange(value: Int) = update { it.copy(compressRatio = value) }

    // 触发比例（仅「自动」方式下可改）。
    fun onCompressTriggerPercentChange(value: Int) = update { it.copy(compressTriggerPercent = value) }

    // 压缩方式：存储派生不新增键——「手动」= 触发档归 OFF，「自动」= 关着则落默认档。
    fun onCompressModeChange(auto: Boolean) = update {
        if (auto) {
            it.copy(
                compressTriggerPercent =
                    if (it.compressTriggerPercent > 0) it.compressTriggerPercent
                    else DEFAULT_COMPRESS_TRIGGER_PERCENT,
            )
        } else {
            it.copy(compressTriggerPercent = COMPRESS_TRIGGER_PERCENT_OFF)
        }
    }
    fun onGradientBackgroundToggle(enabled: Boolean) = update { it.copy(useGradientBackground = enabled) }
    fun onBackgroundChange(value: String) = update { it.copy(background = value) }
    fun onBackgroundOpacityChange(value: Float) = update { it.copy(backgroundOpacity = value) }
    fun onAvatarChange(value: String) = update { it.copy(avatar = value) }

}

internal data class AssistantPetSpeechUiState(
    val settings: PetSpeechSettings? = null,
    val profiles: List<VoiceProfile> = emptyList(),
    val error: String? = null,
)
