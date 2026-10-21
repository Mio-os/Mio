package com.mine.minechat.core.subagent.di

import androidx.room.Room
import com.mine.minechat.core.domain.repository.SubagentSessionRepository
import com.mine.minechat.core.subagent.SubagentSessionRepositoryImpl
import com.mine.minechat.core.subagent.dao.SubagentMessageDao
import com.mine.minechat.core.subagent.dao.SubagentSessionDao
import com.mine.minechat.core.subagent.db.SubagentDatabase
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

// 子代理会话桶装配（独立桶 subagent.db + domain 接口实现）。
// destructive 有意为之：预览期口径，与 knowledge.db / memory.db 同款（bump = 子代理历史清零，事前预告）。
val subagentModule = module {
    single {
        Room.databaseBuilder(androidContext(), SubagentDatabase::class.java, "subagent.db")
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()
    }
    single<SubagentSessionDao> { get<SubagentDatabase>().subagentSessionDao() }
    single<SubagentMessageDao> { get<SubagentDatabase>().subagentMessageDao() }
    single<SubagentSessionRepository> { SubagentSessionRepositoryImpl(get(), get()) }
}
