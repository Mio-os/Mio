package com.mine.minechat.feature.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.prompt.card.CharacterCardFields
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.core.model.ThinkingLevel
import com.mine.minechat.core.model.defaultThinking
import com.mine.minechat.core.model.forType
import com.mine.minechat.core.model.providerTypeOf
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
    /** 思考子页要按「助手绑定模型所属协议」取那一份配置（协议解析走 providerRepo）。 */
    private val providerRepo: ProviderRepository,
) : ViewModel() {

    private val _assistant = MutableStateFlow<Assistant?>(null)
    val assistant: StateFlow<Assistant?> = _assistant.asStateFlow()

    /**
     * **全量**模型清单（只读）：配置页名字解析 / 压缩窗口判据吃它；
     * 弹层可选清单在页面处按 [com.mine.minechat.core.model.chatSelectable] 过滤只剩 CHAT（2026-09-29 拍板）。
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

    // ---- 思考（请求体模板 + 推理强度档位；**按 API 协议各一份**，2026-10-13） ----
    // 三家「思考强度」的 wire 表示互不兼容（OpenAI 顶层 reasoning_effort / Gemini generationConfig.thinkingConfig /
    // Claude thinking.*），故模板、档位表、选中位三者一律按协议分家；三页签各编各的，请求时按当前模型协议取。

    /**
     * 改某协议的思考配置；**只在该份内容与协议默认不同时才落库**（相等 ⇒ 从 Map 摘掉该键 = 存空列）。
     * 这条「等于默认就删键」是**存量助手自动跟随默认演进**的唯一保证（先例 = Provider.baseUrls 的空串口径）；
     * 若改成无条件写回，用户点一下「重置模板」就会把该协议默认冻结进库，日后修默认不再生效。
     */
    private fun updateThinking(type: ProviderType, transform: (ThinkingConfig) -> ThinkingConfig) =
        update { assistant ->
            val updated = transform(assistant.thinking.forType(type))
            val map = assistant.thinking.toMutableMap()
            if (updated == type.defaultThinking()) map.remove(type) else map[type] = updated
            assistant.copy(thinking = map)
        }

    fun onThinkingTemplateChange(type: ProviderType, value: String) =
        updateThinking(type) { it.copy(template = value) }

    /** 重置模板 = 回到**该协议**默认模板（不是 OpenAI 那份，见 [ProviderType.defaultThinking]）。 */
    fun onThinkingTemplateReset(type: ProviderType) =
        updateThinking(type) { it.copy(template = type.defaultThinking().template) }

    fun onThinkingLevelLabelChange(type: ProviderType, index: Int, value: String) =
        updateThinking(type) { it.withLevel(index) { level -> level.copy(label = value) } }

    fun onThinkingLevelValueChange(type: ProviderType, index: Int, value: String) =
        updateThinking(type) { it.withLevel(index) { level -> level.copy(value = value) } }

    /** 添加档位：追加一个空值档（= null）并选中它；[label] 由 UI 传本地化默认名（「档位N」）。 */
    fun onThinkingAddLevel(type: ProviderType, label: String) = updateThinking(type) { cfg ->
        val levels = cfg.levels + ThinkingLevel(label, "")
        cfg.copy(levels = levels, selectedIndex = levels.lastIndex)
    }

    /** 删除档位：仅剩 1 档时不动（UI 层负责 shake 拒绝提示）；删除后修正选中下标（对齐原型 removeItem）。 */
    fun onThinkingDeleteLevel(type: ProviderType, index: Int) = updateThinking(type) { cfg ->
        if (cfg.levels.size <= 1 || index !in cfg.levels.indices) return@updateThinking cfg
        val levels = cfg.levels.filterIndexed { i, _ -> i != index }
        val selected = when {
            cfg.selectedIndex >= levels.size -> levels.lastIndex
            index < cfg.selectedIndex -> cfg.selectedIndex - 1
            else -> cfg.selectedIndex
        }
        cfg.copy(levels = levels, selectedIndex = selected)
    }

    /** 档位重置为**该协议**默认档位表（模板不动）；选中回 0（各协议默认档 = 不发送强度键）。 */
    fun onThinkingLevelsReset(type: ProviderType) = updateThinking(type) {
        it.copy(levels = type.defaultThinking().levels, selectedIndex = 0)
    }

    /** 切换当前档位（滑条拖动会高频回调，同值早退避免重复落库）。 */
    fun onThinkingSelect(type: ProviderType, index: Int) = updateThinking(type) { cfg ->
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