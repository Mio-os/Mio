package com.mine.minechat.feature.skill

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.SkillRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 技能文件编辑页 ViewModel：读全文 → 编辑 → 保存直写（SKILL.md 或任意 ≤1MB 文本资产）
class SkillFileEditViewModel(
    private val repo: SkillRepository,
) : ViewModel() {

    data class UiState(
        val content: String = "",
        val loaded: Boolean = false,
        val saving: Boolean = false,
        val saved: Boolean = false,
        val error: String? = null,
    )

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    fun load(skillName: String, relPath: String) {
        if (_uiState.value.loaded) return
        viewModelScope.launch {
            val text = repo.readText(skillName, relPath)
            _uiState.update {
                if (text == null) {
                    it.copy(loaded = true, error = repo.errorMessage ?: "文件不存在")
                } else {
                    it.copy(content = text, loaded = true)
                }
            }
        }
    }

    fun onContentChange(content: String) =
        _uiState.update { it.copy(content = content, saved = false) }

    fun save(skillName: String, relPath: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(saving = true) }
            val ok = repo.writeText(skillName, relPath, _uiState.value.content)
            _uiState.update {
                it.copy(
                    saving = false,
                    saved = ok,
                    error = if (ok) null else repo.errorMessage ?: "保存失败",
                )
            }
        }
    }
}
