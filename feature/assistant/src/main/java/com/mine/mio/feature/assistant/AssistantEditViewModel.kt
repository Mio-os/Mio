package com.mine.mio.feature.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.model.Assistant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

// 助手角色卡字段编辑 VM（角色卡 / 备用开场白子页共用）：setter 即改即落库，无保存按钮。
class AssistantEditViewModel(
    private val assistantRepo: AssistantRepository,
) : ViewModel() {

    private val _assistant = MutableStateFlow<Assistant?>(null)
    val assistant: StateFlow<Assistant?> = _assistant.asStateFlow()

    fun load(assistantId: String) {
        viewModelScope.launch {
            _assistant.value = assistantRepo.getById(assistantId)
        }
    }

    // 首帧兜底：详情页快照随路由送入、组合期一次种进（幂等）——转场首帧即终态；
    // load() 到场以库真值接管。
    fun seed(assistant: Assistant) {
        if (_assistant.value != null) return
        _assistant.value = assistant
    }

    private fun update(transform: (Assistant) -> Assistant) {
        val current = _assistant.value ?: return
        val updated = transform(current)
        if (updated == current) return
        _assistant.value = updated
        viewModelScope.launch { assistantRepo.upsert(updated) }
    }

    fun onNameChange(value: String) = update { it.copy(name = value) }
    fun onAvatarChange(value: String) = update { it.copy(avatar = value) }

    // ---- 角色卡字段 ----
    fun onDescriptionChange(value: String) = update { it.copy(description = value) }
    fun onPersonalityChange(value: String) = update { it.copy(personality = value) }
    fun onScenarioChange(value: String) = update { it.copy(scenario = value) }
    fun onFirstMessageChange(value: String) = update { it.copy(firstMessage = value) }
    fun onMesExamplesChange(value: String) = update { it.copy(mesExamples = value) }

    // 备用开场白：按序号改单条。
    fun onAlternateGreetingChange(index: Int, value: String) = update {
        if (index < it.alternateGreetings.size) {
            it.copy(alternateGreetings = it.alternateGreetings.toMutableList().also { list -> list[index] = value })
        } else {
            it
        }
    }

    // 备用开场白：追加一条空卡片。
    fun onAddAlternateGreeting() = update { it.copy(alternateGreetings = it.alternateGreetings + "") }

    // 备用开场白：删除指定序号。
    fun onDeleteAlternateGreeting(index: Int) = update {
        if (index < it.alternateGreetings.size) {
            it.copy(alternateGreetings = it.alternateGreetings.filterIndexed { i, _ -> i != index })
        } else {
            it
        }
    }
}
