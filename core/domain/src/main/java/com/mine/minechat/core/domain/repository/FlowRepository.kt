package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.FlowGraph
import kotlinx.coroutines.flow.Flow

// 流程图资产仓库（接口在 domain，实现在 repository）
// 死引用口径：flowId 指向已删行按「未绑定」处理，不炸、不静默换默认，读侧过滤
interface FlowRepository {

    // 全部流程图（更新时间倒序；坏 payload 行跳过并记 W）
    val flows: Flow<List<FlowGraph>>

    suspend fun getById(id: String): FlowGraph?

    // 新建或整包保存（id 已存在 = 覆盖；id 为空串时由实现侧生成）
    suspend fun save(graph: FlowGraph)

    suspend fun delete(id: String)
}
