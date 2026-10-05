package com.mine.minechat.feature.workenv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.LinuxEnvRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Linux 环境管理页 VM（M2方案 §3.7）：collect 仓库状态机流原样投影 +
 * 安装/重装/卸载三动作（suspend 调用在飞置 busy 防重入；仓库返回非 null = 可读错误进 snackbar）。
 * 仓库契约：失败态 = 可读文本返回，绝不抛业务异常 ⇒ VM 无 try/catch。
 */
class LinuxEnvViewModel(private val linuxEnvRepo: LinuxEnvRepository) : ViewModel() {

    private val _uiState = MutableStateFlow(LinuxEnvUiState())
    val uiState: StateFlow<LinuxEnvUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            linuxEnvRepo.status.collect { latest ->
                _uiState.update { it.copy(status = latest) }
            }
        }
    }

    fun onInstallClick() = runRepoOp { linuxEnvRepo.install() }

    fun onReinstallClick() = runRepoOp { linuxEnvRepo.reinstall() }

    fun onUninstallRequest() {
        _uiState.update { it.copy(showUninstallDialog = true) }
    }

    fun onUninstallConfirm() = runRepoOp(closeDialog = true) { linuxEnvRepo.uninstall() }

    fun onDialogDismiss() {
        _uiState.update { it.copy(showUninstallDialog = false) }
    }

    /** snackbar 已消费 [LinuxEnvUiState.message]，清空防重放。 */
    fun onMessageShown() {
        _uiState.update { it.copy(message = null) }
    }

    private fun runRepoOp(closeDialog: Boolean = false, op: suspend () -> String?) {
        if (_uiState.value.installing) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, showUninstallDialog = it.showUninstallDialog && !closeDialog) }
            val error = op()
            _uiState.update { it.copy(busy = false, message = error) }
        }
    }
}
