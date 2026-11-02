package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.FlowDao
import com.mine.minechat.core.database.entity.FlowEntity
import com.mine.minechat.core.domain.repository.FlowRepository
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.log.MineLog
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

/** 编解码用独立 Json 实例（ignoreUnknownKeys：模型加键后旧 payload 仍可读）。 */
private val FlowJson = Json { ignoreUnknownKeys = true }

/** 实体 ↔ 领域：payload 整包 JSON 单一真相（坏 JSON = null + 记 W，绝不静默换默认值）。 */
internal fun FlowEntity.toFlowGraph(): FlowGraph? = runCatching {
    FlowJson.decodeFromString(FlowGraph.serializer(), payload)
}.getOrElse {
    MineLog.w("Flow", "流程图 $id 的 payload 坏 JSON，按不存在处理：${it.message}")
    null
}

internal fun FlowGraph.toEntity(createdAt: Long): FlowEntity = FlowEntity(
    id = id,
    payload = FlowJson.encodeToString(FlowGraph.serializer(), this),
    createdAt = createdAt,
    updatedAt = System.currentTimeMillis(),
)

/**
 * 流程图仓库实现（#65 M0）：Room `flow` 表 CRUD；新建（id 空）由本侧生成 UUID v4。
 * 领域模型整包序列化进 payload，列表流解码展示（资产量级小，全量解码无压力）。
 */
class FlowRepositoryImpl(
    private val dao: FlowDao,
) : FlowRepository {

    override val flows: Flow<List<FlowGraph>> = dao.observeAll().map { rows ->
        rows.mapNotNull { it.toFlowGraph() }
    }

    override suspend fun getById(id: String): FlowGraph? = dao.getById(id)?.toFlowGraph()

    override suspend fun save(graph: FlowGraph) {
        val fixed = if (graph.id.isBlank()) graph.copy(id = UUID.randomUUID().toString()) else graph
        val createdAt = dao.getById(fixed.id)?.createdAt ?: System.currentTimeMillis()
        dao.upsert(fixed.toEntity(createdAt))
    }

    override suspend fun delete(id: String) {
        dao.deleteById(id)
    }
}
