package com.mine.mio.feature.regex

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.prompt.regex.RegexEngine
import com.mine.mio.core.domain.prompt.regex.StRegexMapper
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.model.RegexScope
import com.mine.mio.core.model.RegexScript
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

// 显示正则脚本列表页 VM：组详情 / 助手级 / 全局库共用；新建先交未落库草稿至详情页，所有写操作受控收容异常。
@OptIn(ExperimentalCoroutinesApi::class)
class RegexViewModel(
    private val regexRepo: RegexRepository,
    private val groupRepo: RegexGroupRepository,
) : ViewModel() {

    private data class Ownership(
        val ownerAssistantId: String? = null,
        val groupId: String? = null,
    )

    private val ownership = MutableStateFlow(Ownership())
    private val groupName = MutableStateFlow("")
    private val _errorMessage = MutableStateFlow<String?>(null)
    private val _events = MutableSharedFlow<AppSnackbarNotice>(extraBufferCapacity = 4)
    val events: SharedFlow<AppSnackbarNotice> = _events.asSharedFlow()

    val uiState: StateFlow<RegexUiState> = combine(
        ownership.flatMapLatest { own ->
            val source = when {
                own.groupId != null -> regexRepo.observeByGroup(own.groupId)
                own.ownerAssistantId != null -> regexRepo.observeByOwner(own.ownerAssistantId)
                else -> regexRepo.globalScripts
            }
            source
                .catch { err ->
                    MineLog.w(TAG, "加载显示正则流失败: ${err.message}", err)
                    emit(emptyList())
                }
                .map { it to levelOf(own) }
        },
        groupName,
        _errorMessage,
    ) { (scripts, level), name, errorMessage ->
        RegexUiState(scripts = scripts, level = level, groupName = name, errorMessage = errorMessage)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RegexUiState(loaded = false))

    fun clearError() {
        _errorMessage.value = null
    }

    private var groupLoadJob: kotlinx.coroutines.Job? = null

    fun load(ownerAssistantId: String?, groupId: String?) {
        groupLoadJob?.cancel()
        ownership.value = Ownership(ownerAssistantId, groupId)
        if (groupId == null) {
            groupName.value = ""
            return
        }
        groupLoadJob = viewModelScope.launch {
            val loadedName = guardedRegexCall(TAG, "load group(id=$groupId)", { e ->
                reportError(formatRegexError(e, "读取正则组信息失败"))
                ""
            }) {
                groupRepo.getById(groupId)?.name.orEmpty()
            }
            if (ownership.value.groupId == groupId) {
                groupName.value = loadedName
            }
        }
    }

    private fun levelOf(own: Ownership) = when {
        own.groupId != null -> RegexLevel.GROUP
        own.ownerAssistantId != null -> RegexLevel.ASSISTANT
        else -> RegexLevel.GLOBAL
    }

    private fun ownerScope() = when (levelOf(ownership.value)) {
        RegexLevel.ASSISTANT -> RegexScope.SCOPED
        RegexLevel.GROUP, RegexLevel.GLOBAL -> RegexScope.GLOBAL
    }

    private fun reportError(message: String) {
        _errorMessage.value = message
        _events.tryEmit(AppSnackbarNotice(message, AppSnackbarType.Error))
    }

    // 新建仅构建未落库草稿（id 空串），不向服务端预写空 findRegex，交由详情页填完合法正则后再落库。
    fun onCreate(name: String, onCreated: (RegexScript) -> Unit = {}) {
        val own = ownership.value
        val draft = RegexScript(
            id = "",
            name = name.trim().ifBlank { DEFAULT_SCRIPT_NAME },
            ownerAssistantId = own.ownerAssistantId,
            groupId = own.groupId,
            scope = ownerScope(),
            findRegex = "",
        )
        _errorMessage.value = null
        onCreated(draft)
    }

    fun onImport(root: JsonElement, fallbackName: String) = viewModelScope.launch {
        val own = ownership.value
        val safeFallback = fallbackName.trim().ifBlank { "导入脚本" }
        val scripts = guardedRegexCall(TAG, "onImport mapMany", { e ->
            reportError(formatRegexError(e, "导入脚本失败：无效的 JSON 文件"))
            emptyList()
        }) {
            StRegexMapper.mapMany(root, safeFallback)
        }
        if (scripts.isEmpty()) {
            if (_errorMessage.value == null) reportError("导入失败：未找到有效的显示正则脚本")
            return@launch
        }
        var imported = 0
        var failed = 0
        var lastError: String? = null
        for (script in scripts) {
            val normalized = script.copy(
                name = script.name.trim().ifBlank { safeFallback },
                ownerAssistantId = own.ownerAssistantId,
                groupId = own.groupId,
                scope = ownerScope(),
            )
            val patternError = RegexEngine.validatePattern(normalized.findRegex)
            if (patternError != null) {
                failed++
                lastError = patternError
                MineLog.w(TAG, "onImport skipped invalid regex: name=${normalized.name}, reason=$patternError")
                continue
            }
            val saved = guardedRegexCall(TAG, "onImport upsert(name=${normalized.name})", { e ->
                lastError = formatRegexError(e, "导入脚本失败")
                false
            }) {
                regexRepo.upsert(normalized)
                true
            }
            if (saved) imported++ else failed++
        }
        if (failed > 0) {
            val msg = if (imported > 0) {
                "已导入 $imported 条脚本，$failed 条失败：${lastError ?: "正则无效"}"
            } else {
                lastError ?: "导入脚本失败"
            }
            reportError(msg)
        } else {
            _errorMessage.value = null
        }
    }

    fun onToggleDisabled(id: String) = viewModelScope.launch {
        val script = uiState.value.scripts.firstOrNull { it.id == id } ?: return@launch
        guardedRegexCall(TAG, "onToggleDisabled(id=$id)", { e ->
            reportError(formatRegexError(e, "更新脚本启用状态失败"))
        }) {
            regexRepo.upsert(script.copy(disabled = !script.disabled))
            _errorMessage.value = null
        }
    }

    fun onDelete(id: String) = viewModelScope.launch {
        guardedRegexCall(TAG, "onDelete(id=$id)", { e ->
            reportError(formatRegexError(e, "删除脚本失败"))
        }) {
            regexRepo.delete(id)
            _errorMessage.value = null
        }
    }

    private companion object {
        const val TAG = "RegexViewModel"
    }
}
