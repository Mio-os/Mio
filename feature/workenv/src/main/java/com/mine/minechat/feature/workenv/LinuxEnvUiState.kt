package com.mine.minechat.feature.workenv

import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.model.RootfsImageInfo

/**
 * Linux 环境管理页 UI 状态（M2方案 §3.7）。
 * [status] = 仓库状态机流原样投影（状态卡 + 进度 + 主按钮三态的唯一判据）；
 * [busy] = 安装/重装/卸载调用在飞（按钮禁用防重入）；
 * [message] = 仓库返回的可读错误文本（snackbar 一次性消费，成功 = null 静默，状态卡自会翻新）。
 */
data class LinuxEnvUiState(
    val status: LinuxEnvStatus = LinuxEnvStatus.NotInstalled,
    val busy: Boolean = false,
    val showUninstallDialog: Boolean = false,
    val message: String? = null,
) {
    /** 已装镜像信息（状态卡数据源）；非 Installed 态 = null。 */
    val installedImage: RootfsImageInfo?
        get() = (status as? LinuxEnvStatus.Installed)?.image

    /** 安装动作在飞（仓库状态机推进中，或 VM 调用未返回）。 */
    val installing: Boolean
        get() = busy || status is LinuxEnvStatus.Downloading || status is LinuxEnvStatus.Extracting
}
