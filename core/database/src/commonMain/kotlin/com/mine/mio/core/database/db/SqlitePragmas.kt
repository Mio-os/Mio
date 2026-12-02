package com.mine.mio.core.database.db

import androidx.room.RoomDatabase
import androidx.sqlite.SQLiteConnection

// 跨平台统一 SQLite 运行参数（Android / Windows / Linux 共用）：
// - foreign_keys = ON：强制外键约束与级联删除；
// - journal_mode = WAL + synchronous = NORMAL：兼顾崩溃安全与步级增量落库延迟；
// - busy_timeout = 5000：避免多端 Server / 后台自动化 / 前台流式并发写撞 SQLITE_BUSY。
internal fun applyStandardPragmas(connection: SQLiteConnection) {
    connection.prepare("PRAGMA foreign_keys = ON").use { it.step() }
    connection.prepare("PRAGMA journal_mode = WAL").use { it.step() }
    connection.prepare("PRAGMA synchronous = NORMAL").use { it.step() }
    connection.prepare("PRAGMA busy_timeout = 5000").use { it.step() }
}

internal fun standardPragmaCallback(
    onOpenLog: ((SQLiteConnection) -> Unit)? = null,
    onDestructiveLog: ((SQLiteConnection) -> Unit)? = null,
): RoomDatabase.Callback = object : RoomDatabase.Callback() {
    override fun onOpen(connection: SQLiteConnection) {
        applyStandardPragmas(connection)
        onOpenLog?.invoke(connection)
    }

    override fun onDestructiveMigration(connection: SQLiteConnection) {
        onDestructiveLog?.invoke(connection)
    }
}
