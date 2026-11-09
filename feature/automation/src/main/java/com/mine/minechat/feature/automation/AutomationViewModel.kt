package com.mine.minechat.feature.automation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.model.AutomationTask
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 自动化列表页 VM：任务气泡列表 + 三点删除（开关归详情页，列表不再持有启停）。
// 子页（详情 / 偏好设置 / 模型 / 预设 / 工具 / 编辑器）一律走独立路由——
// 页面态不再住 VM：VM 持有页面态 = 子页不进返回栈，系统返回会弹掉整条 AutomationRoute 落回设置根页。
class AutomationViewModel(
    private val repo: AutomationRepository,
) : ViewModel() {

    val tasks: StateFlow<List<AutomationTask>> = repo.tasks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun delete(task: AutomationTask) {
        viewModelScope.launch { repo.delete(task.id) }
    }
}
