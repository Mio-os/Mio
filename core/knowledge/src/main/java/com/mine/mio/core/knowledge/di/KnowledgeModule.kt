package com.mine.mio.core.knowledge.di

import android.system.ErrnoException
import android.system.Os
import androidx.room.Room
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.KnowledgeIndexRepository
import com.mine.mio.core.knowledge.KnowledgeBaseRepositoryImpl
import com.mine.mio.core.knowledge.KnowledgeIndexRepositoryImpl
import com.mine.mio.core.knowledge.db.KnowledgeDatabase
import com.mine.mio.core.knowledge.search.KnowledgeFtsIndex
import com.mine.mio.core.knowledge.search.ann.AnnIndexStore
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module
import java.io.File

// 知识库模块装配（独立桶 knowledge.db + domain 两接口实现；Embedding/Rerank 客户端在 core:network 的 networkModule）。
// knowledge.db 按预览期策略升版重建。
val knowledgeModule = module {
    single {
        Room.databaseBuilder(androidContext(), KnowledgeDatabase::class.java, "knowledge.db")
            .fallbackToDestructiveMigration(dropAllTables = true)
            .addCallback(KnowledgeFtsIndex.callback())
            .build()
    }
    single { get<KnowledgeDatabase>().knowledgeBaseDao() }
    single { get<KnowledgeDatabase>().knowledgeDocumentDao() }
    single { get<KnowledgeDatabase>().knowledgeChunkDao() }
    single {
        val context = androidContext()
        val databaseFile = context.getDatabasePath("knowledge.db")
        AnnIndexStore(File(context.cacheDir, "knowledge-ann"), databaseIdentity = {
            try {
                val stat = Os.stat(databaseFile.absolutePath)
                "${stat.st_dev}-${stat.st_ino}"
            } catch (_: ErrnoException) {
                null
            }
        })
    }
    single<KnowledgeBaseRepository> { KnowledgeBaseRepositoryImpl(get(), get()) }
    single<KnowledgeIndexRepository> { KnowledgeIndexRepositoryImpl(get(), get(), get(), get(), get(), get()) }
}
