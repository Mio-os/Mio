package com.mine.minechat.core.repository

import androidx.room.withTransaction
import com.mine.minechat.core.database.db.MineChatDatabase
import com.mine.minechat.core.database.dao.AssistantDao
import com.mine.minechat.core.database.dao.AgentConfigDao
import com.mine.minechat.core.database.entity.AssistantEntity
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.AttachmentRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ConfigScope
import com.mine.minechat.core.model.DEFAULT_ASSISTANT_ID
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

// 助手仓库实现：配置住 agent_config(scope=ASSISTANT)，读 = 实体+配置行合成，写 = 同事务两表
// 列表流是轻量摘要（不含引用 id 列表）；编辑前先 getById 拿完整对象再 upsert
class AssistantRepositoryImpl(
    private val assistantDao: AssistantDao,
    private val configDao: AgentConfigDao,
    private val db: MineChatDatabase,
    private val attachments: AttachmentRepository,
) : AssistantRepository {

    // stateIn 热流 + 同步快照口：首帧直读真值，多收集点共享一次查询；系统代理不出列表
    private val shareScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // 配置住独立表：与配置行合流订阅，改配置才触发流重发
    private val shared = combine(
        assistantDao.observeAll(),
        configDao.observeByScope(ConfigScope.ASSISTANT.name),
        configDao.observe(ConfigScope.GLOBAL.name, ""),
    ) { rows, configRows, global ->
        val configs = configRows.associateBy { it.ownerId }
        val base = global.globalConfig()
        rows.filter { it.id != SYSTEM_ASSISTANT_ID }.map { it.toDomain(configs[it.id]?.resolve(base)?.values ?: base.values) }
    }.stateIn(shareScope, SharingStarted.Eagerly, emptyList())

    override val assistants: Flow<List<Assistant>> = shared

    override fun assistantsSnapshot(): List<Assistant> = shared.value

    override suspend fun assistantsNow(): List<Assistant> = db.withTransaction {
        val base = configDao.get(ConfigScope.GLOBAL.name, "").globalConfig()
        val configs = configDao.listByScope(ConfigScope.ASSISTANT.name).associateBy { it.ownerId }
        assistantDao.getAll().filter { it.id != SYSTEM_ASSISTANT_ID }.map {
            it.toDomain(configs[it.id]?.resolve(base)?.values ?: base.values)
        }
    }

    override suspend fun getById(id: String): Assistant? = db.withTransaction {
        assistantDao.getById(id)?.toDomain(configDao.assistantBaseline(id).values)
    }

    override suspend fun upsert(assistant: Assistant) {
        db.withTransaction {
            val now = System.currentTimeMillis()
            val existing = assistantDao.getById(assistant.id)
            val current = if (existing == null) SessionConfig() else configDao.assistantBaseline(assistant.id).values
            assistantDao.upsert(assistant.toEntity(existing?.sortOrder ?: 0, existing?.createdAt ?: now, now))
            saveConfig(assistant.id, current, SessionConfig.of(assistant))
        }
    }

    override suspend fun delete(id: String) {
        // 系统代理 = 框架事务公共锚，不可删
        check(id != SYSTEM_ASSISTANT_ID) { "系统代理不可删除" }
        // 内置默认助手 = UI 不给删除入口（列表三点菜单不渲染）⇒ 逻辑层同口径挡死：
        // 会话按 id 可达（AI 工具/内部调用），关系闸不能只住在 UI 菜单里
        check(id != DEFAULT_ASSISTANT_ID) { "默认助手不可删除（要改请先复制一份）" }
        // 删助手：FK 级联清掉私有世界书/正则、引用连接行与会话树；附件文件交给差集清扫
        attachments.retainExistingImages()
        db.withTransaction {
            assistantDao.getById(id)?.let { assistantDao.delete(it) }
            configDao.delete(ConfigScope.ASSISTANT.name, id)
            configDao.deleteOrphanSessions()
        }
        attachments.sweepOrphans()
    }

    override suspend fun assistantConfig(id: String): SessionConfig = configDao.assistantBaseline(id).values

    override suspend fun updateAssistantConfig(id: String, transform: (SessionConfig) -> SessionConfig) {
        db.withTransaction {
            if (assistantDao.getById(id) == null) return@withTransaction
            val current = configDao.assistantBaseline(id).values
            saveConfig(id, current, transform(current))
        }
    }

    private suspend fun saveConfig(id: String, current: SessionConfig, next: SessionConfig) {
        val row = configDao.get(ConfigScope.ASSISTANT.name, id) ?: configRow(ConfigScope.ASSISTANT, id)
        val patched = row.patch(current, next)
        if (patched != row) configDao.upsert(patched)
    }

    override suspend fun copy(id: String): Assistant? = db.withTransaction {
        val source = assistantDao.getById(id) ?: return@withTransaction null
        val sourceConfig = configDao.get(ConfigScope.ASSISTANT.name, id)
        val effective = configDao.assistantBaseline(id).values
        val newId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val copy = source.copy(id = newId, name = source.name + "（副本）", createdAt = now, updatedAt = now)
        val shared = effective.copy(
            worldBookGroupIds = effective.worldBookGroupIds.filterNot { db.worldBookDao().getById(it)?.ownerAssistantId != null },
            regexGroupIds = effective.regexGroupIds.filterNot { db.regexGroupDao().getById(it)?.ownerAssistantId != null },
        )
        val seed = sourceConfig?.copy(ownerId = newId, updatedAt = now) ?: configRow(ConfigScope.ASSISTANT, newId)
        val config = seed.patch(effective, shared)
        assistantDao.upsert(copy)
        if (sourceConfig != null || config != seed) configDao.upsert(config)
        copy.toDomain(shared)
    }
}
