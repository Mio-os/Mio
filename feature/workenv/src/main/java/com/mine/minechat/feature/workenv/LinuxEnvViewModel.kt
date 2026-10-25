package com.mine.minechat.feature.workenv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.LinuxEnvRepository
import com.mine.minechat.core.model.ContainerInfo
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 容器列表页 VM（M3方案 §3.5 + 用户修正）：collect 仓库容器流原样投影 + 添加（登记 + 自动安装一条龙）
 * + 三点弹层唯二动作（重装 / 删除——删树 + 删登记，经确认弹窗）。
 * **添加弹窗打开即预填默认官方链接的实体文本**（换镜像 = 全删再输；无空输回退——列表只出现显式添加的条目）。
 * busyIds 按容器隔离防重入；仓库返回非 null = 可读错误进 snackbar；仓库契约绝不抛业务异常 ⇒ VM 无 try/catch。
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
        // 后台安装失败回流：发起方 VM 可能早已销毁，失败文本只能经仓库失败流回到「此刻在看的页面」
        viewModelScope.launch {
            linuxEnvRepo.installFailures.collect { failures ->
                val fresh = failures.keys - _uiState.value.reportedFailureIds
                if (fresh.isEmpty()) return@collect
                val first = fresh.first()
                val text = failures.getValue(first)
                _uiState.update {
                    it.copy(
                        message = text,
                        reportedFailureIds = it.reportedFailureIds + fresh,
                    )
                }
                fresh.forEach(linuxEnvRepo::clearInstallFailure)
            }
        }
    }

    // ---- 添加弹窗 ----

    /** 打开弹窗 = 预填默认官方链接实体文本（每次打开重置，所见即内容）。 */
    fun onAddClick() {
        _uiState.update { it.copy(showAddDialog = true, addUrl = it.defaultUrl, addSha256 = "") }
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

    /**
     * 确认 = 登记 + **后台发车**（2026-10-25 修，用户报「点了确定弹窗不关」）。
     *
     * 旧实现在关弹窗前 `await` 整条安装（下载→解压→原子换位），弹窗于是挂到安装结束才关——
     * 用户看到的是「点了确定还停在这个页面」，而下载其实早在跑。**「确定」= 登记意图已确认**，
     * 不是「守着装完」，故：登记成功即关弹窗，安装交 [LinuxEnvRepository.startInstall] 在
     * 进程级作用域后台跑（离开页面也不取消），进度与失败都经状态流/失败流回到列表行。
     *
     * 失败不撤登记（列表保留该条目，可进信息页重试）——与旧口径一致。
     */
    fun onAddConfirm() {
        val state = _uiState.value
        if (!state.canAdd || ADD_ID in state.busyIds) return
        viewModelScope.launch {
            _uiState.update { it.copy(busyIds = it.busyIds + ADD_ID) }
            val result = linuxEnvRepo.addContainer(state.addUrl.trim(), state.addSha256.trim())
            // 登记成功才发车；登记失败 = 弹窗留着让用户改（错误进 snackbar）
            val accepted = result.container?.let { linuxEnvRepo.startInstall(it.imageId) }
            if (result.error == null) {
                _uiState.update {
                    it.copy(
                        busyIds = it.busyIds - ADD_ID,
                        showAddDialog = false,
                        addUrl = "",
                        addSha256 = "",
                        message = null,
                    )
                }
            } else {
                _uiState.update { it.copy(busyIds = it.busyIds - ADD_ID, message = result.error) }
            }
            // accepted 只在「同容器已有任务」时为 false：那说明该容器正在装，列表自带进度，无需提示
            if (accepted == false) MineLog.w("LinuxEnv", "容器 ${result.container?.imageId} 已有安装任务在飞，未重复发车")
        }
    }

    // ---- 三点弹层唯二动作 ----

    fun onReinstallClick(imageId: String) = runRepoOp(imageId) { linuxEnvRepo.reinstall(imageId) }

    fun onRemoveRequest(info: ContainerInfo) {
        _uiState.update { it.copy(confirmTarget = info) }
    }

    fun onConfirmDismiss() {
        _uiState.update { it.copy(confirmTarget = null) }
    }

    /** 删除 = 删树 + 删登记（removeContainer），经确认弹窗。 */
    fun onConfirmYes() {
        val target = _uiState.value.confirmTarget ?: return
        _uiState.update { it.copy(confirmTarget = null) }
        runRepoOp(target.imageId) { linuxEnvRepo.removeContainer(target.imageId) }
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
