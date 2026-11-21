package com.mine.minechat.core.kernel

import com.mine.minechat.core.domain.session.HistoryRun
import com.mine.minechat.core.domain.session.HistoryRuns
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged

class KernelHistoryRuns(private val kernel: AgentKernel) : HistoryRuns {
    override fun observe(id: String) = flow {
        kernel.recover()
        emitAll(kernel.observe(id).map {
            kernel.runs().filter { it.sessionId == id }.map { run ->
                HistoryRun(run.runId.value, run.startedAt, run.state.name.lowercase(), run.source.name, run.resultMessageId)
            }
        }.distinctUntilChanged())
    }
}

internal fun AgentKernel.traceState(record: RunRecord, type: String) = sessionRecorder.custom(record.sessionId, type,
    buildJsonObject {
        put("runId", record.runId.value); put("source", record.source.name); put("status", record.state.name.lowercase())
    })
