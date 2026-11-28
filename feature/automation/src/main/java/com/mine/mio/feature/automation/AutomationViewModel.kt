package com.mine.mio.feature.automation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.AutomationKind
import com.mine.mio.core.model.ChatSession
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import com.mine.mio.core.model.AutomationTask
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 自动化列表页 VM：任务气泡列表 + 三点删除（开关归详情页，列表不再持有启停）。
// 子页（详情 / 偏好设置 / 模型 / 预设 / 工具 / 编辑器）一律走独立路由——
// 页面态不再住 VM：VM 持有页面态 = 子页不进返回栈，系统返回会弹掉整条 AutomationRoute 落回设置根页。
class AutomationViewModel(
    private val repo: AutomationRepository,
    private val sessions: SessionRepository,
) : ViewModel() {

    private val rawTasks: StateFlow<List<AutomationTask>?> = repo.tasks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val tasks: StateFlow<List<AutomationTask>> = rawTasks
        .map { it.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val loaded: StateFlow<Boolean> = rawTasks
        .map { it != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun observeSession(id: String?): Flow<ChatSession?> = id?.let(sessions::observeById) ?: flowOf(null)

    fun copyTask(id: String, title: String) {
        viewModelScope.launch { repo.copyTask(id, title) }
    }

    fun delete(task: AutomationTask) {
        if (task.kind != AutomationKind.USER) return
        viewModelScope.launch { repo.delete(task.id) }
    }
}

internal fun AutomationTask.belongsTo(sessionId: String): Boolean =
    anchorType == "SESSION" && anchorId == sessionId

internal fun sessionRules(tasks: List<AutomationTask>, session: ChatSession): List<AutomationTask> {
    val (local, inherited) = tasks.partition { it.belongsTo(session.id) }
    return local + inherited.filter {
        it.anchorType == "GLOBAL" || (it.anchorType == "ASSISTANT" && it.anchorId == session.assistantId)
    }
}
