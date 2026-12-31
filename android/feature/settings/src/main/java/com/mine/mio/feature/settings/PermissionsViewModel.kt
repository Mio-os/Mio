package com.mine.mio.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.repository.AutoStartJumpResult
import com.mine.mio.core.domain.repository.MobileAdbState
import com.mine.mio.core.domain.repository.MobileStatusRepository
import com.mine.mio.core.domain.repository.SystemPermissionGateway
import com.mine.mio.core.domain.privilege.AndroidPrivilegeRepository
import com.mine.mio.core.model.AndroidPrivilegeStatus
import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 全局权限页 VM：汇总系统保活/悬浮窗/存储/设备操控与三层特权状态，并派发系统跳转与探测动作。
class PermissionsViewModel(
    private val gateway: SystemPermissionGateway,
    private val mobileStatus: MobileStatusRepository,
    private val privilegeRepo: AndroidPrivilegeRepository? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        PermissionsUiState(
            snapshot = gateway.snapshot(),
            privilegeSupported = privilegeRepo != null,
            privilegeStatus = privilegeRepo?.status?.value ?: AndroidPrivilegeStatus(),
        ),
    )
    val uiState: StateFlow<PermissionsUiState> = _uiState.asStateFlow()
    private var refreshJob: Job? = null

    init {
        viewModelScope.launch {
            combine(
                mobileStatus.accessibilityEnabled,
                mobileStatus.captureReady,
                mobileStatus.adbState,
            ) { accessibility, capture, adb -> Triple(accessibility, capture, adb) }
                .collect { (accessibility, capture, adb) ->
                    _uiState.update { current ->
                        current.copy(
                            accessibilityEnabled = accessibility,
                            captureReady = capture,
                            adbState = adb,
                        )
                    }
                }
        }
        privilegeRepo?.let { repo ->
            viewModelScope.launch {
                repo.status.collect { status ->
                    _uiState.update { current -> current.copy(privilegeStatus = status) }
                }
            }
        }
        refresh()
    }

    fun refresh() {
        _uiState.update { it.copy(snapshot = gateway.snapshot()) }
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            runSuspendCatching {
                mobileStatus.refresh()
                privilegeRepo?.refreshPassive()
            }.onFailure { MineLog.w("PermissionsViewModel", "刷新权限状态失败", it) }
        }
    }

    fun onOpenNotificationSettings() = gateway.openNotificationSettings()

    fun onOpenPromotedNotificationSettings() = gateway.openPromotedNotificationSettings()

    fun onRequestBatteryOptimization() = gateway.requestBatteryOptimization()

    fun onOpenAutoStartSettings(): AutoStartJumpResult = gateway.openAutoStartSettings()

    fun onOpenAssociatedStartSettings(): AutoStartJumpResult = gateway.openAssociatedStartSettings()

    fun onOpenOverlaySettings() = gateway.openOverlaySettings()

    fun onOpenAllFilesSettings() = gateway.openAllFilesSettings()

    fun onOpenAccessibilitySettings() = gateway.openAccessibilitySettings()

    fun onAdbClick() {
        when (_uiState.value.adbState) {
            MobileAdbState.UNAUTHORIZED -> mobileStatus.requestAdbPermission()
            MobileAdbState.UNAVAILABLE -> gateway.openShizukuApp()
            MobileAdbState.READY -> gateway.openShizukuApp()
        }
    }

    fun onRootClick() {
        val target = privilegeRepo ?: return
        if (_uiState.value.probingRoot) return
        _uiState.update { it.copy(probingRoot = true) }
        viewModelScope.launch {
            try {
                runSuspendCatching {
                    mobileStatus.refresh()
                    target.refresh()
                }.onFailure { MineLog.w("PermissionsViewModel", "探测 Root 权限失败", it) }
            } finally {
                _uiState.update { it.copy(probingRoot = false) }
            }
        }
    }

    fun onSelectPrivilegeTier(tier: AndroidPrivilegeTier) {
        val target = privilegeRepo ?: return
        val probe = tier == AndroidPrivilegeTier.ROOT
        if (probe) {
            if (_uiState.value.probingRoot) return
            _uiState.update { it.copy(probingRoot = true) }
        }
        viewModelScope.launch {
            try {
                runSuspendCatching { target.setConfiguredTier(tier) }
                    .onFailure { MineLog.w("PermissionsViewModel", "切换特权层级失败: tier=$tier", it) }
            } finally {
                if (probe) _uiState.update { it.copy(probingRoot = false) }
            }
        }
    }

    fun onSelectDefaultTrack(track: AndroidPrivilegeTier) {
        val target = privilegeRepo ?: return
        viewModelScope.launch {
            runSuspendCatching { target.setDefaultShellTrack(track) }
                .onFailure { MineLog.w("PermissionsViewModel", "切换默认 Shell 通道失败: track=$track", it) }
        }
    }

    fun onOpenAppDetailsSettings() = gateway.openAppDetailsSettings()
}
