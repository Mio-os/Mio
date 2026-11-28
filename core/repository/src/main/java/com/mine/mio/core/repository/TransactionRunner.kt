package com.mine.mio.core.repository

import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.inWriteTransaction

// 事务边界注入缝：纯 JVM 单测用直通实现驱动真实仓储逻辑，生产走 RoomTransactionRunner
interface TransactionRunner {
    suspend fun <R> run(block: suspend () -> R): R
}

// 生产实现：走 Room KMP 写事务（支持同协程可重入 SAVEPOINT）
class RoomTransactionRunner(private val db: MioDatabase) : TransactionRunner {
    override suspend fun <R> run(block: suspend () -> R): R = db.inWriteTransaction { block() }
}