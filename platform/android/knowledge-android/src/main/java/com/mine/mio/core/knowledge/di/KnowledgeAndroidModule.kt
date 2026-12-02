package com.mine.mio.core.knowledge.di

import androidx.room.Room
import com.mine.mio.core.knowledge.db.KnowledgeDatabase
import com.mine.mio.core.knowledge.search.ann.USearchEngine
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module

// Android 知识库装配：打开原 knowledge.db 路径并注入 USearchEngine（NDK JNI）。
val knowledgeModule: Module = knowledgeCoreModule(
    builder = {
        val ctx = androidContext().applicationContext
        Room.databaseBuilder<KnowledgeDatabase>(ctx, ctx.getDatabasePath("knowledge.db").absolutePath)
    },
    cacheDir = { androidContext().cacheDir },
    databaseFile = { androidContext().getDatabasePath("knowledge.db") },
    annEngine = { USearchEngine },
)
