package com.mine.mio.feature.workenv

import com.mine.mio.core.domain.repository.LinuxEnvRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// 全局共享 Linux 容器工具链动作控制器（归属工作环境列表页）：安装/重装/卸载弹窗与后台受理。
internal class WorkEnvContainerController(
    private val linuxEnvRepo: LinuxEnvRepository?,
    private val scope: CoroutineScope,
    private val state: () -> WorkEnvUiState,
    private val update: ((WorkEnvUiState) -> WorkEnvUiState) -> Unit,
) {
    private val globalId = LinuxEnvRepository.GLOBAL_CONTAINER_ID

    fun onInstallClick() {
        val repo = linuxEnvRepo ?: return
        if (state().containerBusy) return
        update {
            it.copy(
                showInstallDialog = true,
                installIsReinstall = false,
                containerError = null,
                installUrl = it.installUrl.ifBlank { repo.defaultContainerUrl },
            )
        }
    }

    fun onInstallUrlChange(url: String) {
        update { it.copy(installUrl = url) }
    }

    fun onInstallConfirm() {
        val repo = linuxEnvRepo ?: return
        val current = state()
        if (current.containerBusy) return
        val url = current.installUrl.trim()
        if (url.isEmpty()) {
            update { it.copy(containerError = "下载链接不能为空") }
            return
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            update { it.copy(containerError = "下载链接需以 http:// 或 https:// 开头") }
            return
        }
        val isReinstall = current.installIsReinstall
        update { it.copy(showInstallDialog = false, containerBusy = true, containerError = null) }
        scope.launch {
            val error = if (isReinstall) {
                repo.reinstall(globalId, url)
            } else {
                repo.startInstall(globalId, url)
                null
            }
            update { it.copy(containerBusy = false, containerError = error) }
        }
    }

    fun onReinstallClick() {
        val repo = linuxEnvRepo ?: return
        if (state().containerBusy) return
        update {
            it.copy(
                showInstallDialog = true,
                installIsReinstall = true,
                containerError = null,
                installUrl = it.installUrl.ifBlank { repo.defaultContainerUrl },
            )
        }
    }

    fun onUninstallContainer() {
        val repo = linuxEnvRepo ?: return
        if (state().containerBusy) return
        update { it.copy(containerBusy = true) }
        scope.launch {
            val error = repo.uninstall(globalId)
            update { it.copy(containerBusy = false, containerError = error) }
        }
    }
}
