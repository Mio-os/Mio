package com.mine.minechat.feature.automation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.ReturnPolicy
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

// 编辑器加载态：Loading（既有任务在查库）/ Ready（task null = 新建）。
// 分态的意义：表单初值必须在任务快照到达之后初始化，否则首帧空表单会被 rememberSaveable 钉死。
sealed interface AutomationEditorState {
    data object Loading : AutomationEditorState
    data class Ready(val task: AutomationTask?) : AutomationEditorState
}

// 任务编辑器 VM：加载既有任务（编辑态初值）+ 保存（新建/编辑同口）。
// 用户任务 = GLOBAL 锚 · ISOLATED 轨 · SILENT 回传（M2 口径）。
class AutomationEditorViewModel(
    private val repo: AutomationRepository,
) : ViewModel() {

    private val _state = MutableStateFlow<AutomationEditorState>(AutomationEditorState.Loading)
    val state: StateFlow<AutomationEditorState> = _state.asStateFlow()

    // taskId null = 新建：不必等库，直接 Ready(null)
    fun load(taskId: String?) {
        if (taskId == null) {
            _state.value = AutomationEditorState.Ready(null)
            return
        }
        viewModelScope.launch {
            _state.value = AutomationEditorState.Ready(repo.getById(taskId))
        }
    }

    // 保存（新建/编辑同口）：落库后回调（外壳弹回上一层——新建回列表、编辑回详情）
    fun save(existingId: String?, title: String, prompt: String, trigger: AutomationTrigger, onSaved: () -> Unit) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val existing = existingId?.let { repo.getById(it) }
            if (existing == null) {
                repo.upsert(
                    AutomationTask(
                        id = "task-${UUID.randomUUID()}",
                        title = title,
                        prompt = prompt,
                        trigger = trigger,
                        anchorType = "GLOBAL",
                        anchorId = "",
                        execution = ExecutionKind.ISOLATED,
                        returnPolicy = ReturnPolicy.SILENT,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
            } else {
                repo.upsert(existing.copy(title = title, prompt = prompt, trigger = trigger, updatedAt = now))
            }
            onSaved()
        }
    }
}
