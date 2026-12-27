package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.ProjectSkillFileContent
import com.mine.mio.core.model.ProjectSkillStatus
import com.mine.mio.core.model.Workspace
import com.mine.mio.core.model.WorkspaceHooksStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

// 工作区仓库：管理侧边栏工作区（名称 + 真实目录路径），与工作环境（容器工具链）完全解耦。
interface WorkspaceRepository {
    // 全部工作区列表（按创建时间排序）
    val workspaces: Flow<List<Workspace>>

    // 项目技能零信任状态单调版本号（WORKSPACE/SKILLS 失效、信任或撤销时递增，避免等值列表被 StateFlow 折叠）
    val projectSkillsRevision: Flow<Long> get() = emptyFlow()

    suspend fun getById(id: String): Workspace?

    // 新建工作区（绑定真实目录路径；目录须存在且可读）
    suspend fun create(name: String, path: String): Workspace

    suspend fun rename(id: String, name: String)

    suspend fun updateAvatar(id: String, avatar: String) = Unit

    // 删除工作区登记（绝不删除磁盘上的真实目录）
    suspend fun delete(id: String)

    // 检查工作区 `.mio/hooks.json` 零信任状态与 SHA-256 指纹
    suspend fun inspectHooks(workspaceId: String): WorkspaceHooksStatus =
        WorkspaceHooksStatus(workspaceId = workspaceId, exists = false, trusted = false)

    // 显式信任当前工作区 `.mio/hooks.json` 指纹
    suspend fun trustHooks(workspaceId: String, sha256: String? = null): WorkspaceHooksStatus =
        throw UnsupportedOperationException("当前节点不支持工作区钩子信任管理")

    // 撤销当前工作区 `.mio/hooks.json` 信任
    suspend fun revokeHooks(workspaceId: String): Boolean = false

    // 扫描工作区项目技能（.agents/skills、skills、.mio/skills）的零信任状态与内容预览
    suspend fun inspectProjectSkills(workspaceId: String): List<ProjectSkillStatus> = emptyList()

    // 只读查看项目技能目录内的完整 SKILL.md 或附属文件源码（用于零信任审核）
    suspend fun readProjectSkillFile(workspaceId: String, path: String, file: String): ProjectSkillFileContent =
        throw UnsupportedOperationException("当前节点不支持读取项目技能文件")

    // 显式信任指定项目技能整包指纹
    suspend fun trustProjectSkill(workspaceId: String, path: String, sha256: String? = null): ProjectSkillStatus? =
        throw UnsupportedOperationException("当前节点不支持项目技能信任管理")

    // 撤销指定项目技能的信任记录
    suspend fun revokeProjectSkill(workspaceId: String, path: String): Boolean = false
}
