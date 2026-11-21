package com.mine.minechat.core.knowledge.db

import androidx.room.Database
import androidx.room.RoomDatabase
import com.mine.minechat.core.knowledge.dao.KnowledgeBaseDao
import com.mine.minechat.core.knowledge.dao.KnowledgeChunkDao
import com.mine.minechat.core.knowledge.dao.KnowledgeDocumentDao
import com.mine.minechat.core.knowledge.entity.KnowledgeBaseEntity
import com.mine.minechat.core.knowledge.entity.KnowledgeChunkEntity
import com.mine.minechat.core.knowledge.entity.KnowledgeDocumentEntity

import com.mine.minechat.core.knowledge.entity.KnowledgeDocumentSourcePartEntity

// 知识库独立桶 knowledge.db，按预览期策略升版重建。
@Database(
    entities = [
        KnowledgeBaseEntity::class,
        KnowledgeDocumentEntity::class,
        KnowledgeChunkEntity::class,
        KnowledgeDocumentSourcePartEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class KnowledgeDatabase : RoomDatabase() {
    abstract fun knowledgeBaseDao(): KnowledgeBaseDao
    abstract fun knowledgeDocumentDao(): KnowledgeDocumentDao
    abstract fun knowledgeChunkDao(): KnowledgeChunkDao
}
