package com.mine.mio.core.knowledge.db

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import com.mine.mio.core.knowledge.dao.KnowledgeBaseDao
import com.mine.mio.core.knowledge.dao.KnowledgeChunkDao
import com.mine.mio.core.knowledge.dao.KnowledgeDocumentDao
import com.mine.mio.core.knowledge.entity.KnowledgeBaseEntity
import com.mine.mio.core.knowledge.entity.KnowledgeChunkEntity
import com.mine.mio.core.knowledge.entity.KnowledgeDocumentEntity
import com.mine.mio.core.knowledge.entity.KnowledgeDocumentSourcePartEntity

// 知识库独立桶 knowledge.db：Beta 1 基线 v1，schema 导出留档，后续升级写正式迁移。
@Database(
    entities = [
        KnowledgeBaseEntity::class,
        KnowledgeDocumentEntity::class,
        KnowledgeChunkEntity::class,
        KnowledgeDocumentSourcePartEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@ConstructedBy(KnowledgeDatabaseConstructor::class)
abstract class KnowledgeDatabase : RoomDatabase() {
    abstract fun knowledgeBaseDao(): KnowledgeBaseDao
    abstract fun knowledgeDocumentDao(): KnowledgeDocumentDao
    abstract fun knowledgeChunkDao(): KnowledgeChunkDao
}

@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object KnowledgeDatabaseConstructor : RoomDatabaseConstructor<KnowledgeDatabase> {
    override fun initialize(): KnowledgeDatabase
}
