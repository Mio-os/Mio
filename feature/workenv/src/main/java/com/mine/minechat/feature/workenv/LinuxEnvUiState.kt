package com.mine.minechat.feature.workenv

import com.mine.minechat.core.model.ContainerInfo
import com.mine.minechat.core.model.ContainerState

/**
 * 容器列表页 UI 状态（M3方案 §3.5，容器 = rootfs 镜像登记条目）。
 * [containers] = 仓库容器流原样投影（默认空表 = 页面空态）；[busyIds] = 各容器安装/卸载/删除调用在飞
 * （防重入按容器隔离，A 在装不拦 B）；[message] = 仓库可读错误（snackbar 一次性消费，成功静默）。
 */
data class LinuxEnvUiState(
    val containers: List<ContainerState> = emptyList(),
    val busyIds: Set<String> = emptySet(),
    val showAddDialog: Boolean = false,
    val addUrl: String = "",
    val addSha256: String = "",
    /** 卸载/删除确认弹窗目标（null = 关）；[confirmRemove] = true 走「删除登记」（仅自定义条目）。 */
    val confirmTarget: ContainerInfo? = null,
    val confirmRemove: Boolean = false,
    val message: String? = null,
    /** 内置默认容器官方主源链接（添加弹窗占位符；本机 ABI 未适配 = ""）。 */
    val defaultUrl: String = "",
) {
    /** 添加弹窗可提交 = 链接非空，或空输但有默认链接可回退（占位符直接确认 = 添加官方容器）。 */
    val canAdd: Boolean get() = addUrl.isNotBlank() || defaultUrl.isNotBlank()
}
