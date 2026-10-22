package com.mine.minechat.feature.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryWriteResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 记忆文件编辑页 VM：路由钉死归属（scope=assistant 时 assistantId 由路由给出），
 * 四元组定位 = 级 + 栏 + 名。字段直写通道（updateFileFields，if_version=null 免校验覆盖——
 * UI 是唯一写者语境；48KB / 敏感护栏仍在仓库层把关）。标题即文件名——改名 = 重命名文件
 * （仓库层锁内写新删旧，目标名已占返回可读错误）；[UiState.key] = 加载时的定位锚，重命名不漂移。
 */
class MemoryFileEditViewModel(
    private val memoryRepo: MemoryRepository,
) : ViewModel() {

    data class UiState(
        val loaded: Boolean = false,
        val scope: String = "global",
        val assistantId: String = "",
        val sessionId: String = "",
        val category: MemoryCategory = MemoryCategory.COMPREHENSIVE,
        /** 定位锚 = 加载时的文件名（改名后保存仍指向它）。 */
        val key: String = "",
        val name: String = "",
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

    /** scope + 路由 assistantId/sessionId → 域（钉死；global 两 id 均忽略；#55 加 session 域）。 */
    private fun fileScope(scope: String, assistantId: String, sessionId: String): MemoryScope = when (scope) {
        "assistant" -> MemoryScope.assistant(assistantId)
        "session" -> MemoryScope.session(sessionId)
        else -> MemoryScope.global()
    }

    fun load(name: String, category: String, scope: String, assistantId: String, sessionId: String = "") {
        if (_uiState.value.loaded) return
        viewModelScope.launch {
            val fileCategory = categoryOf(category)
            val file = memoryRepo.getFile(fileScope(scope, assistantId, sessionId), fileCategory, name)
            if (file == null) {
                _uiState.value = UiState(
                    loaded = true, scope = scope, assistantId = assistantId, sessionId = sessionId,
                    category = fileCategory, key = name, name = name,
                    error = "记忆文件不存在（可能已被删除）",
                )
                return@launch
            }
            _uiState.value = UiState(
                loaded = true,
                scope = scope,
                assistantId = assistantId,
                sessionId = sessionId,
                category = file.category,
                key = file.name,
                name = file.name,
                description = file.description,
                aliases = file.aliases.joinToString(", "),
                body = file.body,
                bytes = file.content.toByteArray().size,
            )
        }
    }

    fun onNameChange(value: String) = update { it.copy(name = value, saved = false) }

    fun onDescriptionChange(value: String) = update { it.copy(description = value, saved = false) }

    fun onAliasesChange(value: String) = update { it.copy(aliases = value, saved = false) }

    fun onBodyChange(value: String) = update { it.copy(body = value, saved = false) }

    fun save() {
        val state = _uiState.value
        if (state.saving || !state.loaded) return
        viewModelScope.launch {
            saveLock.withLock {
                _uiState.value = _uiState.value.copy(saving = true, saved = false, error = null)
                val state = _uiState.value
                val result = memoryRepo.updateFileFields(
                    scope = fileScope(state.scope, state.assistantId, state.sessionId),
                    category = state.category,
                    name = state.key,
                    newName = state.name,
                    description = state.description,
                    aliases = state.aliases.split('，', ',').map { it.trim() }.filter { it.isNotEmpty() },
                    body = state.body,
                )
                _uiState.value = when (result) {
                    is MemoryWriteResult.Success -> _uiState.value.copy(
                        saving = false,
                        saved = true,
                        key = state.name,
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

    private fun categoryOf(category: String): MemoryCategory =
        if (category.equals("profile", ignoreCase = true)) MemoryCategory.PROFILE else MemoryCategory.COMPREHENSIVE

    private fun update(transform: (UiState) -> UiState) {
        _uiState.value = transform(_uiState.value)
    }
}
