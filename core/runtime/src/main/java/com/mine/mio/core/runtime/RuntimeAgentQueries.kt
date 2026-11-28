package com.mine.mio.core.runtime

import com.mine.mio.core.domain.session.AgentQueries
import com.mine.mio.core.domain.session.AgentRunView
import com.mine.mio.core.kernel.RunId
import com.mine.mio.core.kernel.RunRecord

class RuntimeAgentQueries(private val runtime: AgentRuntime) : AgentQueries {
    override suspend fun run(runId: String) = runtime.awaitReady().getRun(RunId(runId))?.asView()

    override suspend fun awaitRun(runId: String) = runtime.awaitReady().awaitRun(RunId(runId))?.asView()

    override suspend fun runs() = runtime.awaitReady().runs().map { it.asView() }

    override suspend fun timeline(sessionId: String) = runtime.awaitReady().getTimeline(sessionId)

    private fun RunRecord.asView() = AgentRunView(
        runId.value, sessionId, source, AgentRunView.State.valueOf(state.name), resultMessageId, failureCode, startedAt,
    )
}
