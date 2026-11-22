package com.mine.mio.core.database.di

import android.util.Log
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mine.mio.core.database.db.MioDatabase
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

// Room 数据库 + 16 个 DAO 的 Koin 单例注册；schema 变更走 bump version + 清库重建，不写迁移。
val databaseModule = module {
    single { Room.databaseBuilder(androidContext(), com.mine.mio.core.database.db.VideoDatabase::class.java, "video.db").build() }
    single { get<com.mine.mio.core.database.db.VideoDatabase>().tasks() }
    single {
        Room.databaseBuilder(androidContext(), com.mine.mio.core.database.db.FlowExecutionDatabase::class.java,
            "flow-execution.db").build()
    }
    single {
        Room.databaseBuilder(androidContext(), MioDatabase::class.java, "mio.db")
            .fallbackToDestructiveMigration(dropAllTables = true)
            .addCallback(object : RoomDatabase.Callback() {
                override fun onDestructiveMigration(db: SupportSQLiteDatabase) {
                    Log.i("MioDatabase", "重建旧主库，原版本=${db.version}")
                }

                override fun onOpen(db: SupportSQLiteDatabase) {
                    Log.i("MioDatabase", "主库已打开，版本=${db.version}")
                }
            })
            .build()
    }
    single { get<MioDatabase>().providerDao() }
    single { get<MioDatabase>().modelDao() }
    single { get<MioDatabase>().assistantDao() }
    single { get<MioDatabase>().sessionDao() }
    single { get<MioDatabase>().agentConfigDao() }
    single { get<MioDatabase>().flowDao() }
    single { get<MioDatabase>().runTerminalDao() }
    single { get<MioDatabase>().messageDao() }
    single { get<MioDatabase>().messagePartDao() }
    single { get<MioDatabase>().mcpServerDao() }
    single { get<MioDatabase>().presetDao() }
    single { get<MioDatabase>().worldBookDao() }
    single { get<MioDatabase>().regexScriptDao() }
    single { get<MioDatabase>().regexGroupDao() }
    single { get<MioDatabase>().automationTaskDao() }
    single { get<MioDatabase>().automationRunDao() }
    single { get<MioDatabase>().automationRoundCursorDao() }
}