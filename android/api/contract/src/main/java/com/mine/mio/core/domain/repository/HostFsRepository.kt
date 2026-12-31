package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoots

// 宿主机目录浏览仓库：与 Linux 容器完全解耦，面向工作区目录选择与文件浏览
interface HostFsRepository {
    // 列出当前节点（或已绑定工作区）的可达快捷根目录与默认目录。
    suspend fun browseRoots(workspaceId: String = ""): HostDirectoryRoots = HostDirectoryRoots()

    // 列出指定真实目录下的子目录（includeFiles=true 时同时列出文件，供工作区文件浏览器使用）。
    suspend fun listDirectories(
        workspaceId: String = "",
        path: String,
        includeFiles: Boolean = false,
    ): HostDirectoryListing = HostDirectoryListing(currentPath = path)

    // 在目录选择面板中于指定父目录下新建子目录，返回新目录规范化路径（失败返回 null）。
    suspend fun createDirectory(workspaceId: String = "", parentPath: String, name: String): String? = null

    // 按当前节点默认工作区规范化目录路径。
    suspend fun resolveDefaultDirectory(path: String): String? = null
}
