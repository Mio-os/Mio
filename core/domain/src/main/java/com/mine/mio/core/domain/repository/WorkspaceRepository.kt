package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.Workspace
import kotlinx.coroutines.flow.Flow

// 工作区仓库：管理侧边栏工作区（名称 + 真实目录路径），与工作环境（容器工具链）完全解耦。
interface WorkspaceRepository {
    // 全部工作区列表（按创建时间排序）
    val workspaces: Flow<List<Workspace>>

    suspend fun getById(id: String): Workspace?

    // 新建工作区（绑定真实目录路径；目录须存在且可读）
    suspend fun create(name: String, path: String): Workspace

    suspend fun rename(id: String, name: String)

    suspend fun updateAvatar(id: String, avatar: String) = Unit

    // 删除工作区登记（绝不删除磁盘上的真实目录）
    suspend fun delete(id: String)
}
