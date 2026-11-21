package com.mine.minechat.core.memory.di

import androidx.room.Room
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.memory.db.MemoryDatabase
import com.mine.minechat.core.memory.store.MemoryRepositoryImpl
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

// 记忆模块装配（独立桶 memory.db + domain 两接口实现），destructive 清库为预览期有意口径。
val memoryModule = module {
    single {
        Room.databaseBuilder(androidContext(), MemoryDatabase::class.java, "memory.db")
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()
    }
    single { get<MemoryDatabase>().memoryFileDao() }
    single { get<MemoryDatabase>().memoryChangeDao() }
    single { MemoryRepositoryImpl(get(), get()) }
    single<MemoryRepository> { get<MemoryRepositoryImpl>() }
    single { com.mine.minechat.core.memory.tool.MemoryToolRuns(get(), get(), get(), get()) }
    single<com.mine.minechat.core.domain.automation.AutomationWindowEffects> { get<com.mine.minechat.core.memory.tool.MemoryToolRuns>() }

}
