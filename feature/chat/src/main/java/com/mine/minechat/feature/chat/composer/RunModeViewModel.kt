package com.mine.minechat.feature.chat.composer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.FlowRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.RunMode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.chat.withFlowId
import com.mine.minechat.feature.chat.withRunMode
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
 * 执行模式页 VM（#65 M0）：读·写会话 config 的执行模式 + 流程图软引用（[PromptModeViewModel] 同款分流）。
 *
 * - [effectiveConfig] = 生效配置唯一流（会话快照优先；新聊天态回退助手当前值定型一次）；
 * - 写一分流：已建会话 = `updateConfig`（快照上改）；新聊天态 = 折回助手出厂值（`SessionConfig.applyTo`）；
 * - [flows] = 流程图候选（死引用在本页 UI 标红可见，不静默清）；
 * - **D5 铁律**：[select] 只写 [RunMode]，[selectFlow] 只写 flowId——两键互不推导。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RunModeViewModel(
    private val selection: ChatSelection,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    flowRepo: FlowRepository,
) : ViewModel() {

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

    /** 生效配置（注入页四行值源同款：快照优先，助手回退定型一次）。 */
    val effectiveConfig: StateFlow<SessionConfig?> = combine(sessionConfig, currentAssistant) { config, assistant ->
        assistant?.let { config ?: SessionConfig.of(it) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 流程图候选（更新时间倒序）。 */
    val flows: StateFlow<List<FlowGraph>> = flowRepo.flows
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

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

    fun select(mode: RunMode) = writeConfig { it.withRunMode(mode) }

    fun selectFlow(flowId: String) = writeConfig { it.withFlowId(flowId) }

    fun clearFlow() = writeConfig { it.withFlowId("") }
}
