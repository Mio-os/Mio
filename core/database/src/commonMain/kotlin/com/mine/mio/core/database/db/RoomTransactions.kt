package com.mine.mio.core.database.db

import androidx.room.RoomDatabase
import androidx.room.TransactionScope
import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

// 跨平台 Room 写事务封装：取代 Android 专属的 db.withTransaction { ... }，
// 支持同一 RoomDatabase 协程链内重入嵌套（内层走 SAVEPOINT，外层走 IMMEDIATE 写事务）。
private class ActiveWriteTransaction(
    val db: RoomDatabase,
    val scope: TransactionScope<*>,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ActiveWriteTransaction>
}

suspend fun <R> RoomDatabase.inWriteTransaction(block: suspend () -> R): R {
    val active = currentCoroutineContext()[ActiveWriteTransaction]
    if (active != null && active.db === this) {
        return active.scope.withNestedTransaction { block() }
    }
    return useWriterConnection { transactor ->
        transactor.immediateTransaction {
            val txScope = this
            withContext(ActiveWriteTransaction(this@inWriteTransaction, txScope)) {
                block()
            }
        }
    }
}
