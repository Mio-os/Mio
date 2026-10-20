package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.WorkEnv
import kotlinx.coroutines.flow.Flow

/**
 * 工作区仓库（建/改名/删 + 列表流；接口在此，实现在 core:workenv 模块）。
 * 工作区与助手是软引用关系（[com.mine.minechat.core.model.Assistant.workenvId]）：
 * 删工作区不级联改助手列，工具调用时查不到即报「已删除，请重新绑定」（对齐 [KnowledgeBaseRepository] 先例）。
 * 存储 = 文件系统即真相（meta.json），无 Room 桶；meta 损坏 = [getById] 返回 null（列表跳过）。
 */
interface WorkEnvRepository {
    /** 全部工作区，createdAt 倒排（新在上）。 */
    val workEnvs: Flow<List<WorkEnv>>

    suspend fun getById(id: String): WorkEnv?

    /** 新建工作区（id = UUID；默认名由调用方给，重名不拦——id 才是身份）。 */
    suspend fun create(name: String): WorkEnv

    suspend fun rename(id: String, name: String)

    /** 改绑容器（写 meta.rootfsId，M3-D6）：`''` = 跟随默认容器；不校验目标在装（悬空 = shell 前置可读错误）。 */
    suspend fun setRootfsId(id: String, rootfsId: String)

    /** 当前绑定的容器 id（meta.rootfsId；工作区不存在/损坏 = null）。 */
    suspend fun getRootfsId(id: String): String?

    /** 递归删 `envs/<id>/` 整目录；不回清任何助手的绑定列。 */
    suspend fun delete(id: String)
}
