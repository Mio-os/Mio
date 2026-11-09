package com.mine.minechat.feature.automation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.automation.engine.AutomationDispatcher
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 任务详情页 VM：任务本体从热流按 id 现取（改名/停用/删除自动跟随），
// 启停 / 事件条件开关 / 立即运行 / 删除（删除后由外壳弹回列表）。
@OptIn(ExperimentalCoroutinesApi::class)
class AutomationTaskViewModel(
    private val repo: AutomationRepository,
    private val dispatcher: AutomationDispatcher,
) : ViewModel() {

    private val taskId = MutableStateFlow<String?>(null)

    val task: StateFlow<AutomationTask?> = taskId
        .flatMapLatest { id ->
            if (id == null) flowOf(null) else repo.tasks.map { list -> list.firstOrNull { it.id == id } }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun load(id: String) {
        taskId.value = id
    }

    fun toggleEnabled(enabled: Boolean) {
        val current = task.value ?: return
        viewModelScope.launch { repo.upsert(current.copy(enabled = enabled, updatedAt = System.currentTimeMillis())) }
    }

    // 事件条件开关（Event 触发任务）：开关 = 往事件集加/删；OR 组合——任一开启条件发生即触发。
    // 全关 = 任务不再自动触发（等价停用，但不动总开关——用户自己选的粒度）。
    fun setTriggerEvent(event: String, enabled: Boolean) {
        val current = task.value ?: return
        val trigger = current.trigger as? AutomationTrigger.Event ?: return
        val events = if (enabled) trigger.events + event else trigger.events - event
        viewModelScope.launch {
            repo.upsert(current.copy(trigger = AutomationTrigger.Event(events), updatedAt = System.currentTimeMillis()))
        }
    }

    fun runNow() {
        task.value?.let { dispatcher.runNow(it.id) }
    }

    fun delete(onDeleted: () -> Unit) {
        val current = task.value ?: return
        viewModelScope.launch {
            repo.delete(current.id)
            onDeleted()
        }
    }
}
