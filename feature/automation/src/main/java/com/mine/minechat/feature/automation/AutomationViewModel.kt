package com.mine.minechat.feature.automation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.automation.engine.AutomationDispatcher
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.ReturnPolicy
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 页面状态机：列表（气泡 = 任务）/ 任务详情 / 任务编辑器（taskId null = 新建）。
sealed interface AutomationPage {
    data object ListPage : AutomationPage
    data class DetailPage(val taskId: String) : AutomationPage
    data class EditorPage(val taskId: String?) : AutomationPage
}

// 自动化页 VM（2026-11-09 通用任务系统重构 D3/D4）：任务列表 + 详情 + 编辑器 + 立即运行（编排器经
// AutomationDispatcher 口，测试可 fake）；用户任务 = GLOBAL 锚 · ISOLATED 轨（M2 口径）。
@OptIn(ExperimentalCoroutinesApi::class)
class AutomationViewModel(
    private val repo: AutomationRepository,
    private val dispatcher: AutomationDispatcher,
) : ViewModel() {

    val tasks: StateFlow<List<AutomationTask>> = repo.tasks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _page = MutableStateFlow<AutomationPage>(AutomationPage.ListPage)
    val page: StateFlow<AutomationPage> = _page.asStateFlow()

    // 详情页任务本体（从任务热流现取，删除后自动变 null）
    val selectedTask: StateFlow<AutomationTask?> = _page
        .flatMapLatest { page ->
            val id = (page as? AutomationPage.DetailPage)?.taskId
            if (id == null) flowOf(null) else repo.tasks.flatMapLatest { list -> flowOf(list.firstOrNull { it.id == id }) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun openTask(id: String) {
        _page.value = AutomationPage.DetailPage(id)
    }

    fun openEditor(taskId: String?) {
        _page.value = AutomationPage.EditorPage(taskId)
    }

    // 新建入口（列表「+」）
    fun openEditorCreate() {
        openEditor(null)
    }

    // 内页返回：详情 → 列表；编辑器 → 详情（编辑态）或列表（新建态）；列表态由外壳处理
    fun back() {
        _page.value = when (val p = _page.value) {
            is AutomationPage.DetailPage -> AutomationPage.ListPage
            is AutomationPage.EditorPage -> p.taskId?.let { AutomationPage.DetailPage(it) } ?: AutomationPage.ListPage
            AutomationPage.ListPage -> AutomationPage.ListPage
        }
    }

    fun toggleEnabled(task: AutomationTask, enabled: Boolean) {
        viewModelScope.launch { repo.upsert(task.copy(enabled = enabled, updatedAt = System.currentTimeMillis())) }
    }

    // 事件条件开关（Event 触发任务）：开关 = 往事件集加/删；OR 组合——任一开启条件发生即触发。
    // 全关 = 任务不再自动触发（等价停用，但不动总开关——用户自己选的粒度）。
    fun setTriggerEvent(task: AutomationTask, event: String, enabled: Boolean) {
        val trigger = task.trigger as? AutomationTrigger.Event ?: return
        val events = if (enabled) trigger.events + event else trigger.events - event
        viewModelScope.launch {
            repo.upsert(
                task.copy(trigger = AutomationTrigger.Event(events), updatedAt = System.currentTimeMillis()),
            )
        }
    }

    fun deleteTask(id: String) {
        viewModelScope.launch {
            repo.delete(id)
            if ((_page.value as? AutomationPage.DetailPage)?.taskId == id ||
                (_page.value as? AutomationPage.EditorPage)?.taskId == id
            ) {
                _page.value = AutomationPage.ListPage
            }
        }
    }

    fun runNow(id: String) {
        dispatcher.runNow(id)
    }

    // 保存（新建/编辑同口）：用户任务 = GLOBAL 锚 · ISOLATED 轨 · SILENT 回传（M2 口径）
    fun saveTask(existingId: String?, title: String, prompt: String, trigger: AutomationTrigger) {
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
            _page.value = existingId?.let { AutomationPage.DetailPage(it) } ?: AutomationPage.ListPage
        }
    }
}
