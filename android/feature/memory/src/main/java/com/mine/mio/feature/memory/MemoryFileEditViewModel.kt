package com.mine.mio.feature.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.MemoryWriteResult
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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
    private var loading = false
    private var editRevision = 0L
    private var pinRevision = 0L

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
        if (_uiState.value.loaded || loading) return
        loading = true
        viewModelScope.launch {
            try {
                val fileCategory = categoryOf(category)
                val file = try {
                    memoryRepo.getFile(fileScope(scope, workspaceId), fileCategory, name)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "加载记忆文件失败: $scope/$workspaceId/$fileCategory/$name", e)
                    val detail = e.message?.trim().orEmpty()
                    val errorMsg = if (detail.isEmpty()) "加载失败，请重试" else "加载失败：$detail"
                    _uiState.update { current ->
                        current.copy(
                            loaded = false,
                            scope = scope,
                            workspaceId = workspaceId,
                            category = fileCategory,
                            key = current.key.ifBlank { name },
                            name = current.name.ifBlank { name },
                            error = errorMsg,
                        )
                    }
                    return@launch
                }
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
            } finally {
                loading = false
            }
        }
    }

    fun onNameChange(value: String) = edit { it.copy(name = value, saved = false) }

    fun onDescriptionChange(value: String) = edit { it.copy(description = value, saved = false) }

    fun onAliasesChange(value: String) = edit { it.copy(aliases = value, saved = false) }

    fun onBodyChange(value: String) = edit { it.copy(body = value, saved = false) }

    // 常驻开关：即写库（单列 UPDATE，不随保存走、不进 saved 语义）；名走定位锚——改名未保存仍拨库里的原名
    fun onPinnedChange(pinned: Boolean) {
        val state = _uiState.value
        if (!state.loaded) return
        val previousPinned = state.pinned
        val reqRevision = ++pinRevision
        update { it.copy(pinned = pinned, error = null) }
        viewModelScope.launch {
            try {
                memoryRepo.setPinned(
                    fileScope(state.scope, state.workspaceId),
                    state.category,
                    state.key,
                    pinned,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "切换记忆常驻状态失败: ${state.key}", e)
                update { current ->
                    current.copy(
                        pinned = if (pinRevision == reqRevision) previousPinned else current.pinned,
                        error = e.message?.trim()?.takeIf { it.isNotEmpty() } ?: "切换常驻失败，请重试",
                    )
                }
            }
        }
    }

    fun save() {
        while (true) {
            val current = _uiState.value
            if (current.saving || !current.loaded) return
            if (_uiState.compareAndSet(current, current.copy(saving = true, saved = false, error = null))) break
        }
        viewModelScope.launch {
            try {
                saveLock.withLock {
                    val snapshotRevision = editRevision
                    val snapshot = _uiState.value
                    val result = try {
                        memoryRepo.updateFileFields(
                            scope = fileScope(snapshot.scope, snapshot.workspaceId),
                            category = snapshot.category,
                            name = snapshot.key,
                            newName = snapshot.name,
                            description = snapshot.description,
                            aliases = snapshot.aliases.split('，', ',').map { it.trim() }.filter { it.isNotEmpty() },
                            body = snapshot.body,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        MineLog.w(TAG, "保存记忆文件失败: ${snapshot.key}", e)
                        _uiState.update {
                            it.copy(
                                saving = false,
                                error = e.message?.trim()?.takeIf { msg -> msg.isNotEmpty() } ?: "保存失败，请重试",
                            )
                        }
                        return@withLock
                    }
                    val unchangedDuringSave = editRevision == snapshotRevision
                    _uiState.update { latest ->
                        when (result) {
                            is MemoryWriteResult.Success -> latest.copy(
                                saving = false,
                                saved = unchangedDuringSave,
                                key = snapshot.name,
                                bytes = result.file?.content?.toByteArray()?.size ?: latest.bytes,
                            )
                            is MemoryWriteResult.Conflict ->
                                latest.copy(saving = false, error = "版本冲突，请重进本页再改")
                            is MemoryWriteResult.Rejected ->
                                latest.copy(saving = false, error = result.reason)
                        }
                    }
                }
            } finally {
                _uiState.update { state -> if (state.saving) state.copy(saving = false) else state }
            }
        }
    }

    private fun categoryOf(category: String): MemoryCategory =
        if (category.equals("profile", ignoreCase = true)) MemoryCategory.PROFILE else MemoryCategory.COMPREHENSIVE

    private fun edit(transform: (UiState) -> UiState) {
        editRevision++
        update(transform)
    }

    private fun update(transform: (UiState) -> UiState) {
        _uiState.update(transform)
    }

    private companion object {
        const val TAG = "MemoryFileEditVM"
    }
}
