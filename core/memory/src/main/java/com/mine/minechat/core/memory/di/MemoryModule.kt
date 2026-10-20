package com.mine.minechat.core.memory.di

import androidx.room.Room
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.memory.dao.MemoryFileDao
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.dao.MemoryRunDao
import com.mine.minechat.core.memory.dao.MemorySceneDao
import com.mine.minechat.core.memory.db.MemoryDatabase
import com.mine.minechat.core.memory.consolidate.MemoryConsolidator
import com.mine.minechat.core.memory.consolidate.MemoryConsolidationSchedulerImpl
import com.mine.minechat.core.memory.store.MemoryRepositoryImpl
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

// 记忆模块装配（独立桶 memory.db + domain 两接口实现；方案 D2）。
// destructive 有意为之：预览期口径，与 knowledge.db 同款（bump = 记忆清零，事前预告；v2 = 加 memory_runs）。
// Consolidator / Scheduler 的依赖（流式 + 各仓库）全部经 Koin 类型解析——core:memory 只依赖 domain 接口。
val memoryModule = module {
    single {
        Room.databaseBuilder(androidContext(), MemoryDatabase::class.java, "memory.db")
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()
    }
    single { get<MemoryDatabase>().memoryFileDao() }
    single { get<MemoryDatabase>().memorySceneDao() }
    single { get<MemoryDatabase>().memoryProgressDao() }
    single { get<MemoryDatabase>().memoryRunDao() }
    single<MemoryRepository> { MemoryRepositoryImpl(get(), get(), get(), get()) }
    single {
        MemoryConsolidator(
            memoryRepo = get(),
            progressDao = get(),
            messageRepo = get(),
            sessionRepo = get(),
            assistantRepo = get(),
            modelRepo = get(),
            providerRepo = get(),
            streamRepo = get(),
        )
    }
    single<MemoryConsolidationScheduler> {
        MemoryConsolidationSchedulerImpl(
            consolidator = get(),
            selection = get(),
            messageRepo = get(),
            progressDao = get(),
            runDao = get(),
            sessionRepo = get(),
        )
    }
}
