package com.mine.mio.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.AutoStartJumpResult
import com.mine.mio.core.domain.repository.MobileAdbState
import com.mine.mio.core.domain.repository.MobileStatusRepository
import com.mine.mio.core.domain.repository.SystemPermissionGateway
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 全局权限页 VM：汇总系统保活/悬浮窗/存储/设备操控/常用权限状态，并派发系统跳转动作。
class PermissionsViewModel(
    private val gateway: SystemPermissionGateway,
    private val mobileStatus: MobileStatusRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(PermissionsUiState(snapshot = gateway.snapshot()))
    val uiState: StateFlow<PermissionsUiState> = _uiState.asStateFlow()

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
        refresh()
    }

    fun refresh() {
        _uiState.update { it.copy(snapshot = gateway.snapshot()) }
        viewModelScope.launch { mobileStatus.refresh() }
    }

    fun onOpenNotificationSettings() = gateway.openNotificationSettings()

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

    fun onOpenAppDetailsSettings() = gateway.openAppDetailsSettings()
}
