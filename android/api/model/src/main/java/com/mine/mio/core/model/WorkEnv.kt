package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 工作区读取上限（字节）：domain 接口默认参数与 core:workenv 引擎共用的唯一权威值，超限截断返回
const val WORKENV_READ_MAX_BYTES: Int = 512 * 1024
// 容器挂载根常量（仅 proot 容器路径策略使用）；会话默认工作目录留空 "" 表示跟随当前节点默认目录
const val DEFAULT_WORKSPACE_CWD = "/workspace"

// 工作环境形态：Android proot 容器 / 宿主机受限目录沙箱 / 宿主机直通目录
enum class WorkEnvKind {
    ANDROID_PROOT,
    HOST_SANDBOX,
    HOST_DIRECT,
}

// 工作环境：控制面绑定的执行环境资产，AI 经 workenv_* 显式工具读写与执行，零隐式注入
@Serializable
data class WorkEnv(
    val id: String,
    val name: String,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val kind: WorkEnvKind = WorkEnvKind.ANDROID_PROOT,
    val hostPath: String = "",
)

// 工作区内一个文件/目录条目（列表与搜索结果共用）；relPath 相对工作区根、`/` 分隔
@Serializable
data class WorkEnvFileEntry(
    val name: String,
    val relPath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long = 0L,
    val lastModified: Long = 0L,
)

// 工作区体量快照（详情页「基本信息」与列表页副标题用）
@Serializable
data class WorkEnvStats(
    val fileCount: Int,
    val totalBytes: Long,
)

// 文本读取结果：超限时头部截断，truncated = true 且 totalBytes 报全量字节数
@Serializable
data class WorkEnvFileText(
    val text: String,
    val truncated: Boolean = false,
    val totalBytes: Long = 0L,
    // 二进制文件：文本面为空、不可当文本渲染；UI 改走导出 + ACTION_VIEW 交系统打开
    val binary: Boolean = false,
    // 检测到的编码名（如 "UTF-8" / "GB18030"）：编辑器保存时必须按原编码写回，
    // 否则 GBK 文件会被当成 UTF-8 存成乱码、原内容永久损毁
    val encoding: String = "UTF-8",
)

// 设备能力档案（详情页「能力档案」区展示；CapabilityProbe 真 exec 探测，惰性一次 + 内存缓存）
@Serializable
data class WorkEnvCapability(
    val abi: String,
    val ripgrep: Boolean,
    val toybox: Boolean,
    val detail: String = "",
    val proot: Boolean = false,
    val rootfsStatus: String = "",
    val osName: String = "",
    val shellName: String = "",
    val supportsContainer: Boolean = true,
)

// 宿主机目录选择器：快捷入口根（Android=手机存储/私有目录，Linux=默认工作区/主目录/根，Windows=默认工作区/用户目录/盘符）
@Serializable
data class HostDirectoryRoot(
    val id: String,
    val label: String,
    val path: String,
    val isDefault: Boolean = false,
    val isWorkspace: Boolean = false,
    val accessible: Boolean = true,
)

// 当前节点可达目录根与权限快照（本地 Android 与远端 Linux/Windows 节点通用）
@Serializable
data class HostDirectoryRoots(
    val osName: String = "",
    val defaultPath: String = "",
    val roots: List<HostDirectoryRoot> = emptyList(),
    val hostAccessGranted: Boolean = true,
    val permissionHint: String? = null,
)

// 目录浏览器内的子目录条目
@Serializable
data class HostDirectoryEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean = true,
    val sizeBytes: Long = 0L,
    val hasProjectInstructions: Boolean = false,
    val writable: Boolean = true,
)

// 目录浏览器某路径的列表结果
@Serializable
data class HostDirectoryListing(
    val currentPath: String,
    val parentPath: String? = null,
    val entries: List<HostDirectoryEntry> = emptyList(),
    val canCreate: Boolean = true,
    val error: String? = null,
)
