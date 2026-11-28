package com.mine.mio.core.memory.di

import androidx.room.Room
import com.mine.mio.core.memory.db.MemoryDatabase
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module

// Android 记忆独立桶 memory.db 装配（沿用原 getDatabasePath，零存量数据破坏）。
val memoryModule: Module = memoryCoreModule(
    builder = {
        val ctx = androidContext().applicationContext
        Room.databaseBuilder<MemoryDatabase>(ctx, ctx.getDatabasePath("memory.db").absolutePath)
    },
)
