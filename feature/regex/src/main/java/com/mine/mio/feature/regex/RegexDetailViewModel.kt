package com.mine.mio.feature.regex

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScope
import com.mine.mio.core.model.RegexScript
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 显示正则脚本编辑器 VM：scriptId 空串 = 新建；保存与返回统一走 save 落库。
class RegexDetailViewModel(
    private val regexRepo: RegexRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(RegexDetailUiState())
    val uiState: StateFlow<RegexDetailUiState> = _uiState.asStateFlow()

    private var seeded = false

    fun seed(script: RegexScript) {
        if (seeded || _uiState.value.loaded) return
        seeded = true
        _uiState.value = RegexDetailUiState(
            loaded = true,
            exists = true,
            scriptId = script.id,
            ownerAssistantId = script.ownerAssistantId,
            name = script.name,
            findRegex = script.findRegex,
            replaceString = script.replaceString,
            trimStringsText = script.trimStrings.joinToString("\n"),
            placements = script.placement.toSet(),
            minDepthText = script.minDepth?.toString() ?: "",
            maxDepthText = script.maxDepth?.toString() ?: "",
        )
    }

    fun load(scriptId: String, ownerAssistantId: String?) = viewModelScope.launch {
        _uiState.value = RegexDetailUiState(scriptId = scriptId, ownerAssistantId = ownerAssistantId)
        if (scriptId.isBlank()) {
            _uiState.update { it.copy(loaded = true) }
            return@launch
        }
        val script = runCatching { regexRepo.getById(scriptId) }.getOrNull()
        if (script == null) {
            _uiState.update { it.copy(loaded = true) }
            return@launch
        }
        _uiState.value = RegexDetailUiState(
            loaded = true,
            exists = true,
            scriptId = script.id,
            ownerAssistantId = script.ownerAssistantId,
            name = script.name,
            findRegex = script.findRegex,
            replaceString = script.replaceString,
            trimStringsText = script.trimStrings.joinToString("\n"),
            placements = script.placement.toSet(),
            minDepthText = script.minDepth?.toString() ?: "",
            maxDepthText = script.maxDepth?.toString() ?: "",
        )
    }

    fun onNameChange(name: String) = _uiState.update { it.copy(name = name) }
    fun onFindRegexChange(text: String) = _uiState.update { it.copy(findRegex = text) }
    fun onReplaceStringChange(text: String) = _uiState.update { it.copy(replaceString = text) }
    fun onTrimStringsTextChange(text: String) = _uiState.update { it.copy(trimStringsText = text) }
    fun onMinDepthTextChange(text: String) = _uiState.update { it.copy(minDepthText = text) }
    fun onMaxDepthTextChange(text: String) = _uiState.update { it.copy(maxDepthText = text) }

    fun onTogglePlacement(placement: RegexPlacement) = _uiState.update { s ->
        val next = s.placements.toMutableSet()
        if (!next.remove(placement)) next.add(placement)
        s.copy(placements = next)
    }

    suspend fun save() {
        val s = _uiState.value
        if (!s.loaded || !s.canSave) return
        if (s.isCreateMode) {
            regexRepo.upsert(
                RegexScript(
                    id = UUID.randomUUID().toString(),
                    name = s.name.trim(),
                    ownerAssistantId = s.ownerAssistantId,
                    scope = if (s.ownerAssistantId != null) RegexScope.SCOPED else RegexScope.GLOBAL,
                    findRegex = s.findRegex,
                    replaceString = s.replaceString,
                    trimStrings = s.trimStringsText.splitLines(),
                    placement = s.placements.sortedBy { it.code },
                    minDepth = s.minDepthText.toIntOrNull(),
                    maxDepth = s.maxDepthText.toIntOrNull(),
                ),
            )
        } else {
            val old = regexRepo.getById(s.scriptId) ?: return
            regexRepo.upsert(
                old.copy(
                    name = s.name.trim(),
                    findRegex = s.findRegex,
                    replaceString = s.replaceString,
                    trimStrings = s.trimStringsText.splitLines(),
                    placement = s.placements.sortedBy { it.code },
                    minDepth = s.minDepthText.toIntOrNull(),
                    maxDepth = s.maxDepthText.toIntOrNull(),
                ),
            )
        }
    }

    private fun String.splitLines() = split('\n').map { it.trim() }.filter { it.isNotEmpty() }
}
