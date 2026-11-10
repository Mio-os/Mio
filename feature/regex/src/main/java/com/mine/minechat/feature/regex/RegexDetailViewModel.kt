package com.mine.minechat.feature.regex

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScope
import com.mine.minechat.core.model.RegexScript
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

// 正则脚本编辑器 VM：scriptId 空串 = 新建；保存与返回统一走 save 落库，新建全空跳过
class RegexDetailViewModel(
    private val regexRepo: RegexRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(RegexDetailUiState())
    val uiState: StateFlow<RegexDetailUiState> = _uiState.asStateFlow()

    private var seeded = false

    // 首帧兜底：列表页快照随路由送入、组合期一次种进（幂等）——转场首帧即终态；
    // load() 到场以库真值接管。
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
            runOnEdit = script.runOnEdit,
            markdownOnly = script.markdownOnly,
            promptOnly = script.promptOnly,
            substituteRegex = script.substituteRegex,
        )
    }

    // 进页加载：先重置再灌草稿
    fun load(scriptId: String, ownerAssistantId: String?) = viewModelScope.launch {
        _uiState.value = RegexDetailUiState(scriptId = scriptId, ownerAssistantId = ownerAssistantId)
        if (scriptId.isBlank()) {
            // 新建模式：空草稿直接就绪
            _uiState.update { it.copy(loaded = true) }
            return@launch
        }
        val script = regexRepo.getById(scriptId)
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
            runOnEdit = script.runOnEdit,
            markdownOnly = script.markdownOnly,
            promptOnly = script.promptOnly,
            substituteRegex = script.substituteRegex,
        )
    }

    fun onNameChange(name: String) = _uiState.update { it.copy(name = name) }
    fun onFindRegexChange(text: String) = _uiState.update { it.copy(findRegex = text) }
    fun onReplaceStringChange(text: String) = _uiState.update { it.copy(replaceString = text) }
    fun onTrimStringsTextChange(text: String) = _uiState.update { it.copy(trimStringsText = text) }
    fun onMinDepthTextChange(text: String) = _uiState.update { it.copy(minDepthText = text) }
    fun onMaxDepthTextChange(text: String) = _uiState.update { it.copy(maxDepthText = text) }
    fun onRunOnEditChange(value: Boolean) = _uiState.update { it.copy(runOnEdit = value) }
    fun onMarkdownOnlyChange(value: Boolean) = _uiState.update { it.copy(markdownOnly = value) }
    fun onPromptOnlyChange(value: Boolean) = _uiState.update { it.copy(promptOnly = value) }
    fun onSubstituteRegexChange(value: Boolean) = _uiState.update { it.copy(substituteRegex = value) }

    // 生效位置 chip 点选：已选移除，未选加入
    fun onTogglePlacement(placement: RegexPlacement) = _uiState.update { s ->
        val next = s.placements.toMutableSet()
        if (!next.remove(placement)) next.add(placement)
        s.copy(placements = next)
    }

    // 保存落库（新建=插入，编辑=按 id 覆盖）；新建且全空则跳过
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
                    runOnEdit = s.runOnEdit,
                    markdownOnly = s.markdownOnly,
                    promptOnly = s.promptOnly,
                    substituteRegex = s.substituteRegex,
                )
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
                    runOnEdit = s.runOnEdit,
                    markdownOnly = s.markdownOnly,
                    promptOnly = s.promptOnly,
                    substituteRegex = s.substituteRegex,
                )
            )
        }
    }

    // 修剪字符串草稿 → 列表：按行拆分、去空白、滤空行
    private fun String.splitLines() = split('\n').map { it.trim() }.filter { it.isNotEmpty() }
}
