package com.mine.mio.feature.container

import com.mine.mio.core.domain.repository.ContainerRuntimeRepository
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// 单工作环境独立 Linux 容器动作控制器（归属工作环境详情「配置」页）：安装/重装/卸载弹窗与后台受理。
internal class ContainerRuntimeController(
    private val containerRuntimeRepo: ContainerRuntimeRepository?,
    private val scope: CoroutineScope,
    private val state: () -> ContainerDetailUiState,
    private val update: ((ContainerDetailUiState) -> ContainerDetailUiState) -> Unit,
    private val onContainerChanged: suspend () -> Unit = {},
    private val isNodeActive: () -> Boolean = { true },
) {
    fun onInstallClick() {
        val repo = containerRuntimeRepo ?: return
        val current = state()
        if (current.containerBusy || current.envId.isBlank()) return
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
        val repo = containerRuntimeRepo ?: return
        val current = state()
        if (!isNodeActive() || current.containerBusy || current.envId.isBlank()) return
        val url = current.installUrl.trim()
        if (url.isEmpty()) {
            update { it.copy(containerError = "下载链接不能为空") }
            return
        }
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            update { it.copy(containerError = "下载链接需以 http:// 或 https:// 开头") }
            return
        }
        val envId = current.envId
        val isReinstall = current.installIsReinstall
        update { it.copy(showInstallDialog = false, containerBusy = true, containerError = null) }
        scope.launch {
            val error = try {
                if (isReinstall) {
                    repo.reinstall(envId, url)
                } else {
                    repo.startInstall(envId, url)
                    null
                }
            } catch (e: CancellationException) {
                update { it.copy(containerBusy = false) }
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "容器安装/重装失败: envId=$envId, reinstall=$isReinstall", e)
                e.message?.takeIf { it.isNotBlank() } ?: "容器操作失败"
            }
            if (!isNodeActive()) {
                update { it.copy(containerBusy = false) }
                return@launch
            }
            update { it.copy(containerBusy = false, containerError = error) }
            if (isReinstall && error == null) onContainerChanged()
        }
    }

    fun onReinstallClick() {
        val repo = containerRuntimeRepo ?: return
        val current = state()
        if (current.containerBusy || current.envId.isBlank()) return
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
        val repo = containerRuntimeRepo ?: return
        val current = state()
        if (!isNodeActive() || current.containerBusy || current.envId.isBlank()) return
        val envId = current.envId
        update { it.copy(containerBusy = true) }
        scope.launch {
            val error = try {
                repo.uninstall(envId)
            } catch (e: CancellationException) {
                update { it.copy(containerBusy = false) }
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "容器卸载失败: envId=$envId", e)
                e.message?.takeIf { it.isNotBlank() } ?: "容器卸载失败"
            }
            if (!isNodeActive()) {
                update { it.copy(containerBusy = false) }
                return@launch
            }
            update { it.copy(containerBusy = false, containerError = error) }
            if (error == null) onContainerChanged()
        }
    }

    private companion object {
        const val TAG = "ContainerRuntime"
    }
}
