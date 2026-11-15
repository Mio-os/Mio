package com.mine.minechat.feature.workenv

import androidx.annotation.StringRes
import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.model.WorkEnvCapability
import com.mine.minechat.core.model.WorkEnvFileEntry
import com.mine.minechat.core.model.WorkEnvStats

// 待外部打开的二进制文件：容器内视图路径 + 显示名（导出与拉起由 Screen 侧做）。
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
    // 二进制文件：文本面为空，绝不当文本渲染。
    val binary: Boolean = false,
)

// 工作环境详情页 UI 状态（配置 / 文件两页签共用；一个工作区一个容器）。

// 真实数据区在容器视图里的路径（proot -b files/:/workspace）。
internal const val CONTAINER_WORKSPACE = "workspace"

data class WorkEnvDetailUiState(
    val envId: String = "",
    val name: String = "",
    val tab: Int = 0,
    // 当前浏览目录（容器视角、`/` 分隔）："" = 容器根，默认 "workspace" = 真实数据区。
    val currentPath: String = CONTAINER_WORKSPACE,
    val entries: List<WorkEnvFileEntry> = emptyList(),
    val stats: WorkEnvStats = WorkEnvStats(0, 0L),
    val capability: WorkEnvCapability? = null,
    val createdAt: Long = 0L,
    val preview: WorkEnvPreview? = null,
    val deleteFileTarget: WorkEnvFileEntry? = null,
    // 本区容器状态（五态，唯一容器）。
    val containerStatus: LinuxEnvStatus = LinuxEnvStatus.NotInstalled,
    // 本区容器落盘绝对路径（「配置」页展示）。
    val containerPath: String = "",
    // 安装/卸载动作在飞（防重入）。
    val containerBusy: Boolean = false,
    // 容器动作失败文本（展示一次后清除）。
    val containerError: String? = null,
    // 安装弹窗是否打开 + 链接输入内容（预填官方链接，可改）。
    val showInstallDialog: Boolean = false,
    val installUrl: String = "",
    // 本次弹窗是「重装」还是「首次安装」（只影响标题）。
    val installIsReinstall: Boolean = false,
    // 一次性失败提示文案资源（展示后清除；null = 无提示）。
    @StringRes val errorText: Int? = null,
    // 工作区拓展：全文件访问开关（用户意图；真实授权看 allFilesGranted）。
    val extensionGlobal: Boolean = false,
    // 原生 Android shell（危险模式；仅全局 + 无子集时有效）。
    val extensionNativeShell: Boolean = false,
    // 子集真实路径（空 = 不限定）。
    val extensionPath: String = "",
    val projectDirectory: String = "",
    val projectAvailable: Boolean = true,
    // SAF 授权 URI。
    val extensionTreeUri: String = "",
    // 系统全文件权限当前是否真的授予（回页/回前台复核）。
    val allFilesGranted: Boolean = false,
    // 待外部打开的二进制文件：已导出到缓存，等 UI 拉 ACTION_VIEW；一次性，消费后清空。
    val pendingOpenFile: PendingOpenFile? = null,
) {
    // 面包屑段（currentPath 按 `/` 拆；空 = 在容器根）。
    val breadcrumb: List<String>
        get() = if (currentPath.isEmpty()) emptyList() else currentPath.split("/")

    // 是否停在容器根（根没有上一级）。
    val atContainerRoot: Boolean
        get() = currentPath.isEmpty()

    // 容器已就位 = Installed；未装/装中/损坏一律 false。
    val containerReady: Boolean
        get() = containerStatus is LinuxEnvStatus.Installed

    // 安装进行中（下载/解压），UI 显示进度而非安装按钮。
    val containerInstalling: Boolean
        get() = containerStatus is LinuxEnvStatus.Downloading || containerStatus is LinuxEnvStatus.Extracting

    // 拓展是否生效（有全局或子集）。
    val extensionActive: Boolean
        get() = extensionGlobal || extensionPath.isNotBlank()

    // 原生 shell 可用：全文件已授权 + 全局 + 未限定子集。
    val extensionNativeUsable: Boolean
        get() = allFilesGranted && extensionGlobal && extensionPath.isBlank()
}
