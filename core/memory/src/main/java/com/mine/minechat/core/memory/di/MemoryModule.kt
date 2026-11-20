package com.mine.minechat.core.memory.di

import androidx.room.Room
import com.mine.minechat.core.domain.automation.AutomationRoundsCounter
import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.SessionTurnService
import com.mine.minechat.core.memory.dao.MemoryFileDao
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.dao.MemoryRunDao
import com.mine.minechat.core.memory.db.MemoryDatabase
import com.mine.minechat.core.memory.consolidate.MemoryConsolidator
import com.mine.minechat.core.memory.consolidate.MemoryConsolidationSchedulerImpl
import com.mine.minechat.core.memory.store.MemoryRepositoryImpl
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

// 记忆模块装配（独立桶 memory.db + domain 两接口实现），destructive 清库为预览期有意口径。
// 2026-11-09 v2：调度判据退役——调度器只剩执行体；Rounds 评估数据源以 AutomationRoundsCounter 别名暴露。
val memoryModule = module {
    single {
        Room.databaseBuilder(androidContext(), MemoryDatabase::class.java, "memory.db")
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()
    }
    single { get<MemoryDatabase>().memoryFileDao() }
    single { get<MemoryDatabase>().memoryProgressDao() }
    single { get<MemoryDatabase>().memoryRunDao() }
    single { get<MemoryDatabase>().memoryChangeDao() }
    single { MemoryRepositoryImpl(get(), get(), get(), get()) }
    single<MemoryRepository> { get<MemoryRepositoryImpl>() }
    single { com.mine.minechat.core.memory.tool.MemoryToolRuns(get(), get(), get(), get()) }
    single<com.mine.minechat.core.domain.automation.AutomationWindowEffects> { get<com.mine.minechat.core.memory.tool.MemoryToolRuns>() }
    // 沉淀整理器（派发统一：真 fork + SessionTurnService 主管线）。⚠ turns 必须 Lazy 断构造环：
    // SessionTurnService → HeadlessTurnRunner → ChatGenerationHost →（构造期）ToolCatalog → AgentRunTool(turns)
    // 回到 SessionTurnService；eager 解析会在冷启动把半成品的 ChatGenerationHost 拉进环 → StackOverflow。
    single {
        val koin = getKoin()
        MemoryConsolidator(
            memoryRepo = get(),
            progressDao = get(),
            messageRepo = get(),
            forkRepo = get(),
            sessionRepo = get(),
            assistantRepo = get(),
            modelRepo = get(),
            providerRepo = get(),
            streamRepo = get(),
            turns = lazy { koin.get<SessionTurnService>() },
            automation = get(),
            runs = get(),
            config = get(),
            presets = get(),
            journal = get(),
        )
    }
    single {
        MemoryConsolidationSchedulerImpl(
            consolidator = get(), runDao = get(), sessionRepo = get(),
        )
    }
    single<MemoryConsolidationScheduler> { get<MemoryConsolidationSchedulerImpl>() }
    // Rounds 触发器评估数据源（编排器消费面；同一实现体，窄口暴露）
    single<AutomationRoundsCounter> { get<MemoryConsolidationSchedulerImpl>() }
}
