package com.mine.minechat.feature.workenv

import com.mine.minechat.core.model.ContainerState
import com.mine.minechat.core.model.LinuxEnvStatus

/**
 * 容器信息页 UI 状态（M2 状态卡页下沉为 per-container 子页，M3 + 用户修正）。
 * [container] = 容器流中该 imageId 的投影（登记被删 = null → 页面空态指路返回）；
 * [busy] = 本页动作在飞（防重入）；[message] = 仓库可读错误（snackbar 一次性消费，成功静默）。
 */
data class ContainerDetailUiState(
    val container: ContainerState? = null,
    val busy: Boolean = false,
    val showUninstallDialog: Boolean = false,
    val message: String? = null,
) {
    /** 安装动作在飞（仓库状态机推进中，或本页调用未返回）。 */
    val installing: Boolean
        get() = busy || container?.status is LinuxEnvStatus.Downloading ||
            container?.status is LinuxEnvStatus.Extracting
}
