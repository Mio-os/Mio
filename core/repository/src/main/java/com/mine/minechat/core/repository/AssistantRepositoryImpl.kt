package com.mine.minechat.core.repository

import androidx.room.withTransaction
import com.mine.minechat.core.database.db.MineChatDatabase
import com.mine.minechat.core.database.dao.AssistantDao
import com.mine.minechat.core.database.dao.AssistantRefDao
import com.mine.minechat.core.database.dao.ConfigSnapshotDao
import com.mine.minechat.core.database.entity.AssistantEntity
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.AttachmentRepository
import com.mine.minechat.core.domain.repository.ConfigRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ConfigScope
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.SYSTEM_ASSISTANT_ID
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

// 助手仓库实现：配置住 config_snapshot(scope=ASSISTANT)，读 = 实体+配置行合成，写 = 同事务两表
// 列表流是轻量摘要（不含引用 id 列表）；编辑前先 getById 拿完整对象再 upsert
class AssistantRepositoryImpl(
    private val assistantDao: AssistantDao,
    private val assistantRefDao: AssistantRefDao,
    private val configDao: ConfigSnapshotDao,
    // 全局种子：新建助手物化默认配置用
    private val configRepo: ConfigRepository,
    private val db: MineChatDatabase,
    private val attachments: AttachmentRepository,
) : AssistantRepository {

    // stateIn 热流 + 同步快照口：首帧直读真值，多收集点共享一次查询；系统代理不出列表
    private val shareScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // 配置住独立表：与配置行合流订阅，改配置才触发流重发
    private val shared = combine(
        assistantDao.observeAll(),
        configDao.observeByScope(ConfigScope.ASSISTANT.name),
    ) { rows, configRows ->
        val configs = configRows.associate { it.ownerId to it.toSessionConfig() }
        rows.filter { it.id != SYSTEM_ASSISTANT_ID }.map { it.toDomain(config = configs[it.id]) }
    }.stateIn(shareScope, SharingStarted.Eagerly, emptyList())

    override val assistants: Flow<List<Assistant>> = shared

    override fun assistantsSnapshot(): List<Assistant> = shared.value.filter { it.id != SYSTEM_ASSISTANT_ID }

    // 直查库真值（绕过 Flow 的 invalidation 延迟），供「写后立读」场景；系统代理不出列表
    override suspend fun assistantsNow(): List<Assistant> = withContext(Dispatchers.IO) {
        val configs = configDao.listByScope(ConfigScope.ASSISTANT.name).associate { it.ownerId to it.toSessionConfig() }
        assistantDao.getAll().filter { it.id != SYSTEM_ASSISTANT_ID }.map { it.toDomain(config = configs[it.id]) }
    }

    override suspend fun getById(id: String): Assistant? {
        val entity = assistantDao.getById(id) ?: return null
        return entity.toDomain(
            config = configDao.get(ConfigScope.ASSISTANT.name, id)?.toSessionConfig(),
            referencedWorldBookIds = assistantRefDao.getWorldBookIds(id),
            referencedRegexScriptIds = assistantRefDao.getRegexScriptIds(id),
        )
    }

    override suspend fun upsert(assistant: Assistant) {
        // 更新时保留原排序/创建时间，只刷新更新时间；同事务内同步两张引用连接表（整组替换）。
        val now = System.currentTimeMillis()
        db.withTransaction {
            val existing = assistantDao.getById(assistant.id)
            // 新建助手且带入的是出厂默认配置时，从全局种子物化；种子的 chatModelId 一并带入
            val target = if (existing == null && assistant.toConfigPayload() == SessionConfig()) {
                val global = configRepo.global()
                SessionConfig.applyTo(global, assistant).let { seeded ->
                    if (global.chatModelId.isNotBlank()) seeded.copy(modelId = global.chatModelId) else seeded
                }
            } else {
                assistant
            }
            assistantDao.upsert(
                target.toEntity(
                    sortOrder = existing?.sortOrder ?: 0,
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                )
            )
            assistantRefDao.replaceWorldBookRefs(target.id, target.referencedWorldBookIds)
            assistantRefDao.replaceRegexScriptRefs(target.id, target.referencedRegexScriptIds)
            // 配置行：只在 payload 真变化时写（列表/模型类改动不重复写整包）；
            // memoryAuto 非助手列所有 → 从现行保留（upsert 不冲掉 updateAssistantConfig 的写）
            val owned = target.toConfigPayload()
            val preserved = configDao.get(ConfigScope.ASSISTANT.name, target.id)?.toSessionConfig()?.memoryAuto
            val payload = owned.copy(memoryAuto = preserved).toConfigRow(ConfigScope.ASSISTANT, target.id, now)
            val current = configDao.get(ConfigScope.ASSISTANT.name, target.id)?.payload
            if (current != payload.payload) configDao.upsert(payload)
        }
    }

    override suspend fun delete(id: String) {
        // 系统代理 = 框架事务公共锚，不可删
        check(id != SYSTEM_ASSISTANT_ID) { "系统代理不可删除" }
        // 删助手：FK 级联清掉私有世界书/正则、引用连接行与会话树；附件文件交给差集清扫
        assistantDao.getById(id)?.let { assistantDao.delete(it) }
        configDao.delete(ConfigScope.ASSISTANT.name, id)
        attachments.sweepOrphans()
    }

    // 助手级配置行（缺行走出厂默认）
    override suspend fun assistantConfig(id: String): SessionConfig =
        configDao.get(ConfigScope.ASSISTANT.name, id)?.toSessionConfig() ?: SessionConfig()

    // 助手级配置行读-改-写一跳；同值早退不落库
    override suspend fun updateAssistantConfig(id: String, transform: (SessionConfig) -> SessionConfig) {
        val current = configDao.get(ConfigScope.ASSISTANT.name, id)?.toSessionConfig() ?: SessionConfig()
        val next = transform(current)
        if (next == current) return
        configDao.upsert(next.toConfigRow(ConfigScope.ASSISTANT, id, System.currentTimeMillis()))
    }

    override suspend fun copy(id: String): Assistant? {
        // 取完整源（含引用 id），副本沿用同一批全局引用；私有项不随副本深拷贝
        val source = getById(id) ?: return null
        val copy = source.copy(
            id = UUID.randomUUID().toString(),
            name = "${source.name}（副本）",
        )
        upsert(copy)
        return copy
    }
}
