package com.mine.mio.feature.skill

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.model.SkillSummary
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

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val result = repo.list()
            val unified = runCatching { repo.listUnifiedCatalog() }
                .getOrDefault(emptyList())
                .filterNot { it.source.equals("local", ignoreCase = true) }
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
        val name = _uiState.value.createName.trim()
        if (name.isEmpty()) return
        viewModelScope.launch {
            val ok = repo.create(name)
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
        val target = _uiState.value.deleteTarget ?: return
        viewModelScope.launch {
            repo.delete(target.name)
            _uiState.update { it.copy(deleteTarget = null) }
            refresh()
        }
    }
}
