package com.mine.mio.feature.workenv

import androidx.annotation.StringRes
import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.WorkEnvCapability
import com.mine.mio.core.model.WorkEnvFileEntry
import com.mine.mio.core.model.WorkEnvStats

// 待外部打开的二进制文件：容器内相对路径 + 显示名（导出与拉起由 Screen 侧做）。
data class PendingOpenFile(
    val relPath: String,
    val displayName: String,
)

// 文件预览弹层数据（readText 结果 + 文件名）。
data class WorkEnvPreview(
    val fileName: String,
    val text: String,
    val truncated: Boolean = false,
    val totalBytes: Long = 0L,
    val binary: Boolean = false,
)

// 工作环境详情页 UI 状态（配置 / 文件两页签共用；文件页签仅展示该工作环境自身容器内部 rootfs 文件）。
data class WorkEnvDetailUiState(
    val envId: String = "",
    val name: String = "",
    val tab: Int = 0,
    // 当前浏览目录（相对容器自身根目录、`/` 分隔）："" = 容器根 `/`
    val currentPath: String = "",
    val entries: List<WorkEnvFileEntry> = emptyList(),
    val entriesLoaded: Boolean = false,
    val stats: WorkEnvStats = WorkEnvStats(0, 0L),
    val capability: WorkEnvCapability? = null,
    val createdAt: Long = 0L,
    val containerStatus: LinuxEnvStatus = LinuxEnvStatus.NotInstalled,
    val containerPath: String = "",
    val containerBusy: Boolean = false,
    val containerError: String? = null,
    val showInstallDialog: Boolean = false,
    val installUrl: String = "",
    val installIsReinstall: Boolean = false,
    val preview: WorkEnvPreview? = null,
    val deleteFileTarget: WorkEnvFileEntry? = null,
    @StringRes val errorText: Int? = null,
    val pendingOpenFile: PendingOpenFile? = null,
) {
    val breadcrumb: List<String>
        get() = if (currentPath.isEmpty()) emptyList() else currentPath.split("/")

    val atContainerRoot: Boolean
        get() = currentPath.isEmpty()

    val containerReady: Boolean
        get() = containerStatus is LinuxEnvStatus.Installed

    val containerInstalling: Boolean
        get() = containerStatus is LinuxEnvStatus.Downloading || containerStatus is LinuxEnvStatus.Extracting
}
