package com.mine.mio.feature.workenv

import androidx.annotation.StringRes
import com.mine.mio.core.model.WorkEnvCapability
import com.mine.mio.core.model.WorkEnvFileEntry
import com.mine.mio.core.model.WorkEnvStats

// 待外部打开的二进制文件：工作区相对路径 + 显示名（导出与拉起由 Screen 侧做）。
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

// 工作环境详情页 UI 状态（配置 / 文件两页签共用；文件页签直通工作区真实目录根 ""）。
data class WorkEnvDetailUiState(
    val envId: String = "",
    val name: String = "",
    val hostPath: String = "",
    val tab: Int = 0,
    // 当前浏览目录（相对工作区真实根目录、`/` 分隔）："" = 工作区根。
    val currentPath: String = "",
    val entries: List<WorkEnvFileEntry> = emptyList(),
    val entriesLoaded: Boolean = false,
    val stats: WorkEnvStats = WorkEnvStats(0, 0L),
    val capability: WorkEnvCapability? = null,
    val createdAt: Long = 0L,
    val preview: WorkEnvPreview? = null,
    val deleteFileTarget: WorkEnvFileEntry? = null,
    @StringRes val errorText: Int? = null,
    val pendingOpenFile: PendingOpenFile? = null,
) {
    val breadcrumb: List<String>
        get() = if (currentPath.isEmpty()) emptyList() else currentPath.split("/")

    val atContainerRoot: Boolean
        get() = currentPath.isEmpty()
}
