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

// 知识库独立桶 knowledge.db，按预览期策略升版重建。
@Database(
    entities = [
        KnowledgeBaseEntity::class,
        KnowledgeDocumentEntity::class,
        KnowledgeChunkEntity::class,
        KnowledgeDocumentSourcePartEntity::class,
    ],
    version = 2,
    exportSchema = false,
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
