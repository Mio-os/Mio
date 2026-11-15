package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.core.model.WorkEnvExtension
import kotlinx.coroutines.flow.Flow

// 工作区仓库：建/改名/删 + 列表流（实现在 core:workenv；文件系统即真相，与助手软引用）
interface WorkEnvRepository {
    // 全部工作区，createdAt 倒排（新在上）
    val workEnvs: Flow<List<WorkEnv>>

    suspend fun getById(id: String): WorkEnv?

    // 新建工作区（id = UUID；重名不拦——id 才是身份）
    suspend fun create(name: String): WorkEnv

    suspend fun rename(id: String, name: String)

    // 递归删 envs/<id>/ 整目录（含容器 rootfs）；不回清助手的绑定列
    suspend fun delete(id: String)

    // M6：读工作区拓展配置（工作区不存在 = null）
    suspend fun extension(id: String): WorkEnvExtension? = null

    // M6：写工作区拓展配置（只动 ext 四字段）
    suspend fun setExtension(id: String, extension: WorkEnvExtension) = Unit

    // null 恢复私有项目根；外部拓展配置独立保存。
    suspend fun setProjectDirectory(id: String, directory: String?): Boolean = false

    suspend fun projectCwd(id: String): String? = getById(id)?.let { "/workspace" }
}
