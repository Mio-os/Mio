package com.mine.mio.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.MobileAdbState
import com.mine.mio.core.domain.repository.MobileStatusRepository
import com.mine.mio.core.domain.privilege.AndroidPrivilegeRepository
import com.mine.mio.core.model.AndroidPrivilegeStatus
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// Device use 设置页 VM：仅聚合无障碍 / 截图 / ADB / 三层特权状态供概览展示；配置与授权统一收口在系统权限页。
class MobileSettingsViewModel(
    private val repo: MobileStatusRepository,
    private val privilegeRepo: AndroidPrivilegeRepository? = null,
) : ViewModel() {

    val enabled: StateFlow<Boolean> = repo.accessibilityEnabled
        .catch { e ->
            MineLog.w(TAG, "观察无障碍状态失败", e)
            emit(false)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val captureReady: StateFlow<Boolean> = repo.captureReady
        .catch { e ->
            MineLog.w(TAG, "观察截图权限状态失败", e)
            emit(false)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val adbState: StateFlow<MobileAdbState> = repo.adbState
        .catch { e ->
            MineLog.w(TAG, "观察 ADB 状态失败", e)
            emit(MobileAdbState.UNAVAILABLE)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MobileAdbState.UNAVAILABLE)

    val privilegeStatus: StateFlow<AndroidPrivilegeStatus> =
        privilegeRepo?.status ?: MutableStateFlow(AndroidPrivilegeStatus()).asStateFlow()

    private var refreshJob: kotlinx.coroutines.Job? = null

    init {
        refresh()
    }

    fun refresh() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            try {
                repo.refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "刷新移动端状态失败", e)
            }
            try {
                privilegeRepo?.refreshPassive()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "刷新三层特权状态失败", e)
            }
        }
    }

    private companion object {
        const val TAG = "MobileSettingsViewModel"
    }
}
