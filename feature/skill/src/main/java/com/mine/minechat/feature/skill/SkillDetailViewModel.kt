package com.mine.minechat.feature.skill

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.SkillRepository
import com.mine.minechat.core.model.SkillFileEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 技能详情页 ViewModel：目录级浏览（currentPath 推进/回退）+ 新建文件/文件夹 + 删除条目
class SkillDetailViewModel(
    private val repo: SkillRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SkillDetailUiState())
    val uiState: StateFlow<SkillDetailUiState> = _uiState.asStateFlow()

    fun load(skillName: String) {
        if (_uiState.value.skillName == skillName && !_uiState.value.loading) return
        _uiState.update { it.copy(skillName = skillName, currentPath = "", loading = true) }
        reload()
    }

    // 进入子目录 / 返回上级（relPath 为目标目录相对技能根）
    fun navigate(relPath: String) {
        _uiState.update { it.copy(currentPath = relPath, loading = true) }
        reload()
    }

    fun navigateUp() {
        val current = _uiState.value.currentPath
        if (current.isBlank()) return
        val parent = current.substringBeforeLast('/').let { if (it == current) "" else it }
        navigate(parent)
    }

    fun onCreateClick() = _uiState.update { it.copy(showCreateSheet = true) }

    fun onCreateFileClick() = _uiState.update {
        it.copy(showCreateSheet = false, showCreateDialog = true, createFileKind = true, createName = "")
    }

    fun onCreateFolderClick() = _uiState.update {
        it.copy(showCreateSheet = false, showCreateDialog = true, createFileKind = false, createName = "")
    }

    fun onNameChange(name: String) = _uiState.update { it.copy(createName = name) }

    fun onDialogDismiss() = _uiState.update {
        it.copy(showCreateSheet = false, showCreateDialog = false, createName = "", deleteTarget = null)
    }

    // 确认新建：文件（技能根新建 SKILL.md 预填 frontmatter 模板，其余空文本）/ 文件夹；名字拼进当前目录
    fun onCreateConfirm() {
        val state = _uiState.value
        val name = state.createName.trim()
        if (name.isEmpty()) return
        val relPath = joinRel(state.currentPath, name)
        viewModelScope.launch {
            val ok = if (state.createFileKind) {
                val content = if (state.currentPath.isBlank() && name == SKILL_MD_NAME) {
                    repo.skillMdTemplate(state.skillName)
                } else {
                    ""
                }
                repo.writeText(state.skillName, relPath, content)
            } else {
                repo.createFolder(state.skillName, relPath)
            }
            if (ok) {
                _uiState.update {
                    it.copy(showCreateDialog = false, createName = "", error = null)
                }
                reload()
            } else {
                _uiState.update { it.copy(error = repo.errorMessage ?: "创建失败") }
            }
        }
    }

    fun onDeleteRequest(entry: SkillFileEntry) = _uiState.update { it.copy(deleteTarget = entry) }

    fun onDeleteConfirm() {
        val state = _uiState.value
        val target = state.deleteTarget ?: return
        viewModelScope.launch {
            repo.deleteEntry(state.skillName, target.relPath)
            _uiState.update { it.copy(deleteTarget = null) }
            reload()
        }
    }

    private fun reload() {
        val state = _uiState.value
        viewModelScope.launch {
            val entries = repo.tree(state.skillName, state.currentPath)
            _uiState.update {
                it.copy(entries = entries.orEmpty(), loading = entries != null, error = if (entries == null) "目录不存在或已被删除" else null)
            }
        }
    }

    private fun joinRel(parent: String, child: String): String =
        if (parent.isBlank()) child else "$parent/$child"

    companion object {
        // 技能指令文件的标准名（Agent Skills 开放标准；新建它时预填 frontmatter 模板）
        const val SKILL_MD_NAME = "SKILL.md"
    }
}
