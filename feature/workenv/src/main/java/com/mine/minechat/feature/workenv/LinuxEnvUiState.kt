package com.mine.minechat.feature.workenv

import com.mine.minechat.core.model.ContainerInfo
import com.mine.minechat.core.model.ContainerState

/**
 * 容器列表页 UI 状态（M3方案 §3.5 + 用户修正：列表 = 干净货架，行点击进信息页；三点弹层只留重装/删除）。
 * [containers] = 仓库容器流原样投影（默认空表 = 页面空态）；[busyIds] = 各容器动作在飞
 * （防重入按容器隔离，A 在装不拦 B）；[message] = 仓库可读错误（snackbar 一次性消费，成功静默）。
 */
data class LinuxEnvUiState(
    val containers: List<ContainerState> = emptyList(),
    val busyIds: Set<String> = emptySet(),
    val showAddDialog: Boolean = false,
    /** 添加弹窗 URL 框内容：**打开即预填默认官方链接的实体文本**（非 placeholder——换镜像 = 全删再输）。 */
    val addUrl: String = "",
    val addSha256: String = "",
    /** 删除确认弹窗目标（null = 关；三点弹层唯二动作之一，删树 + 删登记）。 */
    val confirmTarget: ContainerInfo? = null,
    val message: String? = null,
    /** 已展示过的后台安装失败容器 id（防同一失败重放；失败文本已在展示时从仓库流清除）。 */
    val reportedFailureIds: Set<String> = emptySet(),
    /** 内置默认容器官方主源链接（添加弹窗预填源；本机 ABI 未适配 = ""）。 */
    val defaultUrl: String = "",
) {
    /** 添加弹窗可提交 = 框里有文本（预填即有；无隐式回退——所见即所添加）。 */
    val canAdd: Boolean get() = addUrl.isNotBlank()
}
