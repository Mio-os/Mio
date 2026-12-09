package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.AgentConfigDao
import com.mine.mio.core.database.dao.AssistantDao
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.inWriteTransaction
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.DEFAULT_ASSISTANT_ID
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

// 助手仓库实现：纯角色卡元数据 CRUD（身份/头像/六项卡字段/备用开场白），不再持有运行期配置。
class AssistantRepositoryImpl(
    private val assistantDao: AssistantDao,
    private val configDao: AgentConfigDao,
    private val db: MioDatabase,
    private val attachments: AttachmentRepository,
    private val imageCleaner: PrivateImageCleaner? = null,
) : AssistantRepository {

    private val shareScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val shared = assistantDao.observeAll()
        .map { rows -> rows.map { it.toDomain() } }
        .stateIn(shareScope, SharingStarted.Eagerly, emptyList())

    override val assistants: Flow<List<Assistant>> = shared

    override fun assistantsSnapshot(): List<Assistant> = shared.value

    override suspend fun assistantsNow(): List<Assistant> =
        assistantDao.getAll().map { it.toDomain() }

    override suspend fun getById(id: String): Assistant? =
        assistantDao.getById(id)?.toDomain()

    override suspend fun upsert(assistant: Assistant) {
        var oldAvatar = ""
        db.inWriteTransaction {
            val now = System.currentTimeMillis()
            val existing = assistantDao.getById(assistant.id)
            oldAvatar = existing?.avatar.orEmpty()
            assistantDao.upsert(assistant.toEntity(existing?.sortOrder ?: 0, existing?.createdAt ?: now, now))
        }
        if (oldAvatar.isNotBlank() && oldAvatar != assistant.avatar) {
            imageCleaner?.deleteIfUnreferenced(oldAvatar)
        }
    }

    override suspend fun delete(id: String) {
        check(id != DEFAULT_ASSISTANT_ID) { "默认助手不可删除（要改请先复制一份）" }
        attachments.retainExistingImages()
        var deletedAvatar = ""
        db.inWriteTransaction {
            assistantDao.getById(id)?.let {
                deletedAvatar = it.avatar
                assistantDao.delete(it)
            }
            configDao.deleteOrphanSessions()
        }
        attachments.sweepOrphans()
        imageCleaner?.deleteIfUnreferenced(deletedAvatar)
    }

    override suspend fun copy(id: String): Assistant? = db.inWriteTransaction {
        val source = assistantDao.getById(id) ?: return@inWriteTransaction null
        val newId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val copy = source.copy(id = newId, name = source.name + "（副本）", createdAt = now, updatedAt = now)
        assistantDao.upsert(copy)
        copy.toDomain()
    }
}
