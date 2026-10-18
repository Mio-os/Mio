package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.AssistantDao
import com.mine.minechat.core.database.dao.ModelDao
import com.mine.minechat.core.database.dao.ProviderDao
import com.mine.minechat.core.database.entity.AssistantEntity
import com.mine.minechat.core.database.entity.ModelEntity
import com.mine.minechat.core.database.entity.ProviderEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * 删模型 / 删提供商 → 助手侧悬空软引用清扫的测试脚手架（[OrphanModelRefTest] 用）。
 *
 * ⚠ 沿用 [FakeMessageDao] 的第一原则：**宁可过度忠实地实现危险行为，也不要为了测试好过而阉割它。**
 * 本文件里三处刻意的「过度忠实」：
 *  1. [FakeProviderDao.delete] 复刻 `ON DELETE CASCADE` —— 删提供商要真把它名下的模型行干掉
 *     （否则「删提供商 → 助手引用悬空」这个场景在测试里根本不会发生，断言永远为真）；
 *  2. [FakeAssistantDao.clearOrphanModelRefs] 按**模型表现状**判悬空，而不是按调用方递进来的 id 列表 ——
 *     真 SQL 是 `NOT IN (SELECT id FROM model)`，与「删了哪个」无关；写成 id 列表就测不到「先删行再清扫」的顺序；
 *  3. 清扫写回的「未配置」取值与生产写入路径逐字一致（[ModelDao] 侧 `model_id` → NULL、`compress_model_id` → `""`），
 *     见 `Mappers` 的 `modelId.ifBlank { null }` / `compressModelId` 直传 —— 值写歪了，UI 判空逻辑会跟着歪。
 */
internal class FakeModelDao(initial: List<ModelEntity> = emptyList()) : ModelDao {

    val rows: MutableList<ModelEntity> = initial.toMutableList()

    override fun observeAll(): Flow<List<ModelEntity>> = flowOf(rows.toList())

    override suspend fun getByProvider(providerId: String): List<ModelEntity> =
        rows.filter { it.providerId == providerId }.sortedBy { it.displayName }

    override suspend fun getById(id: String): ModelEntity? = rows.firstOrNull { it.id == id }

    override suspend fun findIdByWire(providerId: String, wireId: String): String? =
        rows.firstOrNull { it.providerId == providerId && it.wireId == wireId }?.id

    override suspend fun upsert(model: ModelEntity) {
        val i = rows.indexOfFirst { it.id == model.id }
        if (i >= 0) rows[i] = model else rows.add(model)
    }

    override suspend fun deleteById(id: String) {
        rows.removeAll { it.id == id }
    }
}

/** 内存版 [ProviderDao]：只实现删除路径用到的方法；[delete] 带模型级联（见文件头第 1 条）。 */
internal class FakeProviderDao(
    initial: List<ProviderEntity> = emptyList(),
    private val models: FakeModelDao,
) : ProviderDao {

    val rows: MutableList<ProviderEntity> = initial.toMutableList()

    override fun observeAll(): Flow<List<ProviderEntity>> = flowOf(rows.toList())

    override suspend fun getById(id: String): ProviderEntity? = rows.firstOrNull { it.id == id }

    override suspend fun upsert(provider: ProviderEntity) {
        val i = rows.indexOfFirst { it.id == provider.id }
        if (i >= 0) rows[i] = provider else rows.add(provider)
    }

    override suspend fun delete(provider: ProviderEntity) {
        rows.removeAll { it.id == provider.id }
        models.rows.removeAll { it.providerId == provider.id } // = 实体上那条 onDelete = CASCADE
    }

    override suspend fun updateSortOrder(id: String, sortOrder: Int) {
        val i = rows.indexOfFirst { it.id == id }
        if (i >= 0) rows[i] = rows[i].copy(sortOrder = sortOrder)
    }

    override suspend fun maxSortOrder(): Int? = rows.maxOfOrNull { it.sortOrder }
}

/**
 * 内存版 [AssistantDao]：只实现清扫路径用到的方法。
 * 悬空判定与 `NOT IN (SELECT id FROM model)` 同义 —— 认**模型表现状**（见文件头第 2 条）。
 */
internal class FakeAssistantDao(private val models: FakeModelDao) : AssistantDao {

    val rows: MutableList<AssistantEntity> = mutableListOf()

    override fun observeAll(): Flow<List<AssistantEntity>> = flowOf(rows.toList())

    override suspend fun getAll(): List<AssistantEntity> = rows.toList()

    override suspend fun getById(id: String): AssistantEntity? = rows.firstOrNull { it.id == id }

    override suspend fun upsert(assistant: AssistantEntity) {
        val i = rows.indexOfFirst { it.id == assistant.id }
        if (i >= 0) rows[i] = assistant else rows.add(assistant)
    }

    override suspend fun delete(assistant: AssistantEntity) {
        rows.removeAll { it.id == assistant.id }
    }

    override suspend fun clearOrphanModelRefs(): Int =
        clearOrphanModelId() + clearOrphanCompressModelId() + clearOrphanImageModelId()

    override suspend fun clearOrphanModelId(): Int {
        val live = models.rows.mapTo(HashSet()) { it.id }
        var n = 0
        rows.replaceAll { row ->
            val ref = row.modelId
            if (ref.isNullOrEmpty() || ref in live) row else row.copy(modelId = null).also { n++ }
        }
        return n
    }

    override suspend fun clearOrphanCompressModelId(): Int {
        val live = models.rows.mapTo(HashSet()) { it.id }
        var n = 0
        rows.replaceAll { row ->
            val ref = row.compressModelId
            if (ref.isEmpty() || ref in live) row else row.copy(compressModelId = "").also { n++ }
        }
        return n
    }

    override suspend fun clearOrphanImageModelId(): Int {
        val live = models.rows.mapTo(HashSet()) { it.id }
        var n = 0
        rows.replaceAll { row ->
            val ref = row.imageModelId
            if (ref.isEmpty() || ref in live) row else row.copy(imageModelId = "").also { n++ }
        }
        return n
    }
}

/** 助手行工厂：只有软引用三列与测试相关，其余取实体默认值。 */
internal fun assistantRow(
    id: String,
    modelId: String? = null,
    compressModelId: String = "",
    imageModelId: String = "",
): AssistantEntity = AssistantEntity(
    id = id,
    name = "助手$id",
    avatar = "",
    systemPrompt = "",
    modelId = modelId,
    compressModelId = compressModelId,
    imageModelId = imageModelId,
)

internal fun modelRow(id: String, providerId: String = "p1"): ModelEntity =
    ModelEntity(id = id, displayName = "模型$id", providerId = providerId)

internal fun providerRow(id: String, sortOrder: Int = 0): ProviderEntity =
    ProviderEntity(id = id, name = "提供商$id", type = "OpenAI", sortOrder = sortOrder)