package com.mine.minechat.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.MobileAdbState
import com.mine.minechat.core.domain.repository.MobileStatusRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// Mobile use 设置页 VM：无障碍启用状态流（服务生命周期 + 系统设置双源）+ 视觉通道就绪流
// （MediaProjection 截图服务）+ ADB（Shizuku）三态流；init 重查一次兜底
// 「已启用但服务尚未连上」的窗口期，之后状态变化由服务/binder 生命周期自动驱动。
class MobileSettingsViewModel(
    private val repo: MobileStatusRepository,
) : ViewModel() {

    val enabled: StateFlow<Boolean> = repo.accessibilityEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val captureReady: StateFlow<Boolean> = repo.captureReady
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val adbState: StateFlow<MobileAdbState> = repo.adbState
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MobileAdbState.UNAVAILABLE)

    init {
        viewModelScope.launch { repo.refresh() }
    }

    fun onRequestAdbPermission() {
        viewModelScope.launch { repo.requestAdbPermission() }
    }
}
