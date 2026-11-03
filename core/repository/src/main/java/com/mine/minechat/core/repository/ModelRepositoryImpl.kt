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
    /** 清扫悬空软引用要的助手 DAO：模型没了，指向它的助手引用必须同事务清掉。 */
    private val assistantDao: AssistantDao,
    /** 事务边界（生产装配点传 [RoomTransactionRunner]）：删除与清扫不可分离，见 [delete]。 */
    private val tx: TransactionRunner,
) : ModelRepository {

    // providerName 只是展示字段（品牌图标/分组头），身份定位一律走实体里的 provider_id（FK 直传）。
    // 顺序：modelDao.observeAll 已按 provider.sort_order 分组 + 组内模型名字母序（对齐提供商页拖拽顺序）；
    // providers 也参与 combine——拖动排序只改 provider 表，需由它触发重发，否则顺序变化不刷新。
    // 夜十四：stateIn 热流 + 同步快照口（冷启宏指纹模型名分量不闪空，见 AssistantRepositoryImpl 注记）。
    private val shareScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val shared = combine(modelDao.observeAll(), providerDao.observeAll()) { models, providers ->
        val nameById = providers.associate { it.id to it.name }
        val orderById = providers.withIndex().associate { (i, p) -> p.id to i }
        models
            .map { it to orderById[it.providerId] }           // 挂上提供商顺序（DAO 已排序，此处防御性重排）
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
        // 归属提供商必须已存在（FK 兜底，这里先挡一道给出静默返回而非崩溃）
        if (model.providerId.isBlank()) return
        val provider = providerDao.getById(model.providerId) ?: return
        // 种类守卫：MODEL 提供商只接 聊天/嵌入/图像/重排，VOICE 渠道只接 TTS/ASR。
        // 语音页写模型走 VoiceProfilesRepository（直接写 DAO），不经此口，故不会误伤。
        val kind = runCatching { ProviderKind.valueOf(provider.kind) }.getOrDefault(ProviderKind.MODEL)
        require(kind.allows(model.type)) {
            "模型类型 ${model.type} 不能挂到 ${kind.name} 类提供商（${provider.name}）"
        }
        // id 空 = 新挂载（远端目录/手填表单）：同提供商同 wire 已有行 → 复用其主键更新；否则铸新 UUID。
        // id 非空 = 编辑既有行，按主键覆盖。存量行主键是旧 wire 名，照旧有效，不重铸。
        val id = model.id.ifBlank {
            modelDao.findIdByWire(model.providerId, model.wireId) ?: UUID.randomUUID().toString()
        }
        // capability_config 暂无编辑入口（语音/生图参数由各自页面写）：编辑既有行时 incoming 为空
        // 一律保留旧值，避免「在提供商页改个名字把音色/格式清空」。
        val existing = modelDao.getById(id)
        val capabilityConfig = model.capabilityConfig.ifBlank { existing?.capabilityConfig.orEmpty() }
        modelDao.upsert(model.copy(id = id, capabilityConfig = capabilityConfig).toEntity())
    }

    /**
     * 删模型 + **同事务**清扫指到它的助手软引用。
     *
     * 两个引用列（`assistant.model_id` / `compress_model_id`）无 FK，级联帮不上忙，只能显式清：
     * 不清就留下「id 有值但查不到行」的悬空态，助手页胶囊（按行查）说「未选择」、
     * 压缩可用性判据（按 id 判空）说「已配置」，两处各说各话。
     *
     * 同事务的理由：删完但清扫失败 = 悬空态落库；清扫完但删失败 = 引用被清而模型还在（用户白丢配置）。
     * 两种半成品都比「一起失败」难收拾，故二者必须原子。
     */
    override suspend fun delete(id: String) {
        tx.run {
            modelDao.deleteById(id)
            assistantDao.clearOrphanModelRefs()
        }
    }
}
