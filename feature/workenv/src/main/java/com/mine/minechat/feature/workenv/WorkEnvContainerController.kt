package com.mine.minechat.feature.workenv

import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.LinuxEnvRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 工作区详情「容器」动作控制器（M4 · 一个工作区一个容器）：
 * 自 [WorkEnvDetailViewModel] 拆出（守 300 行硬门），语义不变——
 * 点「绑定容器」行 = 开安装弹窗（**预填内置官方链接实体文本**，可改其他链接）→ 确认 = 后台受理
 * （立即返回，离开页面不中断）→ 进度/失败经仓库流回填 UiState。
 */
internal class WorkEnvContainerController(
    private val linuxEnvRepo: LinuxEnvRepository,
    private val scope: CoroutineScope,
    private val state: () -> WorkEnvDetailUiState,
    private val update: ((WorkEnvDetailUiState) -> WorkEnvDetailUiState) -> Unit,
) {

    /** 首次点击（未创建）= 打开「安装容器」弹窗，预填官方链接（可改其他链接）。 */
    fun onInstallClick() {
        if (state().containerBusy) return
        update {
            it.copy(
                showInstallDialog = true,
                installIsReinstall = false,
                containerError = null,
                installUrl = it.installUrl.ifBlank { linuxEnvRepo.defaultContainerUrl },
            )
        }
    }

    fun onInstallUrlChange(url: String) {
        update { it.copy(installUrl = url) }
    }

    /**
     * 确认安装：后台受理即返回，进度走状态流。
     * 任何前置不满足都必须回**可读错误**——绝不允许静默 return（那在 UI 上就是「点了没反应」）。
     */
    fun onInstallConfirm() {
        val current = state()
        val envId = current.envId
        if (envId.isEmpty()) {
            update { it.copy(showInstallDialog = false, containerError = "工作环境不存在，请重进页面") }
            return
        }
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
            if (isReinstall) {
                // 重装走阻塞式（新树换位成功才删旧树，语义同 install），包在后台协程内不阻塞 UI
                linuxEnvRepo.reinstall(envId, url)
            } else {
                linuxEnvRepo.startInstall(envId, url)
            }
            update { it.copy(containerBusy = false) }
        }
    }

    /**
     * 已有容器时**长按** = 打开「重装容器」弹窗（同一套下载界面，仅标题变）；
     * 链接可改，点「开始下载」即按该链接重装。
     */
    fun onReinstallClick() {
        val current = state()
        if (current.containerBusy) return
        update {
            it.copy(
                showInstallDialog = true,
                installIsReinstall = true,
                containerError = null,
                installUrl = it.installUrl.ifBlank { linuxEnvRepo.defaultContainerUrl },
            )
        }
    }

    /** 卸载本区容器（文件面零影响）。 */
    fun onUninstallContainer() {
        val envId = state().envId
        if (envId.isEmpty() || state().containerBusy) return
        update { it.copy(containerBusy = true) }
        scope.launch {
            val error = linuxEnvRepo.uninstall(envId)
            update {
                it.copy(
                    containerBusy = false,
                    errorText = if (error != null) R.string.workenv_container_op_failed else null,
                )
            }
        }
    }

    fun onContainerErrorShown() {
        update { it.copy(containerError = null) }
    }
}