package com.mine.minechat.core.knowledge.db

import androidx.room.Database
import androidx.room.RoomDatabase
import com.mine.minechat.core.knowledge.dao.KnowledgeBaseDao
import com.mine.minechat.core.knowledge.dao.KnowledgeChunkDao
import com.mine.minechat.core.knowledge.dao.KnowledgeDocumentDao
import com.mine.minechat.core.knowledge.entity.KnowledgeBaseEntity
import com.mine.minechat.core.knowledge.entity.KnowledgeChunkEntity
import com.mine.minechat.core.knowledge.entity.KnowledgeDocumentEntity

// 知识库独立桶 knowledge.db：三表 base/document/chunk，允许 destructive 重建（衍生数据可重算）。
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
