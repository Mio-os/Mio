package com.mine.minechat.core.repository

import androidx.room.withTransaction
import com.mine.minechat.core.database.dao.AssistantDao
import com.mine.minechat.core.database.dao.AssistantRefDao
import com.mine.minechat.core.database.db.MineChatDatabase
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.AttachmentRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.util.UUID

/**
 * 助手仓库实现。
 *
 * ST 组装管线绑定（见 design/功能/ST组装管线/方案.md §3）：
 *  - preset_id / world_book_enabled / regex_enabled 是 assistant 表列，随实体读写；
 *  - referencedWorldBookIds / referencedRegexScriptIds 是连接表（assistant_world_book / assistant_regex_script）
 *    维护的「助手引用了哪些全局项」，[getById] 时回填、[upsert] 时整组同步。
 *
 * 列表流 [assistants] 为轻量摘要（不含两个引用 id 列表）；[getById] 返回含引用 id 的完整聚合。
 * 因此**编辑助手前应先 [getById] 拿到完整对象再改**，避免用流里的摘要对象 upsert 把引用清空。
 */
class AssistantRepositoryImpl(
    private val assistantDao: AssistantDao,
    private val assistantRefDao: AssistantRefDao,
    private val db: MineChatDatabase,
    private val attachments: AttachmentRepository,
) : AssistantRepository {

    // 夜十四（冷启开场白原文一帧闪，真机 4 次冷启 1 次漏定罪）：原冷流 → chat 层收集器首帧必空表 ⇒
    // 显示宏指纹缺助手名分量，与皮快照提升条目的真值指纹错配 ⇒ L2 未命中 ⇒ 原文先上屏一帧。
    // 改 stateIn 热流（Eagerly：仓构造即开查，发射大大提前）+ 同步快照口（首帧 initial 直读真值，
    // 对齐 ProfileMirror/PreferenceMirror 先例）。热流还让多收集点共享一次 Room 查询。
    private val shareScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val shared = assistantDao.observeAll().map { list -> list.map { it.toDomain() } }
        .stateIn(shareScope, SharingStarted.Eagerly, emptyList())

    override val assistants: Flow<List<Assistant>> = shared

    override fun assistantsSnapshot(): List<Assistant> = shared.value

    /** 直查库真值（绕过 Flow 的 invalidation 延迟，语义见接口 KDoc——首启兜底等「写后立读」专用）。 */
    override suspend fun assistantsNow(): List<Assistant> = assistantDao.getAll().map { it.toDomain() }

    override suspend fun getById(id: String): Assistant? {
        val entity = assistantDao.getById(id) ?: return null
        return entity.toDomain(
            referencedWorldBookIds = assistantRefDao.getWorldBookIds(id),
            referencedRegexScriptIds = assistantRefDao.getRegexScriptIds(id),
        )
    }

    override suspend fun upsert(assistant: Assistant) {
        // 更新时保留原排序/创建时间，只刷新更新时间；同事务内同步两张引用连接表（整组替换）。
        val now = System.currentTimeMillis()
        db.withTransaction {
            val existing = assistantDao.getById(assistant.id)
            assistantDao.upsert(
                assistant.toEntity(
                    sortOrder = existing?.sortOrder ?: 0,
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                )
            )
            assistantRefDao.replaceWorldBookRefs(assistant.id, assistant.referencedWorldBookIds)
            assistantRefDao.replaceRegexScriptRefs(assistant.id, assistant.referencedRegexScriptIds)
        }
    }

    override suspend fun delete(id: String) {
        // 删助手 FK 级联清掉：其私有世界书/正则、两张引用连接行、其会话树。
        assistantDao.getById(id)?.let { assistantDao.delete(it) }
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
