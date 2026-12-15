package com.mine.mio.feature.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.MemoryWriteResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// 记忆文件编辑页 VM：scope/workspaceId 由路由钉死，四元组定位 = 级 + 栏 + 名。
// 字段直写免校验覆盖（护栏在仓库层）；改名 = 重命名文件，key = 加载时的定位锚。
// 常驻开关（2026-11-10 自列表行移入）：开关即写库（单列 UPDATE），不随保存走。
class MemoryFileEditViewModel(
    private val memoryRepo: MemoryRepository,
) : ViewModel() {

    data class UiState(
        val loaded: Boolean = false,
        val scope: String = "global",
        val workspaceId: String = "",
        val category: MemoryCategory = MemoryCategory.COMPREHENSIVE,
        // 定位锚 = 加载时的文件名（改名后保存仍指向它）
        val key: String = "",
        val name: String = "",
        val description: String = "",
        val aliases: String = "",
        val body: String = "",
        val bytes: Int = 0,
        val pinned: Boolean = false,
        val saving: Boolean = false,
        val error: String? = null,
        val saved: Boolean = false,
    )

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private val saveLock = Mutex()
    private var seeded = false

    // 首帧兜底：列表页快照随路由送入、组合期一次种进（对齐工具页 2026-11-06 手法）——
    // 转场首帧即终态，不再「空输入框滑入 → 数据帧弹满」；load() 到场以库真值接管。
    // loaded 保持 false：装载前保存仍被 !loaded 拦死，种入值只作首帧渲染不做权威。
    fun seed(file: MemoryFile) {
        if (seeded || _uiState.value.loaded) return
        seeded = true
        _uiState.value = _uiState.value.copy(
            key = file.name,
            name = file.name,
            description = file.description,
            aliases = file.aliases.joinToString(", "),
            body = file.body,
            bytes = file.content.toByteArray().size,
            pinned = file.pinned,
        )
    }

    // scope + 路由 workspaceId → 域（global 忽略 id）
    private fun fileScope(scope: String, workspaceId: String): MemoryScope = when (scope) {
        "workspace" -> MemoryScope.workspace(workspaceId)
        else -> MemoryScope.global()
    }

    fun load(name: String, category: String, scope: String, workspaceId: String) {
        if (_uiState.value.loaded) return
        viewModelScope.launch {
            val fileCategory = categoryOf(category)
            val file = runCatching {
                memoryRepo.getFile(fileScope(scope, workspaceId), fileCategory, name)
            }.getOrNull()
            if (file == null) {
                _uiState.value = UiState(
                    loaded = true, scope = scope, workspaceId = workspaceId,
                    category = fileCategory, key = name, name = name,
                    error = "记忆文件不存在（可能已被删除）",
                )
                return@launch
            }
            _uiState.value = UiState(
                loaded = true,
                scope = scope,
                workspaceId = workspaceId,
                category = file.category,
                key = file.name,
                name = file.name,
                description = file.description,
                aliases = file.aliases.joinToString(", "),
                body = file.body,
                bytes = file.content.toByteArray().size,
                pinned = file.pinned,
            )
        }
    }

    fun onNameChange(value: String) = update { it.copy(name = value, saved = false) }

    fun onDescriptionChange(value: String) = update { it.copy(description = value, saved = false) }

    fun onAliasesChange(value: String) = update { it.copy(aliases = value, saved = false) }

    fun onBodyChange(value: String) = update { it.copy(body = value, saved = false) }

    // 常驻开关：即写库（单列 UPDATE，不随保存走、不进 saved 语义）；名走定位锚——改名未保存仍拨库里的原名
    fun onPinnedChange(pinned: Boolean) {
        val state = _uiState.value
        if (!state.loaded) return
        update { it.copy(pinned = pinned) }
        viewModelScope.launch {
            memoryRepo.setPinned(
                fileScope(state.scope, state.workspaceId),
                state.category,
                state.key,
                pinned,
            )
        }
    }

    fun save() {
        val state = _uiState.value
        if (state.saving || !state.loaded) return
        viewModelScope.launch {
            saveLock.withLock {
                _uiState.value = _uiState.value.copy(saving = true, saved = false, error = null)
                val state = _uiState.value
                val result = runCatching {
                    memoryRepo.updateFileFields(
                        scope = fileScope(state.scope, state.workspaceId),
                        category = state.category,
                        name = state.key,
                        newName = state.name,
                        description = state.description,
                        aliases = state.aliases.split('，', ',').map { it.trim() }.filter { it.isNotEmpty() },
                        body = state.body,
                    )
                }.getOrElse { err ->
                    _uiState.value = _uiState.value.copy(
                        saving = false,
                        error = err.message ?: "保存失败，请重试",
                    )
                    return@withLock
                }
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
