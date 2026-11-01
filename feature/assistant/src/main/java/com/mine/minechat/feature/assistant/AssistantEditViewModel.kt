package com.mine.minechat.feature.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.prompt.card.AssistantCardMapper
import com.mine.minechat.core.domain.prompt.card.CharacterCardFields
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.COMPRESS_TRIGGER_PERCENT_OFF
import com.mine.minechat.core.model.DEFAULT_COMPRESS_TRIGGER_PERCENT
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 助手单字段编辑 VM（模型配置 / 助手设定 / 提示词 三子页共用）：载入后任意 setter 内容有变即落库
 * （**相等早退**：越界/同值编辑零副作用，不进状态不落库），无保存按钮。
 * 每次编辑基于当前 [Assistant] copy（幂等）；三个子页各持独立实例，进入时各自 load 拿最新值。
 */
class AssistantEditViewModel(
    private val assistantRepo: AssistantRepository,
    private val modelRepo: ModelRepository,
    /** 提供商只读清单（页面级展示保留；思考已下沉到模型页，不再参与写路径）。 */
    private val providerRepo: ProviderRepository,
) : ViewModel() {

    private val _assistant = MutableStateFlow<Assistant?>(null)
    val assistant: StateFlow<Assistant?> = _assistant.asStateFlow()

    /**
     * **全量**模型清单（只读）：配置页名字解析 / 压缩窗口判据吃它；
     * 弹层可选清单在页面处按 [com.mine.minechat.core.model.chatSelectable] 过滤只剩 CHAT。
     */
    val models: StateFlow<List<ModelInfo>> = modelRepo.models
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * 全部提供商（只读）：思考子页/模型配置页要解析「助手绑定模型属于哪个协议」才能取对应那份思考配置
     * （[providerTypeOf] 的第二个入参）。与 [models] 同为页面级只读流，不参与写路径。
     */
    val providers: StateFlow<List<Provider>> = providerRepo.providers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun load(assistantId: String) {
        viewModelScope.launch {
            _assistant.value = assistantRepo.getById(assistantId)
        }
    }

    private fun update(transform: (Assistant) -> Assistant) {
        val current = _assistant.value ?: return
        val updated = transform(current)
        if (updated == current) return // 相等早退：越界/同值编辑零副作用（不进状态、不落库，2026-10-21 修复对齐 KDoc）
        _assistant.value = updated
        viewModelScope.launch { assistantRepo.upsert(updated) }
    }

    fun onNameChange(value: String) = update { it.copy(name = value) }
    fun onSystemPromptChange(value: String) = update { it.copy(systemPrompt = value) }

    // ---- 角色卡字段 ----
    fun onDescriptionChange(value: String) = update { it.copy(description = value) }
    fun onPersonalityChange(value: String) = update { it.copy(personality = value) }
    fun onScenarioChange(value: String) = update { it.copy(scenario = value) }
    fun onFirstMessageChange(value: String) = update { it.copy(firstMessage = value) }
    fun onMesExamplesChange(value: String) = update { it.copy(mesExamples = value) }
    fun onNicknameChange(value: String) = update { it.copy(nickname = value) }
    fun onGroupGreetingsChange(value: String) = update {
        it.copy(groupOnlyGreetings = value.lines().filter { line -> line.isNotBlank() })
    }
    fun onMainPromptOverrideChange(value: String) = update { it.copy(mainPromptOverride = value) }
    fun onPostHistoryInstructionsChange(value: String) = update { it.copy(postHistoryInstructions = value) }
    fun onCreatorNotesChange(value: String) = update { it.copy(creatorNotes = value) }
    fun onCreatorChange(value: String) = update { it.copy(creator = value) }
    fun onCharacterVersionChange(value: String) = update { it.copy(characterVersion = value) }
    fun onSourceChange(value: String) = update { it.copy(source = value) }
    fun onCardTagsChange(value: String) = update {
        it.copy(cardTags = value.split(",").map { it.trim() }.filter { it.isNotBlank() })
    }

    /** 备用开场白：按序号改单条。 */
    fun onAlternateGreetingChange(index: Int, value: String) = update {
        if (index < it.alternateGreetings.size) {
            it.copy(alternateGreetings = it.alternateGreetings.toMutableList().also { list -> list[index] = value })
        } else {
            it
        }
    }

    /** 备用开场白：追加一条空卡片。 */
    fun onAddAlternateGreeting() = update { it.copy(alternateGreetings = it.alternateGreetings + "") }

    /** 备用开场白：删除指定序号。 */
    fun onDeleteAlternateGreeting(index: Int) = update {
        if (index < it.alternateGreetings.size) {
            it.copy(alternateGreetings = it.alternateGreetings.filterIndexed { i, _ -> i != index })
        } else {
            it
        }
    }

    /** 导入角色卡：整卡覆盖角色卡字段（16 字段映射唯一出处 = AssistantCardMapper.overlay，保留 id/模型/背景等本机配置）。 */
    fun onImportCard(fields: CharacterCardFields) = update { AssistantCardMapper.overlay(it, fields) }

    fun onModelSelect(id: String) = update { it.copy(modelId = id) }
    fun onTemperatureChange(value: Float?) = update { it.copy(temperature = value) }
    fun onTopPChange(value: Float?) = update { it.copy(topP = value) }

    // ---- 自动压缩（design/功能/自动压缩/方案.md §3.5；取值一律经 TaskModelResolver，见 Assistant.compressModelId 的 ⚠） ----
    fun onCompressModelSelect(id: String) = update { it.copy(compressModelId = id) }
    fun onCompressKeepPercentChange(value: Int) = update { it.copy(compressKeepPercent = value) }

    /** 压缩比（折叠区 ÷ 本值 = 摘要目标）。 */
    fun onCompressRatioChange(value: Int) = update { it.copy(compressRatio = value) }

    /** 触发比例（仅「自动」方式下可改；滚轮表内无「关闭」档——关自动走方式枚举）。 */
    fun onCompressTriggerPercentChange(value: Int) = update { it.copy(compressTriggerPercent = value) }

    /**
     * 压缩方式枚举：**存储派生，不新增键**——
     * 切「手动」= 触发档归 [COMPRESS_TRIGGER_PERCENT_OFF]（自动压缩关，聊天页「立即压缩」本就恒可用）；
     * 切「自动」= 原本关着则落默认档 [DEFAULT_COMPRESS_TRIGGER_PERCENT]，已开着保持原档不动。
     */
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
