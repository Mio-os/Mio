package com.mine.minechat.feature.chat.composer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.prompt.pipeline.PromptRouteResolver
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorldBook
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
 * 注入页 VM（配置弹窗「绑定」块 → 注入详情页；2026-10-26 重构为「跟助手绑定页同构」）：
 * 读/写**会话 config** 的绑定四件 + 注入模式。
 *
 * - [effectiveConfig] = 生效配置唯一流（会话快照优先；新聊天未落库 / 哨兵 ⇒ 助手当前值定型回退一次）；
 * - 写一律**分流**：已建会话 = `updateConfig`（快照上改）；新聊天态 = 折回助手出厂值（`SessionConfig.applyTo`）；
 * - 候选三清单（预设 / 世界书 / 正则）与助手绑定页同源（全局库）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PromptModeViewModel(
    private val selection: ChatSelection,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    presetRepo: PresetRepository,
    worldBookRepo: WorldBookRepository,
    regexRepo: RegexRepository,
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

    /** 生效配置（注入页四行值源）：快照优先，哨兵回退助手当前值。 */
    val effectiveConfig: StateFlow<SessionConfig?> = combine(sessionConfig, currentAssistant) { config, assistant ->
        assistant?.let { PromptRouteResolver.effectiveConfig(config, it) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 预设头候选。 */
    val presets: StateFlow<List<TavernPreset>> = presetRepo.presets
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 世界书候选（全局库，与助手绑定页同源）。 */
    val worldBooks: StateFlow<List<WorldBook>> = worldBookRepo.globalWorldBooks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 正则候选（全局库，与助手绑定页同源）。 */
    val regexScripts: StateFlow<List<RegexScript>> = regexRepo.globalScripts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 写配置：已建会话 = 快照；新聊天态 = 折回助手出厂值（`applyTo` 只覆盖配置键，不碰身份/内容）。 */
    private fun writeConfig(transform: (SessionConfig) -> SessionConfig) {
        val sid = selection.selectedSessionId.value
        if (sid.isNullOrBlank()) {
            viewModelScope.launch {
                val a = assistantRepo.getById(selection.currentAssistantId.value) ?: return@launch
                assistantRepo.upsert(SessionConfig.applyTo(transform(SessionConfig.of(a)), a))
            }
        } else {
            viewModelScope.launch {
                sessionRepo.updateConfig(sid) { c -> transform(c ?: SessionConfig()) }
            }
        }
    }

    /** 注入模式（总闸）：SIMPLE = 简单路线；PRESET = 预设路线全开。 */
    fun select(mode: PromptMode) = writeConfig { it.copy(promptMode = mode) }

    fun selectPreset(presetId: String) = writeConfig { it.copy(presetId = presetId) }

    fun selectWorldBook(bookId: String) = writeConfig {
        it.copy(referencedWorldBookIds = listOf(bookId), worldBookEnabled = true)
    }

    fun clearWorldBook() = writeConfig { it.copy(referencedWorldBookIds = emptyList()) }

    fun selectRegex(scriptId: String) = writeConfig {
        it.copy(referencedRegexScriptIds = listOf(scriptId), regexEnabled = true)
    }

    fun clearRegex() = writeConfig { it.copy(referencedRegexScriptIds = emptyList()) }
}
