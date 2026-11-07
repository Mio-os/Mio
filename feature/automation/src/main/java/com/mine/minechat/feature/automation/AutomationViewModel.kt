package com.mine.minechat.feature.automation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationTask
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 自动化页 VM：任务列表 + 选中任务的 run 历史。
// 任务列表 = 仓库热流；run 历史 = 选中任务 flatMapLatest（切任务重订）。
@OptIn(ExperimentalCoroutinesApi::class)
class AutomationViewModel(
    private val repo: AutomationRepository,
) : ViewModel() {

    val tasks: StateFlow<List<AutomationTask>> = repo.tasks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 选中任务 id（null = 未选，列表态）
    private val _selectedTaskId = MutableStateFlow<String?>(null)
    val selectedTaskId: StateFlow<String?> = _selectedTaskId.asStateFlow()

    // 选中任务的 run 历史
    val runs: StateFlow<List<AutomationRun>> = _selectedTaskId
        .flatMapLatest { id -> id?.let(repo::runsOf) ?: flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 选中任务本体
    val selectedTask: StateFlow<AutomationTask?> = _selectedTaskId
        .flatMapLatest { id -> flowOf(id?.let { repo.getById(it) }) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun selectTask(id: String?) {
        _selectedTaskId.value = id
    }

    fun toggleEnabled(task: AutomationTask, enabled: Boolean) {
        viewModelScope.launch { repo.upsert(task.copy(enabled = enabled)) }
    }

    fun deleteTask(id: String) {
        viewModelScope.launch {
            repo.delete(id)
            if (_selectedTaskId.value == id) _selectedTaskId.value = null
        }
    }

    fun runNow(id: String) {
        // TODO P2: 接编排器 runNow
    }
}
