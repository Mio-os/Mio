package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.AssistantDao
import com.mine.minechat.core.database.dao.ModelDao
import com.mine.minechat.core.database.dao.ProviderDao
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ProviderKind
import com.mine.minechat.core.domain.repository.ModelRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.util.UUID

class ModelRepositoryImpl(
    private val modelDao: ModelDao,
    private val providerDao: ProviderDao,
    // 清扫悬空软引用要的助手 DAO：删模型时同事务清掉指向它的助手引用
    private val assistantDao: AssistantDao,
    // 事务边界：删除与清扫不可分离
    private val tx: TransactionRunner,
) : ModelRepository {

    // providerName 只是展示字段，身份定位走 provider_id；
    // providers 参与 combine：拖动排序只改 provider 表，需由它触发流重发
    private val shareScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val shared = combine(modelDao.observeAll(), providerDao.observeAll()) { models, providers ->
        val nameById = providers.associate { it.id to it.name }
        val orderById = providers.withIndex().associate { (i, p) -> p.id to i }
        models
            .map { it to orderById[it.providerId] }           // 挂上提供商顺序（防御性重排）
            .sortedWith(compareBy({ it.second ?: Int.MAX_VALUE }, { it.first.displayName }))
            .map { (entity, _) -> entity.toDomain(nameById[entity.providerId].orEmpty()) }
    }.stateIn(shareScope, SharingStarted.Eagerly, emptyList())

    override val models: Flow<List<ModelInfo>> = shared

    override fun modelsSnapshot(): List<ModelInfo> = shared.value

    override suspend fun getById(id: String): ModelInfo? {
        val entity = modelDao.getById(id) ?: return null
        val providerName = providerDao.getById(entity.providerId)?.name.orEmpty()
        return entity.toDomain(providerName)
    }

    override suspend fun getByProvider(providerId: String): List<ModelInfo> {
        val providerName = providerDao.getById(providerId)?.name.orEmpty()
        return modelDao.getByProvider(providerId).map { it.toDomain(providerName) }
    }

    override suspend fun upsert(model: ModelInfo) {
        // 归属提供商必须已存在（FK 兜底，静默返回而非崩溃）
        if (model.providerId.isBlank()) return
        val provider = providerDao.getById(model.providerId) ?: return
        // 种类守卫：MODEL 渠道只接聊天/嵌入/图像/重排，VOICE 渠道只接 TTS/ASR
        val kind = runCatching { ProviderKind.valueOf(provider.kind) }.getOrDefault(ProviderKind.MODEL)
        require(kind.allows(model.type)) {
            "模型类型 ${model.type} 不能挂到 ${kind.name} 类提供商（${provider.name}）"
        }
        // id 空 = 新挂载：同提供商同 wire 已有行则复用其主键更新，否则铸新 UUID；id 非空 = 按主键覆盖
        val id = model.id.ifBlank {
            modelDao.findIdByWire(model.providerId, model.wireId) ?: UUID.randomUUID().toString()
        }
        // capability_config 暂无编辑入口：编辑时 incoming 为空一律保留旧值
        val existing = modelDao.getById(id)
        val capabilityConfig = model.capabilityConfig.ifBlank { existing?.capabilityConfig.orEmpty() }
        modelDao.upsert(model.copy(id = id, capabilityConfig = capabilityConfig).toEntity())
    }

    // 删模型 + 同事务清扫指到它的助手软引用（引用列无 FK，必须与删除原子）
    override suspend fun delete(id: String) {
        tx.run {
            modelDao.deleteById(id)
            assistantDao.clearOrphanModelRefs()
        }
    }
}
