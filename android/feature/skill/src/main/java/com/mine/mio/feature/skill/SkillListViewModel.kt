package com.mine.mio.feature.skill

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.model.SkillSummary
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 技能列表页 ViewModel：扫描刷新制（文件系统即真相，每次操作后重扫）；弹窗态独立持有
class SkillListViewModel(
    private val repo: SkillRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SkillListUiState())
    val uiState: StateFlow<SkillListUiState> = _uiState.asStateFlow()

    private var refreshJob: Job? = null
    private var mutationJob: Job? = null

    init {
        refresh()
    }

    fun refresh() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val result = try {
                repo.list()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "list skills failed", e)
                _uiState.update {
                    it.copy(
                        loading = false,
                        error = formatSkillError(e, "加载技能列表失败"),
                    )
                }
                return@launch
            }
            val unified = try {
                // 仅保留真正属于「技能」域的只读目录（插件附带技能 / MCP 远端技能）；
                // 本地 SKILL.md 已在 summaries 展示，内置工具组（builtin）归属工具页而非技能页。
                repo.listUnifiedCatalog().filter {
                    it.source.equals("plugin", ignoreCase = true) ||
                        it.source.equals("mcp", ignoreCase = true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "list unified skill catalog failed", e)
                emptyList()
            }
            _uiState.update {
                it.copy(
                    summaries = result.summaries,
                    catalog = unified,
                    loading = false,
                    error = result.errorMessage,
                )
            }
        }
    }

    fun onCreateClick() = _uiState.update { it.copy(showCreateDialog = true) }

    fun onNameChange(name: String) = _uiState.update { it.copy(createName = name) }

    fun onDialogDismiss() = _uiState.update {
        it.copy(showCreateDialog = false, createName = "", deleteTarget = null)
    }

    // 确认创建：只建目录（名称即技能名）；SKILL.md 由用户在详情页自建（2026-11-10 用户裁定）
    fun onCreateConfirm() {
        if (mutationJob?.isActive == true) return
        val name = _uiState.value.createName.trim()
        if (name.isEmpty()) return
        mutationJob = viewModelScope.launch {
            val ok = try {
                repo.create(name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "create skill failed: name=$name", e)
                _uiState.update { it.copy(error = formatSkillError(e, "创建失败")) }
                return@launch
            }
            if (ok) {
                _uiState.update { it.copy(showCreateDialog = false, createName = "", error = null) }
                refresh()
            } else {
                _uiState.update { it.copy(error = repo.errorMessage ?: "创建失败") }
            }
        }
    }

    fun onDeleteRequest(summary: SkillSummary) = _uiState.update { it.copy(deleteTarget = summary) }

    fun onDeleteConfirm() {
        if (mutationJob?.isActive == true) return
        val target = _uiState.value.deleteTarget ?: return
        mutationJob = viewModelScope.launch {
            val ok = try {
                repo.delete(target.name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "delete skill failed: name=${target.name}", e)
                _uiState.update {
                    it.copy(
                        deleteTarget = null,
                        error = formatSkillError(e, "删除失败"),
                    )
                }
                return@launch
            }
            if (ok) {
                _uiState.update { it.copy(deleteTarget = null, error = null) }
                refresh()
            } else {
                _uiState.update {
                    it.copy(
                        deleteTarget = null,
                        error = repo.errorMessage ?: "删除失败",
                    )
                }
            }
        }
    }

    private companion object {
        const val TAG = "SkillListViewModel"
    }
}

internal fun formatSkillError(error: Throwable, fallback: String): String {
    val detail = error.message?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
    return detail.ifEmpty { fallback }
}
