package com.mine.mio.feature.regex

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.prompt.regex.RegexEngine
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScope
import com.mine.mio.core.model.RegexScript
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 显示正则脚本编辑器 VM：scriptId 空串 = 未落库草稿；保存前做名称与正则语法校验，写库异常全受控回显不崩退。
class RegexDetailViewModel(
    private val regexRepo: RegexRepository,
) : ViewModel() {

    private data class LoadKey(
        val scriptId: String,
        val ownerAssistantId: String?,
        val groupId: String?,
        val initialName: String,
    )

    private val _uiState = MutableStateFlow(RegexDetailUiState())
    val uiState: StateFlow<RegexDetailUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<AppSnackbarNotice>(extraBufferCapacity = 4)
    val events: SharedFlow<AppSnackbarNotice> = _events.asSharedFlow()

    private var seeded = false
    private var loadedKey: LoadKey? = null
    private var loadJob: Job? = null

    private fun notify(message: String, type: AppSnackbarType) {
        _events.tryEmit(AppSnackbarNotice(message, type))
    }

    fun seed(script: RegexScript) {
        if (seeded || _uiState.value.loaded || script.id.isBlank()) return
        seeded = true
        _uiState.value = RegexDetailUiState(
            loaded = true,
            exists = true,
            scriptId = script.id,
            ownerAssistantId = script.ownerAssistantId,
            groupId = script.groupId,
            name = script.name,
            findRegex = script.findRegex,
            replaceString = script.replaceString,
            trimStringsText = script.trimStrings.joinToString("\n"),
            placements = script.placement.toSet(),
            minDepthText = script.minDepth?.toString() ?: "",
            maxDepthText = script.maxDepth?.toString() ?: "",
        )
    }

    fun load(
        scriptId: String,
        ownerAssistantId: String?,
        groupId: String? = null,
        initialName: String = "",
    ) {
        val key = LoadKey(scriptId, ownerAssistantId, groupId, initialName)
        val current = _uiState.value
        if (loadedKey == key && current.loaded && (current.isCreateMode || current.exists)) {
            return
        }
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (scriptId.isBlank()) {
                loadedKey = key
                _uiState.value = RegexDetailUiState(
                    loaded = true,
                    exists = false,
                    scriptId = "",
                    ownerAssistantId = ownerAssistantId,
                    groupId = groupId,
                    name = initialName,
                )
                return@launch
            }
            if (current.scriptId != scriptId) {
                _uiState.value = RegexDetailUiState(
                    scriptId = scriptId,
                    ownerAssistantId = ownerAssistantId,
                    groupId = groupId,
                )
            }
            var loadFailed = false
            val script = guardedRegexCall(TAG, "load(scriptId=$scriptId)", { e ->
                loadFailed = true
                val msg = formatRegexError(e, "读取显示正则失败")
                _uiState.update { it.copy(loaded = true, errorMessage = msg) }
                notify(msg, AppSnackbarType.Error)
                null
            }) {
                regexRepo.getById(scriptId)
            }
            if (loadFailed || _uiState.value.scriptId != scriptId) return@launch
            if (script == null) {
                loadedKey = key
                _uiState.update { it.copy(loaded = true, exists = false, errorMessage = null) }
                return@launch
            }
            loadedKey = key
            _uiState.value = RegexDetailUiState(
                loaded = true,
                exists = true,
                scriptId = script.id,
                ownerAssistantId = script.ownerAssistantId,
                groupId = script.groupId,
                name = script.name,
                findRegex = script.findRegex,
                replaceString = script.replaceString,
                trimStringsText = script.trimStrings.joinToString("\n"),
                placements = script.placement.toSet(),
                minDepthText = script.minDepth?.toString() ?: "",
                maxDepthText = script.maxDepth?.toString() ?: "",
            )
        }
    }

    fun onNameChange(name: String) = _uiState.update {
        it.copy(name = name, nameError = null, errorMessage = null)
    }

    fun onFindRegexChange(text: String) = _uiState.update { state ->
        val liveError = if (text.isEmpty()) null else RegexEngine.validatePattern(text)
        state.copy(findRegex = text, findRegexError = liveError, errorMessage = null)
    }

    fun onReplaceStringChange(text: String) = _uiState.update {
        it.copy(replaceString = text, errorMessage = null)
    }

    fun onTrimStringsTextChange(text: String) = _uiState.update {
        it.copy(trimStringsText = text, errorMessage = null)
    }

    fun onMinDepthTextChange(text: String) = _uiState.update {
        it.copy(minDepthText = text, errorMessage = null)
    }

    fun onMaxDepthTextChange(text: String) = _uiState.update {
        it.copy(maxDepthText = text, errorMessage = null)
    }

    fun onTogglePlacement(placement: RegexPlacement) = _uiState.update { s ->
        val next = s.placements.toMutableSet()
        if (!next.remove(placement)) next.add(placement)
        s.copy(placements = next, errorMessage = null)
    }

    // 校验并保存：true = 已落库或无需保存（可安全返回）；false = 校验不通过、保存中或服务端拒收（留在本页呈现报错）。
    suspend fun save(): Boolean {
        val s = _uiState.value
        if (!s.loaded) return true
        if (s.saving) return false
        if (!s.exists && !s.isCreateMode) return true
        if (!s.canSave) return true

        val trimmedName = s.name.trim()
        val nameErr = if (trimmedName.isEmpty()) ERR_REGEX_NAME_REQUIRED else null
        val regexErr = RegexEngine.validatePattern(s.findRegex)
        if (nameErr != null || regexErr != null) {
            _uiState.update { it.copy(nameError = nameErr, findRegexError = regexErr, errorMessage = null) }
            notify(regexErr ?: nameErr!!, AppSnackbarType.Error)
            return false
        }

        _uiState.update { it.copy(saving = true, nameError = null, findRegexError = null, errorMessage = null) }
        return try {
            guardedRegexCall(TAG, "save(scriptId=${s.scriptId})", { e ->
                val msg = formatRegexError(e, "保存显示正则失败")
                val isNameMsg = msg.contains("名称")
                val isRegexMsg = msg.contains("正则") && !isNameMsg
                _uiState.update { cur ->
                    cur.copy(
                        nameError = if (isNameMsg) msg else cur.nameError,
                        findRegexError = if (isRegexMsg) msg else cur.findRegexError,
                        errorMessage = msg,
                    )
                }
                notify(msg, AppSnackbarType.Error)
                false
            }) {
                if (s.isCreateMode) {
                    val newId = UUID.randomUUID().toString()
                    regexRepo.upsert(
                        RegexScript(
                            id = newId,
                            name = trimmedName,
                            ownerAssistantId = s.ownerAssistantId,
                            groupId = s.groupId,
                            scope = if (s.ownerAssistantId != null) RegexScope.SCOPED else RegexScope.GLOBAL,
                            findRegex = s.findRegex,
                            replaceString = s.replaceString,
                            trimStrings = s.trimStringsText.splitLines(),
                            placement = s.placements.sortedBy { it.code },
                            minDepth = s.minDepthText.toIntOrNull(),
                            maxDepth = s.maxDepthText.toIntOrNull(),
                        ),
                    )
                    loadedKey = LoadKey(newId, s.ownerAssistantId, s.groupId, "")
                    _uiState.update { cur ->
                        cur.copy(
                            exists = true,
                            scriptId = newId,
                            name = trimmedName,
                            nameError = null,
                            findRegexError = null,
                            errorMessage = null,
                        )
                    }
                } else {
                    val old = regexRepo.getById(s.scriptId) ?: return@guardedRegexCall true
                    regexRepo.upsert(
                        old.copy(
                            name = trimmedName,
                            findRegex = s.findRegex,
                            replaceString = s.replaceString,
                            trimStrings = s.trimStringsText.splitLines(),
                            placement = s.placements.sortedBy { it.code },
                            minDepth = s.minDepthText.toIntOrNull(),
                            maxDepth = s.maxDepthText.toIntOrNull(),
                        ),
                    )
                    _uiState.update { cur ->
                        cur.copy(
                            name = trimmedName,
                            nameError = null,
                            findRegexError = null,
                            errorMessage = null,
                        )
                    }
                }
                true
            }
        } finally {
            _uiState.update { it.copy(saving = false) }
        }
    }

    private fun String.splitLines() = split('\n').map { it.trim() }.filter { it.isNotEmpty() }

    private companion object {
        const val TAG = "RegexDetailViewModel"
    }
}
