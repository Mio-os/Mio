package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoots
import com.mine.mio.core.model.WorkEnv
import com.mine.mio.core.model.WorkEnvExtension
import kotlinx.coroutines.flow.Flow

// 工作区仓库：建/改名/删 + 列表流 + 宿主机目录浏览（实现在 core:workenv；文件系统即真相，与助手软引用）
interface WorkEnvRepository {
    // 全部工作区，createdAt 倒排（新在上）
    val workEnvs: Flow<List<WorkEnv>>

    suspend fun getById(id: String): WorkEnv?

    // 新建工作区（id = UUID；重名不拦——id 才是身份）
    suspend fun create(name: String): WorkEnv

    // 新建宿主机工作区（Windows/Linux 绑定真实目录；directAccess=true 表示允许宿主机直通）
    suspend fun createHost(
        name: String,
        hostPath: String,
        directAccess: Boolean = false,
    ): WorkEnv = throw UnsupportedOperationException("当前环境不支持创建宿主机工作区")

    suspend fun rename(id: String, name: String)

    // 递归删 envs/<id>/ 整目录（含容器 rootfs）；不回清助手的绑定列
    suspend fun delete(id: String)

    // M6：读工作区拓展配置（工作区不存在 = null）
    suspend fun extension(id: String): WorkEnvExtension? = null

    // M6：写工作区拓展配置（只动 ext 四字段）
    suspend fun setExtension(id: String, extension: WorkEnvExtension) = Unit

    // 校验并规范化会话输入的逻辑目录，不写工作区配置；id 为空时按当前节点默认宿主机环境解析。
    suspend fun resolveWorkDirectory(id: String, path: String): String? = null

    // 列出当前节点（或已绑定工作区）的可达快捷根目录与默认目录。
    suspend fun browseRoots(workenvId: String = ""): HostDirectoryRoots = HostDirectoryRoots()

    // 列出指定真实目录下的子目录（includeFiles=true 时同时列出文件，供工作区文件浏览器使用）。
    suspend fun listDirectories(
        workenvId: String = "",
        path: String,
        includeFiles: Boolean = false,
    ): HostDirectoryListing = HostDirectoryListing(currentPath = path)

    // 在目录选择面板中于指定父目录下新建子目录，返回新目录规范化路径（失败返回 null）。
    suspend fun createDirectory(workenvId: String = "", parentPath: String, name: String): String? = null
}
