package com.mine.mio.feature.automation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.AutomationKind
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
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

    private val _message = MutableStateFlow<AppSnackbarNotice?>(null)
    val message: StateFlow<AppSnackbarNotice?> = _message.asStateFlow()

    private val rawTasks: StateFlow<List<AutomationTask>?> = repo.tasks
        .catch { e ->
            MineLog.w(TAG, "加载自动化任务列表失败", e)
            _message.value = AppSnackbarNotice(formatFailure("加载任务失败", e), AppSnackbarType.Error)
            emit(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val tasks: StateFlow<List<AutomationTask>> = rawTasks
        .map { it.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val loaded: StateFlow<Boolean> = rawTasks
        .map { it != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun observeSession(id: String?): Flow<ChatSession?> = id?.let { sessionId ->
        sessions.observeById(sessionId).catch { e ->
            MineLog.w(TAG, "读取自动化关联会话失败: $sessionId", e)
            emit(null)
        }
    } ?: flowOf(null)

    fun copyTask(id: String, title: String) {
        viewModelScope.launch {
            try {
                repo.copyTask(id, title)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "复制自动化任务失败: $id", e)
                _message.value = AppSnackbarNotice(formatFailure("复制任务失败", e), AppSnackbarType.Error)
            }
        }
    }

    fun delete(task: AutomationTask) {
        if (task.kind != AutomationKind.USER) return
        viewModelScope.launch {
            try {
                repo.delete(task.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "删除自动化任务失败: ${task.id}", e)
                _message.value = AppSnackbarNotice(formatFailure("删除任务失败", e), AppSnackbarType.Error)
            }
        }
    }

    fun consumeMessage() {
        _message.value = null
    }

    private fun formatFailure(prefix: String, error: Throwable): String {
        val detail = error.message?.trim().orEmpty()
        return if (detail.isEmpty()) "$prefix，请重试" else "$prefix：$detail"
    }

    private companion object {
        const val TAG = "AutomationVM"
    }
}

internal fun AutomationTask.belongsTo(sessionId: String): Boolean =
    anchorType == "SESSION" && anchorId == sessionId

internal fun sessionRules(tasks: List<AutomationTask>, session: ChatSession): List<AutomationTask> {
    val (local, inherited) = tasks.partition { it.belongsTo(session.id) }
    return local + inherited.filter { it.anchorType == "GLOBAL" }
}
