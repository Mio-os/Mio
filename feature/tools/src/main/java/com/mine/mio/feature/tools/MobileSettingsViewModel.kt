package com.mine.mio.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.MobileAdbState
import com.mine.mio.core.domain.repository.MobileStatusRepository
import com.mine.mio.core.domain.workenv.AndroidPrivilegeRepository
import com.mine.mio.core.model.AndroidPrivilegeStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// Device use 设置页 VM：仅聚合无障碍 / 截图 / ADB / 三层特权状态供概览展示；配置与授权统一收口在系统权限页。
class MobileSettingsViewModel(
    private val repo: MobileStatusRepository,
    private val privilegeRepo: AndroidPrivilegeRepository? = null,
) : ViewModel() {

    val enabled: StateFlow<Boolean> = repo.accessibilityEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val captureReady: StateFlow<Boolean> = repo.captureReady
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val adbState: StateFlow<MobileAdbState> = repo.adbState
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MobileAdbState.UNAVAILABLE)

    val privilegeStatus: StateFlow<AndroidPrivilegeStatus> =
        privilegeRepo?.status ?: MutableStateFlow(AndroidPrivilegeStatus()).asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            repo.refresh()
            privilegeRepo?.refreshPassive()
        }
    }
}
