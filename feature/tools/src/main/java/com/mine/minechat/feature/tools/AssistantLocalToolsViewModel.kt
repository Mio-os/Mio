package com.mine.minechat.feature.tools

import androidx.lifecycle.ViewModel
import com.mine.minechat.core.domain.tool.withToolGroup
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 助手·本地工具开关 VM：即时改 Assistant.localTools 并 upsert（无保存按钮）。
class AssistantLocalToolsViewModel(
    private val assistantRepo: AssistantRepository,
) : ViewModel() {

    private val _assistant = MutableStateFlow<Assistant?>(null)

    // 助手行本体（出厂值）
    val assistant: StateFlow<Assistant?> = _assistant.asStateFlow()

    // 数据面 = 出厂合成（SessionConfig.of(assistant)）；写回仍是助手行（只影响新会话）。
    val config: StateFlow<SessionConfig?> = _assistant
        .map { it?.let(SessionConfig::of) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun load(assistantId: String) {
        viewModelScope.launch {
            _assistant.value = assistantRepo.getById(assistantId)
        }
    }

    fun onToggleTool(toolId: String, enabled: Boolean) {
        val current = _assistant.value ?: return
        val updated = current.copy(localTools = current.localTools.withToolGroup(toolId, enabled))
        _assistant.value = updated
        viewModelScope.launch { assistantRepo.upsert(updated) }
    }
}
