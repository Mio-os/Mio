package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.RunTerminalDao
import com.mine.minechat.core.database.dao.SessionDao
import com.mine.minechat.core.database.entity.RunTerminalEntity
import com.mine.minechat.core.domain.session.RunTerminalRepository
import com.mine.minechat.core.domain.session.StoredRunTerminal

class RunTerminalRepositoryImpl(
    private val runs: RunTerminalDao,
    private val sessions: SessionDao,
    private val tx: TransactionRunner,
) : RunTerminalRepository {
    override suspend fun load() = runs.load().map { StoredRunTerminal(it.runId, it.sessionId, it.state, it.payload) }

    override suspend fun state(runId: String) = runs.state(runId)

    override suspend fun commit(record: StoredRunTerminal, reply: (suspend () -> Unit)?): Boolean = tx.run {
        if (reply == null && sessions.getById(record.sessionId) == null) return@run false
        reply?.invoke()
        runs.insert(RunTerminalEntity(record.runId, record.sessionId, record.state, record.payload))
        true
    }
}
