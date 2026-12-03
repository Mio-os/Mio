package com.mine.mio.feature.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.toggleGroupBinding
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 助手绑定页 VM：预设 / 显示正则组 / 资源绑定。
class AssistantTavernBindingViewModel(
    private val assistantRepo: AssistantRepository,
    presetRepo: PresetRepository,
    regexRepo: RegexGroupRepository,
) : ViewModel() {

    private val _assistant = MutableStateFlow<Assistant?>(null)
    val assistant: StateFlow<Assistant?> = _assistant.asStateFlow()
    private val assistantId = _assistant.map { it?.id }.distinctUntilChanged()

    val presets: StateFlow<List<TavernPreset>> = presetRepo.presets
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val regexScripts: StateFlow<List<RegexGroup>> = combine(regexRepo.groupsWithCount, assistantId) { groups, id ->
        groups.filter { it.ownerAssistantId == null || it.ownerAssistantId == id }
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun load(assistantId: String) {
        viewModelScope.launch {
            _assistant.value = assistantRepo.getById(assistantId)
        }
    }

    fun seed(assistant: Assistant) {
        if (_assistant.value != null) return
        _assistant.value = assistant
    }

    private fun update(transform: (Assistant) -> Assistant) {
        val current = _assistant.value ?: return
        val updated = transform(current)
        _assistant.value = updated
        viewModelScope.launch {
            assistantRepo.updateAssistantConfig(current.id) { config ->
                val base = com.mine.mio.core.model.SessionConfig.applyTo(config, current)
                com.mine.mio.core.model.SessionConfig.of(transform(base))
            }
        }
    }

    fun onKnowledgeBaseSelect(id: String) = update { it.copy(knowledgeBaseId = id) }
    fun onAdvancedImageSelect(id: String) = update { it.copy(advancedImageProfileId = id) }
    fun onVideoSelect(id: String) = update { it.copy(videoProfileId = id) }
    fun onImageModelSelect(id: String) = update { it.copy(imageModelId = id) }
    fun onWorkspaceSelect(id: String) = update { it.copy(workenvId = id) }
    fun onCompressModelSelect(id: String) = update { it.copy(compressModelId = id) }

    fun onPresetSelect(presetId: String) = update { it.copy(presetId = presetId) }
    fun onPresetClear() = update { it.copy(presetId = "") }

    fun onRegexSelect(scriptId: String) = update {
        it.copy(regexGroupIds = it.regexGroupIds.toggleGroupBinding(scriptId, keepLast = true))
    }
    fun onRegexClear() = update { it.copy(regexGroupIds = emptyList()) }
}
