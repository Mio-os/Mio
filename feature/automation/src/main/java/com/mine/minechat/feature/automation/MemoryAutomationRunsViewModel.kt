package com.mine.minechat.feature.automation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.consolidation.MemoryAutomationLauncher
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal class MemoryAutomationRunsViewModel(
    private val tasks: AutomationRepository,
    private val sessions: SessionRepository,
    private val launcher: MemoryAutomationLauncher,
) : ViewModel() {
    val running = MutableStateFlow(false)

    fun latest(taskId: String) = tasks.runsOf(taskId).map { runs ->
        runs.sortedByDescending { it.startedAt }.distinctBy { it.sessionId }.map { run ->
            run to run.sessionId?.let { sessions.getById(it)?.title ?: "来源会话已删除" }.orEmpty()
        }
    }

    fun run(taskId: String, source: String? = null) {
        if (!running.compareAndSet(false, true)) return
        viewModelScope.launch {
            try { launcher.runMemory(taskId, source) } finally { running.value = false }
        }
    }
}
