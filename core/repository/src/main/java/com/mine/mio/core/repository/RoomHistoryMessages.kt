package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.MessageDao
import com.mine.mio.core.domain.session.HistoryMessage
import com.mine.mio.core.domain.session.HistoryMessages
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class RoomHistoryMessages(private val dao: MessageDao) : HistoryMessages {
    override fun observe(id: String) = dao.observeHistory(id).distinctUntilChanged().map { rows ->
        rows.map { row ->
            val stats = decodeMessageStatsPayload(row.statsJson)
            HistoryMessage(
                id = row.id,
                role = row.role,
                time = row.time,
                ended = row.ended,
                preview = row.preview,
                input = stats?.promptTokens,
                output = stats?.completionTokens,
                requests = stats?.requestCount,
                modelMs = stats?.modelTimeMs,
                toolMs = stats?.toolTimeMs,
                firstSum = stats?.ttftSumMs,
                firstCount = stats?.ttftCount,
            )
        }
    }
}
