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
 * 容器信息页 VM（M2 状态卡页下沉为 per-container 子页，M3 + 用户修正）：
 * load(imageId) 后 collect 容器流滤出该容器（登记被删 → container=null 页面空态）；
 * 动作三态 = M2 同款（下载安装 / 重装 + 卸载〔确认弹窗〕）；busy 防重入。
 * 仓库契约：失败 = 可读文本返回绝不抛 ⇒ VM 无 try/catch。
 */
class ContainerDetailViewModel(private val linuxEnvRepo: LinuxEnvRepository) : ViewModel() {

    private val _uiState = MutableStateFlow(ContainerDetailUiState())
    val uiState: StateFlow<ContainerDetailUiState> = _uiState.asStateFlow()

    private var imageId: String = ""

    fun load(id: String) {
        imageId = id
        viewModelScope.launch {
            linuxEnvRepo.containers.collect { latest ->
                _uiState.update { it.copy(container = latest.find { c -> c.info.imageId == imageId }) }
            }
        }
    }

    fun onInstallClick() = runRepoOp { linuxEnvRepo.install(imageId) }

    fun onReinstallClick() = runRepoOp { linuxEnvRepo.reinstall(imageId) }

    fun onUninstallRequest() {
        _uiState.update { it.copy(showUninstallDialog = true) }
    }

    fun onUninstallConfirm() = runRepoOp(closeDialog = true) { linuxEnvRepo.uninstall(imageId) }

    fun onDialogDismiss() {
        _uiState.update { it.copy(showUninstallDialog = false) }
    }

    /** snackbar 已消费 [ContainerDetailUiState.message]，清空防重放。 */
    fun onMessageShown() {
        _uiState.update { it.copy(message = null) }
    }

    private fun runRepoOp(closeDialog: Boolean = false, op: suspend () -> String?) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(busy = true, showUninstallDialog = it.showUninstallDialog && !closeDialog)
            }
            val error = op()
            _uiState.update { it.copy(busy = false, message = error) }
        }
    }
}
