package com.mine.minechat.feature.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryWriteResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 记忆文件编辑页 VM（M3-4：路由钉死归属——scope=assistant 时 assistantId 由路由给出，
 * 不再读侧边栏选中〔从哪个助手进来编哪个的记忆〕）：字段直写通道（updateFileFields，
 * if_version=null 免校验覆盖——UI 是唯一写者语境；48KB / 敏感护栏仍在仓库层把关）。
 */
class MemoryFileEditViewModel(
    private val memoryRepo: MemoryRepository,
) : ViewModel() {

    data class UiState(
        val loaded: Boolean = false,
        val scope: String = "global",
        val assistantId: String = "",
        val path: String = "",
        val title: String = "",
        val description: String = "",
        val aliases: String = "",
        val body: String = "",
        val bytes: Int = 0,
        val saving: Boolean = false,
        val error: String? = null,
        val saved: Boolean = false,
    )

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private val saveLock = Mutex()

    /** scope + 路由 assistantId → 域（M3-4 钉死；global 忽略 assistantId）。 */
    private fun fileScope(scope: String, assistantId: String): MemoryScope =
        if (scope == "assistant") MemoryScope.assistant(assistantId) else MemoryScope.global()

    fun load(path: String, scope: String, assistantId: String) {
        if (_uiState.value.loaded) return
        viewModelScope.launch {
            val file = memoryRepo.getFile(fileScope(scope, assistantId), path)
            if (file == null) {
                _uiState.value = UiState(
                    loaded = true, scope = scope, assistantId = assistantId, path = path,
                    error = "记忆文件不存在（可能已被删除）",
                )
                return@launch
            }
            _uiState.value = UiState(
                loaded = true,
                scope = scope,
                assistantId = assistantId,
                path = file.path,
                title = file.title,
                description = file.description,
                aliases = file.aliases.joinToString(", "),
                body = file.body,
                bytes = file.content.toByteArray().size,
            )
        }
    }

    fun onTitleChange(value: String) = update { it.copy(title = value, saved = false) }

    fun onDescriptionChange(value: String) = update { it.copy(description = value, saved = false) }

    fun onAliasesChange(value: String) = update { it.copy(aliases = value, saved = false) }

    fun onBodyChange(value: String) = update { it.copy(body = value, saved = false) }

    fun save() {
        val state = _uiState.value
        if (state.saving || !state.loaded) return
        viewModelScope.launch {
            saveLock.withLock {
                _uiState.value = _uiState.value.copy(saving = true, saved = false, error = null)
                val result = memoryRepo.updateFileFields(
                    scope = fileScope(state.scope, state.assistantId),
                    path = state.path,
                    title = state.title,
                    description = state.description,
                    aliases = state.aliases.split('，', ',').map { it.trim() }.filter { it.isNotEmpty() },
                    body = state.body,
                )
                _uiState.value = when (result) {
                    is MemoryWriteResult.Success -> _uiState.value.copy(
                        saving = false,
                        saved = true,
                        bytes = result.file?.content?.toByteArray()?.size ?: _uiState.value.bytes,
                    )
                    is MemoryWriteResult.Conflict ->
                        _uiState.value.copy(saving = false, error = "版本冲突，请重进本页再改")
                    is MemoryWriteResult.Rejected ->
                        _uiState.value.copy(saving = false, error = result.reason)
                }
            }
        }
    }

    private fun update(transform: (UiState) -> UiState) {
        _uiState.value = transform(_uiState.value)
    }
}
