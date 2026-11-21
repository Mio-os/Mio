package com.mine.minechat.core.runtime

import com.mine.minechat.core.domain.session.AgentQueries
import com.mine.minechat.core.domain.session.AgentRunView
import com.mine.minechat.core.kernel.RunId
import com.mine.minechat.core.kernel.RunRecord

class RuntimeAgentQueries(private val runtime: AgentRuntime) : AgentQueries {
    override suspend fun run(runId: String) = runtime.awaitReady().getRun(RunId(runId))?.asView()

    override suspend fun awaitRun(runId: String) = runtime.awaitReady().awaitRun(RunId(runId))?.asView()

    override suspend fun timeline(sessionId: String) = runtime.awaitReady().getTimeline(sessionId)

    private fun RunRecord.asView() = AgentRunView(
        runId.value, sessionId, source, AgentRunView.State.valueOf(state.name), resultMessageId, failureCode,
    )
}
