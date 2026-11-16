package com.mine.minechat.core.knowledge.di

import androidx.room.Room
import com.mine.minechat.core.domain.repository.KnowledgeBaseRepository
import com.mine.minechat.core.domain.repository.KnowledgeIndexRepository
import com.mine.minechat.core.knowledge.KnowledgeBaseRepositoryImpl
import com.mine.minechat.core.knowledge.KnowledgeIndexRepositoryImpl
import com.mine.minechat.core.knowledge.db.KnowledgeDatabase
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

// 知识库模块装配（独立桶 knowledge.db + domain 两接口实现；Embedding/Rerank 客户端在 core:network 的 networkModule）。
// knowledge.db 按预览期策略升版重建。
val knowledgeModule = module {
    single {
        Room.databaseBuilder(androidContext(), KnowledgeDatabase::class.java, "knowledge.db")
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()
    }
    single { get<KnowledgeDatabase>().knowledgeBaseDao() }
    single { get<KnowledgeDatabase>().knowledgeDocumentDao() }
    single { get<KnowledgeDatabase>().knowledgeChunkDao() }
    single<KnowledgeBaseRepository> { KnowledgeBaseRepositoryImpl(get()) }
    single<KnowledgeIndexRepository> { KnowledgeIndexRepositoryImpl(get(), get(), get(), get(), get()) }
}
