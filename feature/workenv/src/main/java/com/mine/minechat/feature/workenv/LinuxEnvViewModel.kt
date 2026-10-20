package com.mine.minechat.feature.workenv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.LinuxEnvRepository
import com.mine.minechat.core.model.ContainerInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 容器列表页 VM（M3方案 §3.5）：collect 仓库容器流原样投影 + 添加（登记 + 自动安装一条龙）+
 * 各容器 安装/重装/卸载/删除（busyIds 按容器隔离防重入；仓库返回非 null = 可读错误进 snackbar）。
 * 仓库契约：失败态 = 可读文本返回，绝不抛业务异常 ⇒ VM 无 try/catch。
 */
class LinuxEnvViewModel(private val linuxEnvRepo: LinuxEnvRepository) : ViewModel() {

    private val _uiState = MutableStateFlow(LinuxEnvUiState())
    val uiState: StateFlow<LinuxEnvUiState> = _uiState.asStateFlow()

    init {
        _uiState.update { it.copy(defaultUrl = linuxEnvRepo.defaultContainerUrl) }
        viewModelScope.launch {
            linuxEnvRepo.containers.collect { latest ->
                _uiState.update { it.copy(containers = latest) }
            }
        }
    }

    // ---- 添加弹窗 ----

    fun onAddClick() {
        _uiState.update { it.copy(showAddDialog = true) }
    }

    fun onAddUrlChange(url: String) {
        _uiState.update { it.copy(addUrl = url) }
    }

    fun onAddSha256Change(sha256: String) {
        _uiState.update { it.copy(addSha256 = sha256) }
    }

    fun onAddDismiss() {
        _uiState.update { it.copy(showAddDialog = false, addUrl = "", addSha256 = "") }
    }

    /** 确认 = 登记一条龙：空输回退官方默认链接（M3-D3「占位符直接确认 = 添加官方容器」）；
     *  addContainer 成功即 install（失败不撤登记，列表保留可手动重试）。 */
    fun onAddConfirm() {
        val state = _uiState.value
        if (!state.canAdd || ADD_ID in state.busyIds) return
        val url = state.addUrl.trim().ifBlank { linuxEnvRepo.defaultContainerUrl }
        if (url.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(busyIds = it.busyIds + ADD_ID) }
            val result = linuxEnvRepo.addContainer(url, state.addSha256.trim())
            val installError = result.container?.let { linuxEnvRepo.install(it.imageId) }
            _uiState.update {
                it.copy(
                    busyIds = it.busyIds - ADD_ID,
                    showAddDialog = false,
                    addUrl = "",
                    addSha256 = "",
                    message = result.error ?: installError,
                )
            }
        }
    }

    // ---- 单容器动作 ----

    fun onInstallClick(imageId: String) = runRepoOp(imageId) { linuxEnvRepo.install(imageId) }

    fun onReinstallClick(imageId: String) = runRepoOp(imageId) { linuxEnvRepo.reinstall(imageId) }

    fun onUninstallRequest(info: ContainerInfo) {
        _uiState.update { it.copy(confirmTarget = info, confirmRemove = false) }
    }

    fun onRemoveRequest(info: ContainerInfo) {
        _uiState.update { it.copy(confirmTarget = info, confirmRemove = true) }
    }

    fun onConfirmDismiss() {
        _uiState.update { it.copy(confirmTarget = null, confirmRemove = false) }
    }

    fun onConfirmYes() {
        val target = _uiState.value.confirmTarget ?: return
        val remove = _uiState.value.confirmRemove
        _uiState.update { it.copy(confirmTarget = null, confirmRemove = false) }
        runRepoOp(target.imageId) {
            if (remove) linuxEnvRepo.removeContainer(target.imageId) else linuxEnvRepo.uninstall(target.imageId)
        }
    }

    /** snackbar 已消费 [LinuxEnvUiState.message]，清空防重放。 */
    fun onMessageShown() {
        _uiState.update { it.copy(message = null) }
    }

    /** 单容器调用：busy 按容器隔离（同容器在飞拦截、异容器不拦）；error 非 null = snackbar。 */
    private fun runRepoOp(imageId: String, op: suspend () -> String?) {
        if (imageId in _uiState.value.busyIds) return
        viewModelScope.launch {
            _uiState.update { it.copy(busyIds = it.busyIds + imageId) }
            val error = op()
            _uiState.update { it.copy(busyIds = it.busyIds - imageId, message = error) }
        }
    }

    private companion object {
        /** 添加一条龙的 busy 键（不与真实 imageId 冲突：登记成功前无 id）。 */
        const val ADD_ID = "__add__"
    }
}
