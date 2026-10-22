package com.mine.minechat.feature.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorldBook
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Tavern 绑定页 VM：一个助手绑一个全局预设 + 挂一个全局世界书 + 挂一个全局正则（1:1:1）。
 * 选中即换绑（update 立即 upsert，无保存按钮，与 [AssistantEditViewModel] 同款单向流）；
 * 三个候选列表只收全局库（预设天然全局；世界书 / 正则仅 owner=null 的共享库）。
 * 落库映射：presetId 直存；世界书 / 正则写连接表引用列表（单元素 = 1:1，清除 = 空列表）。
 */
class AssistantTavernBindingViewModel(
    private val assistantRepo: AssistantRepository,
    presetRepo: PresetRepository,
    worldBookRepo: WorldBookRepository,
    regexRepo: RegexRepository,
) : ViewModel() {

    private val _assistant = MutableStateFlow<Assistant?>(null)
    val assistant: StateFlow<Assistant?> = _assistant.asStateFlow()

    /** 全局预设候选（仅头，名称展示够用）。 */
    val presets: StateFlow<List<TavernPreset>> = presetRepo.presets
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 全局世界书候选（owner=null 共享库，仅头）。 */
    val worldBooks: StateFlow<List<WorldBook>> = worldBookRepo.globalWorldBooks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 全局正则候选（owner=null 且无 preset 的共享库）。 */
    val regexScripts: StateFlow<List<RegexScript>> = regexRepo.globalScripts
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

    fun onPresetSelect(presetId: String) = update { it.copy(presetId = presetId) }
    fun onPresetClear() = update { it.copy(presetId = "") }

    /** 助手级注入模式（B5，路线唯一权威 → st-boundary.md §1 第 5 条）：即时 upsert，会话级覆盖另在聊天页。 */
    fun onPromptModeSelect(mode: PromptMode) = update { it.copy(promptMode = mode) }

    fun onWorldBookSelect(bookId: String) = update {
        it.copy(referencedWorldBookIds = listOf(bookId))
    }
    fun onWorldBookClear() = update { it.copy(referencedWorldBookIds = emptyList()) }

    fun onRegexSelect(scriptId: String) = update {
        it.copy(referencedRegexScriptIds = listOf(scriptId))
    }
    fun onRegexClear() = update { it.copy(referencedRegexScriptIds = emptyList()) }
}
