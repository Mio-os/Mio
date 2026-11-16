package com.mine.minechat.feature.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorldBook
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// Tavern 绑定页 VM：助手 1:1:1 绑全局预设 / 世界书 / 正则，选中即换绑（即时 upsert）。
class AssistantTavernBindingViewModel(
    private val assistantRepo: AssistantRepository,
    presetRepo: PresetRepository,
    worldBookRepo: WorldBookRepository,
    regexRepo: RegexRepository,
) : ViewModel() {

    private val _assistant = MutableStateFlow<Assistant?>(null)
    val assistant: StateFlow<Assistant?> = _assistant.asStateFlow()

    // 全局预设候选（仅头，名称展示够用）。
    val presets: StateFlow<List<TavernPreset>> = presetRepo.presets
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 全局世界书候选（owner=null 共享库，仅头）。
    val worldBooks: StateFlow<List<WorldBook>> = worldBookRepo.globalWorldBooks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 全局正则候选（owner=null 且无 preset 的共享库）。
    val regexScripts: StateFlow<List<RegexScript>> = regexRepo.globalScripts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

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
        _assistant.value = updated
        viewModelScope.launch { assistantRepo.upsert(updated) }
    }

    fun onKnowledgeBaseSelect(id: String) = update { it.copy(knowledgeBaseId = id) }
    fun onImageModelSelect(id: String) = update { it.copy(imageModelId = id) }
    fun onWorkspaceSelect(id: String) = update { it.copy(workenvId = id) }

    fun onPresetSelect(presetId: String) = update { it.copy(presetId = presetId) }
    fun onPresetClear() = update { it.copy(presetId = "") }

    // 助手级注入模式：即时 upsert，会话级覆盖另在聊天页。

    fun onWorldBookSelect(bookId: String) = update {
        it.copy(referencedWorldBookIds = listOf(bookId))
    }
    fun onWorldBookClear() = update { it.copy(referencedWorldBookIds = emptyList()) }

    fun onRegexSelect(scriptId: String) = update {
        it.copy(referencedRegexScriptIds = listOf(scriptId))
    }
    fun onRegexClear() = update { it.copy(referencedRegexScriptIds = emptyList()) }
}
