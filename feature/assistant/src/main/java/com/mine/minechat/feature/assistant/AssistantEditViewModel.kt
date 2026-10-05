package com.mine.minechat.feature.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.prompt.card.CharacterCardFields
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.DEFAULT_THINKING_TEMPLATE
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.core.model.ThinkingLevel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 助手单字段编辑 VM（模型配置 / 助手设定 / 提示词 三子页共用）：载入后任意 setter 立即 upsert 落库，无保存按钮。
 * 每次编辑基于当前 [Assistant] copy（幂等）；三个子页各持独立实例，进入时各自 load 拿最新值。
 */
class AssistantEditViewModel(
    private val assistantRepo: AssistantRepository,
    private val modelRepo: ModelRepository,
) : ViewModel() {

    private val _assistant = MutableStateFlow<Assistant?>(null)
    val assistant: StateFlow<Assistant?> = _assistant.asStateFlow()

    /**
     * **全量**模型清单（只读）：配置页名字解析 / 压缩窗口判据吃它；
     * 弹层可选清单在页面处按 [com.mine.minechat.core.model.chatSelectable] 过滤只剩 CHAT（2026-09-29 拍板）。
     */
    val models: StateFlow<List<ModelInfo>> = modelRepo.models
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun load(assistantId: String) {
        viewModelScope.launch {
            _assistant.value = assistantRepo.getById(assistantId)
        }
    }

    private fun update(transform: (Assistant) -> Assistant) {
        val current = _assistant.value ?: return
        val updated = transform(current)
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

    /** 导入角色卡：整卡覆盖角色卡字段（保留 id/模型/背景等本机配置）。 */
    fun onImportCard(fields: CharacterCardFields) = update {
        it.copy(
            name = fields.name,
            description = fields.description,
            personality = fields.personality,
            scenario = fields.scenario,
            firstMessage = fields.firstMessage,
            mesExamples = fields.mesExamples,
            nickname = fields.nickname,
            groupOnlyGreetings = fields.groupOnlyGreetings,
            alternateGreetings = fields.alternateGreetings,
            mainPromptOverride = fields.systemPrompt,
            postHistoryInstructions = fields.postHistoryInstructions,
            creatorNotes = fields.creatorNotes,
            creator = fields.creator,
            characterVersion = fields.characterVersion,
            source = fields.source,
            cardTags = fields.tags,
        )
    }

    fun onModelSelect(id: String) = update { it.copy(modelId = id) }
    fun onStreamOutputToggle(enabled: Boolean) = update { it.copy(streamOutput = enabled) }
    fun onTemperatureChange(value: Float?) = update { it.copy(temperature = value) }
    fun onTopPChange(value: Float?) = update { it.copy(topP = value) }

    // ---- 自动压缩（design/功能/自动压缩/方案.md §3.5；取值一律经 TaskModelResolver，见 Assistant.compressModelId 的 ⚠） ----
    fun onCompressModelSelect(id: String) = update { it.copy(compressModelId = id) }
    fun onCompressKeepPercentChange(value: Int) = update { it.copy(compressKeepPercent = value) }

    /** 触发比例：0 = 关闭自动压缩（滚轮首档）。 */
    fun onCompressTriggerPercentChange(value: Int) = update { it.copy(compressTriggerPercent = value) }
    fun onGradientBackgroundToggle(enabled: Boolean) = update { it.copy(useGradientBackground = enabled) }
    fun onBackgroundChange(value: String) = update { it.copy(background = value) }
    fun onBackgroundOpacityChange(value: Float) = update { it.copy(backgroundOpacity = value) }
    fun onAvatarChange(value: String) = update { it.copy(avatar = value) }

    // ---- 思考（请求体模板 + 推理强度档位，语义对齐 design/demo/think_bodyreq.html 原型） ----

    private fun updateThinking(transform: (ThinkingConfig) -> ThinkingConfig) =
        update { it.copy(thinking = transform(it.thinking)) }

    fun onThinkingTemplateChange(value: String) = updateThinking { it.copy(template = value) }

    fun onThinkingTemplateReset() = updateThinking { it.copy(template = DEFAULT_THINKING_TEMPLATE) }

    fun onThinkingLevelLabelChange(index: Int, value: String) = updateThinking { cfg ->
        cfg.withLevel(index) { it.copy(label = value) }
    }

    fun onThinkingLevelValueChange(index: Int, value: String) = updateThinking { cfg ->
        cfg.withLevel(index) { it.copy(value = value) }
    }

    /** 添加档位：追加一个空值档（= null）并选中它；[label] 由 UI 传本地化默认名（「档位N」）。 */
    fun onThinkingAddLevel(label: String) = updateThinking { cfg ->
        val levels = cfg.levels + ThinkingLevel(label, "")
        cfg.copy(levels = levels, selectedIndex = levels.lastIndex)
    }

    /** 删除档位：仅剩 1 档时不动（UI 层负责 shake 拒绝提示）；删除后修正选中下标（对齐原型 removeItem）。 */
    fun onThinkingDeleteLevel(index: Int) = updateThinking { cfg ->
        if (cfg.levels.size <= 1 || index !in cfg.levels.indices) return@updateThinking cfg
        val levels = cfg.levels.filterIndexed { i, _ -> i != index }
        val selected = when {
            cfg.selectedIndex >= levels.size -> levels.lastIndex
            index < cfg.selectedIndex -> cfg.selectedIndex - 1
            else -> cfg.selectedIndex
        }
        cfg.copy(levels = levels, selectedIndex = selected)
    }

    /** 档位重置为默认四档（模板不动，对齐原型「重置默认」）；选中回 0（关闭）。 */
    fun onThinkingLevelsReset() = updateThinking {
        it.copy(levels = ThinkingConfig.DEFAULT_THINKING_LEVELS, selectedIndex = 0)
    }

    /** 切换当前档位（滑条拖动会高频回调，同值早退避免重复落库）。 */
    fun onThinkingSelect(index: Int) = updateThinking { cfg ->
        val clamped = index.coerceIn(0, cfg.levels.lastIndex)
        if (clamped == cfg.selectedIndex) cfg else cfg.copy(selectedIndex = clamped)
    }

    /** 改指定下标的档位（越界不动）。 */
    private fun ThinkingConfig.withLevel(
        index: Int,
        transform: (ThinkingLevel) -> ThinkingLevel,
    ): ThinkingConfig =
        if (index !in levels.indices) this
        else copy(levels = levels.toMutableList().also { it[index] = transform(it[index]) })
}