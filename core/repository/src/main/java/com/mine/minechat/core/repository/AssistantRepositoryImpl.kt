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

/**
 * 助手仓库实现。
 *
 * **配置层表（2026-10-26 v42）**：助手的 18 个配置键已从 `assistant` 表迁到
 * `config_snapshot(scope = ASSISTANT, owner_id = assistant.id)`，`assistant` 表只剩身份/内容 +
 * `modelId` + background 三件。领域侧 [Assistant] 的这 18 个字段是**投影**：
 *  - 读：实体 + 配置行合成（列表整层一次取齐，不做逐助手 N+1；两个引用 id 列表仍取自连接表）；
 *  - 写：[upsert] 同事务写实体 + **仅当 payload 变化时**写配置行（模型/标题这类行内改动不重复写）；
 *  - 删：级联清 `(ASSISTANT, id)` 配置行。
 *
 * 列表流 [assistants] 为轻量摘要（不含两个引用 id 列表）；[getById] 返回含引用 id 的完整聚合。
 * 因此**编辑助手前应先 [getById] 拿到完整对象再改**，避免用流里的摘要对象 upsert 把引用清空。
 */
class AssistantRepositoryImpl(
    private val assistantDao: AssistantDao,
    private val assistantRefDao: AssistantRefDao,
    private val configDao: ConfigSnapshotDao,
    /** 全局种子（新建助手物化用；见 [upsert]）。 */
    private val configRepo: ConfigRepository,
    private val db: MineChatDatabase,
    private val attachments: AttachmentRepository,
) : AssistantRepository {

    // 夜十四（冷启开场白原文一帧闪，真机 4 次冷启 1 次漏定罪）：原冷流 → chat 层收集器首帧必空表 ⇒
    // 显示宏指纹缺助手名分量，与皮快照提升条目的真值指纹错配 ⇒ L2 未命中 ⇒ 原文先上屏一帧。
    // 改 stateIn 热流（Eagerly：仓构造即开查，发射大大提前）+ 同步快照口（首帧 initial 直读真值，
    // 对齐 ProfileMirror/PreferenceMirror 先例）。热流还让多收集点共享一次 Room 查询。
    private val shareScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // v42：配置住独立表 ⇒ 必须与配置行**合流**订阅，否则助手页改了配置、流不重发（UI 不刷新）
    private val shared = combine(
        assistantDao.observeAll(),
        configDao.observeByScope(ConfigScope.ASSISTANT.name),
    ) { rows, configRows ->
        val configs = configRows.associate { it.ownerId to it.toSessionConfig() }
        rows.map { it.toDomain(config = configs[it.id]) }
    }.stateIn(shareScope, SharingStarted.Eagerly, emptyList())

    override val assistants: Flow<List<Assistant>> = shared

    override fun assistantsSnapshot(): List<Assistant> = shared.value

    /** 直查库真值（绕过 Flow 的 invalidation 延迟，语义见接口 KDoc——首启兜底等「写后立读」专用）。 */
    override suspend fun assistantsNow(): List<Assistant> = withContext(Dispatchers.IO) {
        val configs = configDao.listByScope(ConfigScope.ASSISTANT.name).associate { it.ownerId to it.toSessionConfig() }
        assistantDao.getAll().map { it.toDomain(config = configs[it.id]) }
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
            // **新建助手从全局种子物化**（v43，用户拍板「全局 = 助手创建时的默认配置」）：
            // 只在「建行 + 带进来的是出厂默认配置」时套全局——显式带配置的创建（副本/以后的自定义新建）
            // 保留自己的值；副本若源就是默认配置则继承全局，与「新建即全局」口径一致。
            // 全局默认聊天模型（2026-10-27）：种子 `chatModelId` 非空 ⇒ 一并物化进 assistant.modelId；
            // 空 = 未设，保持「新建不指定模型」的现状。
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
            // 配置行：只在 payload 真变化时写（列表/模型类改动不重复写整包）
            val payload = target.toConfigPayload().toConfigRow(ConfigScope.ASSISTANT, target.id, now)
            val current = configDao.get(ConfigScope.ASSISTANT.name, target.id)?.payload
            if (current != payload.payload) configDao.upsert(payload)
        }
    }

    override suspend fun delete(id: String) {
        // 删助手 FK 级联清掉：其私有世界书/正则、两张引用连接行、其会话树。
        assistantDao.getById(id)?.let { assistantDao.delete(it) }
        configDao.delete(ConfigScope.ASSISTANT.name, id)
        // 会话树连同其消息行一并级联消失，附件文件不随之消失（性能债务 #7）→ 差集清扫兜底
        attachments.sweepOrphans()
    }

    override suspend fun copy(id: String): Assistant? {
        // 用 getById 取完整源（含引用 id），副本沿用同一批全局引用；私有项归源助手，不随副本深拷贝。
        val source = getById(id) ?: return null
        val copy = source.copy(
            id = UUID.randomUUID().toString(),
            name = "${source.name}（副本）",
        )
        upsert(copy)
        return copy
    }
}
