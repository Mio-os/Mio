package com.mine.mio.feature.skill

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.model.SkillFileEntry
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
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
    private var directoryRead: Job? = null

    fun load(skillName: String) {
        if (_uiState.value.skillName == skillName) return
        _uiState.value = SkillDetailUiState(skillName = skillName)
        reload()
    }

    // relPath 为目标目录相对技能根；读完目标目录后再同帧更新 currentPath + entries，避免切目录动画闪空态。
    fun navigate(relPath: String) {
        loadDirectory(relPath)
    }

    fun onBreadcrumbClick(index: Int) {
        val path = _uiState.value.breadcrumb.take(index + 1).joinToString("/")
        navigate(path)
    }

    fun onDialogDismiss() = _uiState.update { it.copy(deleteTarget = null) }

    // 新建条目（「+」直开公共 NewEntryDialog）：isDirectory = 文件夹 / 文件（技能根新建
    // SKILL.md 预填 frontmatter 模板，其余空文本）；名字拼进当前目录；失败 = 可读错误文本。
    fun onCreateEntry(name: String, isDirectory: Boolean) {
        val safe = name.trim()
        if (safe.isEmpty()) return
        val state = _uiState.value
        val relPath = joinRel(state.currentPath, safe)
        viewModelScope.launch {
            val ok = try {
                if (isDirectory) {
                    repo.createFolder(state.skillName, relPath)
                } else {
                    val content = if (state.currentPath.isBlank() && safe == SKILL_MD_NAME) {
                        repo.skillMdTemplate(state.skillName)
                    } else {
                        ""
                    }
                    repo.writeText(state.skillName, relPath, content)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "create skill entry failed: skill=${state.skillName} path=$relPath", e)
                _uiState.update { it.copy(error = formatSkillError(e, "创建失败")) }
                return@launch
            }
            if (ok) {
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
            val ok = try {
                repo.deleteEntry(state.skillName, target.relPath)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "delete skill entry failed: skill=${state.skillName} path=${target.relPath}", e)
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
                reload()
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

    private fun reload() = loadDirectory(_uiState.value.currentPath)

    private fun loadDirectory(targetPath: String) {
        directoryRead?.cancel()
        val skillName = _uiState.value.skillName
        directoryRead = viewModelScope.launch {
            var error: String? = null
            val entries = try {
                repo.tree(skillName, targetPath)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "load skill directory failed: skill=$skillName path=$targetPath", e)
                error = formatSkillError(e, "目录读取失败")
                null
            }
            val finalError = error ?: if (entries == null) {
                repo.errorMessage ?: "目录不存在或已被删除"
            } else {
                null
            }
            _uiState.update {
                it.copy(
                    currentPath = targetPath,
                    entries = entries.orEmpty(),
                    loading = false,
                    error = finalError,
                )
            }
        }
    }

    private fun joinRel(parent: String, child: String): String =
        if (parent.isBlank()) child else "$parent/$child"

    companion object {
        private const val TAG = "SkillDetailViewModel"

        // 技能指令文件的标准名（Agent Skills 开放标准；新建它时预填 frontmatter 模板）
        const val SKILL_MD_NAME = "SKILL.md"
    }
}
