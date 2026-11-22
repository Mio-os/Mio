package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.MessageDao
import com.mine.mio.core.domain.session.HistoryMessage
import com.mine.mio.core.domain.session.HistoryMessages
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged

class RoomHistoryMessages(private val dao: MessageDao) : HistoryMessages {
    override fun observe(id: String) = dao.observeHistory(id).distinctUntilChanged().map { rows ->
        rows.map { HistoryMessage(it.id, it.role, it.time, it.ended, it.preview, it.input, it.output,
            it.requests, it.modelMs, it.toolMs, it.firstSum, it.firstCount) }
    }
}
