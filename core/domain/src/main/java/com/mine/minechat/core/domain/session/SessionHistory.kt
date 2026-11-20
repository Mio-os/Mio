package com.mine.minechat.core.domain.session

import kotlinx.coroutines.flow.Flow

data class HistoryMessage(
    val id: String, val role: String, val time: Long, val ended: Long?, val preview: String,
    val input: Int?, val output: Int?, val requests: Int?, val modelMs: Long?, val toolMs: Long?,
    val firstSum: Long?, val firstCount: Int?,
)

fun interface HistoryMessages { fun observe(id: String): Flow<List<HistoryMessage>> }

data class HistoryRun(val id: String, val time: Long, val state: String, val source: String, val reply: String?)

fun interface HistoryRuns { fun observe(id: String): Flow<List<HistoryRun>> }
