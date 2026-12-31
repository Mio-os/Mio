package com.mine.mio.core.model

import kotlinx.serialization.Serializable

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
