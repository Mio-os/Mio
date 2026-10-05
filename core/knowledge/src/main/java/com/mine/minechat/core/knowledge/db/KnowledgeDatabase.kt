package com.mine.minechat.core.knowledge.db

import androidx.room.Database
import androidx.room.RoomDatabase
import com.mine.minechat.core.knowledge.dao.KnowledgeBaseDao
import com.mine.minechat.core.knowledge.dao.KnowledgeChunkDao
import com.mine.minechat.core.knowledge.dao.KnowledgeDocumentDao
import com.mine.minechat.core.knowledge.entity.KnowledgeBaseEntity
import com.mine.minechat.core.knowledge.entity.KnowledgeChunkEntity
import com.mine.minechat.core.knowledge.entity.KnowledgeDocumentEntity

/**
 * 知识库独立桶 `knowledge.db`（方案 v3.1 §6.1，与主库 minechat.db 平级隔离）：
 * 三表 = `knowledge_base`（库+检索配置）/ `knowledge_document`（文档登记）/ `knowledge_chunk`（块+向量 BLOB）。
 * **允许 destructive 重建**（衍生数据可重算：文本已在块里，向量可再 embed），与主库增量 Migration 铁律不同轨；
 * 助手绑定列 knowledge_base_id 在主库（v15→v16 增量迁移），跨桶只存 id 软引用、无 FK。
 */
@Database(
    entities = [
        KnowledgeBaseEntity::class,
        KnowledgeDocumentEntity::class,
        KnowledgeChunkEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class KnowledgeDatabase : RoomDatabase() {
    abstract fun knowledgeBaseDao(): KnowledgeBaseDao
    abstract fun knowledgeDocumentDao(): KnowledgeDocumentDao
    abstract fun knowledgeChunkDao(): KnowledgeChunkDao
}
