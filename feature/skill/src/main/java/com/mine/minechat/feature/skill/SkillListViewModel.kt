package com.mine.minechat.feature.skill

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.SkillRepository
import com.mine.minechat.core.model.SkillSummary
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
            _uiState.update { it.copy(summaries = result.summaries, loading = false, error = result.errorMessage) }
        }
    }

    fun onCreateClick() = _uiState.update { it.copy(showCreateDialog = true) }

    fun onNameChange(name: String) = _uiState.update { it.copy(createName = name) }

    fun onDescriptionChange(description: String) = _uiState.update { it.copy(createDescription = description) }

    fun onDialogDismiss() = _uiState.update {
        it.copy(showCreateDialog = false, createName = "", createDescription = "", deleteTarget = null)
    }

    // 确认创建：<name>/SKILL.md（frontmatter 模板）；失败回错误文本
    fun onCreateConfirm() {
        val name = _uiState.value.createName.trim()
        val description = _uiState.value.createDescription.trim()
        if (name.isEmpty()) return
        viewModelScope.launch {
            val ok = repo.create(name, description)
            if (ok) {
                _uiState.update {
                    it.copy(showCreateDialog = false, createName = "", createDescription = "", error = null)
                }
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
