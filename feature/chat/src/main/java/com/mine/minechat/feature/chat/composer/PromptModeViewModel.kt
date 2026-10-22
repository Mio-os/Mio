package com.mine.minechat.feature.chat.composer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.prompt.pipeline.PromptRouteResolver
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 提示词注入模式 sheet VM（#47 快照制）：读/写**会话 config**，配置面板值源与 sheet 共用本实例。
 *
 * - [effectiveConfig] = 生效配置唯一流（`PromptRouteResolver.effectiveConfig`：会话快照优先；
 *   新聊天未落库 / 哨兵 ⇒ 助手当前值定型回退一次）——ConfigSection 四块值与 sheet「当前生效」全读它；
 * - [select] 写模式键 / [selectPreset] 写绑定键（A3 会话级换预设）：**分流写**——已建会话 =
 *   `updateConfig`（快照上改）；新聊天态（无行）= 直写助手（出厂值，首落库定型带上）；
 * - [presets] = 预设头候选（「本会话预设」选择用）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PromptModeViewModel(
    private val selection: ChatSelection,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    presetRepo: PresetRepository,
) : ViewModel() {

    /** 当前会话的 config 快照（null = 新聊天未落库态）。 */
    private val sessionConfig: StateFlow<SessionConfig?> = selection.selectedSessionId
        .flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(null)
            else sessionRepo.observeById(sid).map { it?.config }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val currentAssistant: StateFlow<com.mine.minechat.core.model.Assistant?> =
        combine(selection.currentAssistantId, assistantRepo.assistants) { id, list ->
            list.firstOrNull { it.id == id }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 生效配置（面板四块值源 + sheet 显示）：快照优先，哨兵回退助手当前值。 */
    val effectiveConfig: StateFlow<SessionConfig?> = combine(sessionConfig, currentAssistant) { config, assistant ->
        assistant?.let { PromptRouteResolver.effectiveConfig(config, it) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 预设头候选（仅头；「本会话预设」选择列表）。 */
    val presets: StateFlow<List<TavernPreset>> = presetRepo.presets
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 写注入模式键：已建会话 = updateConfig（快照上改）；新聊天态 = 直写助手出厂值（D5 分流写）。 */
    fun select(mode: PromptMode) {
        val sid = selection.selectedSessionId.value
        if (sid.isNullOrBlank()) {
            viewModelScope.launch {
                val a = assistantRepo.getById(selection.currentAssistantId.value) ?: return@launch
                if (a.promptMode != mode) assistantRepo.upsert(a.copy(promptMode = mode))
            }
        } else {
            viewModelScope.launch {
                sessionRepo.updateConfig(sid) { c -> (c ?: SessionConfig()).copy(promptMode = mode) }
            }
        }
    }

    /** 写本会话预设绑定（A3；SIMPLE 下同样可保存——D5「绑定可存不消费」）。 */
    fun selectPreset(presetId: String) {
        val sid = selection.selectedSessionId.value ?: return
        viewModelScope.launch {
            sessionRepo.updateConfig(sid) { c -> (c ?: SessionConfig()).copy(presetId = presetId) }
        }
    }
}
