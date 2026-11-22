package com.mine.minechat.core.database.di

import android.util.Log
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mine.minechat.core.database.db.MineChatDatabase
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

// Room 数据库 + 16 个 DAO 的 Koin 单例注册；schema 变更走 bump version + 清库重建，不写迁移。
val databaseModule = module {
    single { Room.databaseBuilder(androidContext(), com.mine.minechat.core.database.db.VideoDatabase::class.java, "video.db").build() }
    single { get<com.mine.minechat.core.database.db.VideoDatabase>().tasks() }
    single {
        Room.databaseBuilder(androidContext(), com.mine.minechat.core.database.db.FlowExecutionDatabase::class.java,
            "flow-execution.db").build()
    }
    single {
        Room.databaseBuilder(androidContext(), MineChatDatabase::class.java, "minechat.db")
            .fallbackToDestructiveMigration(dropAllTables = true)
            .addCallback(object : RoomDatabase.Callback() {
                override fun onDestructiveMigration(db: SupportSQLiteDatabase) {
                    Log.i("MineChatDatabase", "重建旧主库，原版本=${db.version}")
                }

                override fun onOpen(db: SupportSQLiteDatabase) {
                    Log.i("MineChatDatabase", "主库已打开，版本=${db.version}")
                }
            })
            .build()
    }
    single { get<MineChatDatabase>().providerDao() }
    single { get<MineChatDatabase>().modelDao() }
    single { get<MineChatDatabase>().assistantDao() }
    single { get<MineChatDatabase>().sessionDao() }
    single { get<MineChatDatabase>().agentConfigDao() }
    single { get<MineChatDatabase>().flowDao() }
    single { get<MineChatDatabase>().runTerminalDao() }
    single { get<MineChatDatabase>().messageDao() }
    single { get<MineChatDatabase>().messagePartDao() }
    single { get<MineChatDatabase>().mcpServerDao() }
    single { get<MineChatDatabase>().presetDao() }
    single { get<MineChatDatabase>().worldBookDao() }
    single { get<MineChatDatabase>().regexScriptDao() }
    single { get<MineChatDatabase>().regexGroupDao() }
    single { get<MineChatDatabase>().automationTaskDao() }
    single { get<MineChatDatabase>().automationRunDao() }
    single { get<MineChatDatabase>().automationRoundCursorDao() }
}