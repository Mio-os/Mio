package com.mine.mio.feature.workenv

import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoots
import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.WorkEnv
import com.mine.mio.core.model.WorkEnvStats

// 列表条目：实体 + 体量快照；statsLoaded 标记统计是否算完（卡片先出、占位后补）。
data class WorkEnvSummary(
    val workEnv: WorkEnv,
    val stats: WorkEnvStats = WorkEnvStats(0, 0L),
    val statsLoaded: Boolean = false,
)

// 工作环境列表页 UI 状态（顶部 Android 共享容器卡 + 工作区列表 + 新建目录选择）。
data class WorkEnvUiState(
    val summaries: List<WorkEnvSummary> = emptyList(),
    val loaded: Boolean = true,
    val showCreateDialog: Boolean = false,
    val createName: String = "",
    val createHostPath: String = "",
    val createError: String? = null,
    val showDirectoryPicker: Boolean = false,
    val directoryRoots: HostDirectoryRoots = HostDirectoryRoots(),
    val directoryListing: HostDirectoryListing? = null,
    val directoryLoading: Boolean = false,
    val deleteTarget: WorkEnvSummary? = null,
    // Android 共享容器工具链状态（Linux/Windows 宿主机 supportsContainer=false 时隐藏）
    val supportsContainer: Boolean = false,
    val containerStatus: LinuxEnvStatus = LinuxEnvStatus.NotInstalled,
    val containerPath: String = "",
    val containerBusy: Boolean = false,
    val containerError: String? = null,
    val showInstallDialog: Boolean = false,
    val installUrl: String = "",
    val installIsReinstall: Boolean = false,
) {
    val canCreate: Boolean get() = createName.isNotBlank()
    val containerReady: Boolean get() = containerStatus is LinuxEnvStatus.Installed
    val containerInstalling: Boolean
        get() = containerStatus is LinuxEnvStatus.Downloading || containerStatus is LinuxEnvStatus.Extracting
}
