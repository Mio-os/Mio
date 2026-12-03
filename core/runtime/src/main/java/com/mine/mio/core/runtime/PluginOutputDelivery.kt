package com.mine.mio.core.runtime

import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.domain.tool.PluginRuntimeEvent
import com.mine.mio.core.domain.tool.PluginSignalEvents
import com.mine.mio.core.kernel.KernelEvent
import com.mine.mio.core.kernel.RunId
import com.mine.mio.core.model.RunOutputArtifact

// 正文批次与后台产物共用输出事件；统一经 PluginDaemonRunner.emitSignal 派发并共享单调 seq 与隐私围栏。
internal class PluginOutputDelivery(
    private val emit: (PluginRuntimeEvent, String?) -> Unit,
) {
    fun ready(event: KernelEvent.OutputReady, registeredPluginId: String?) {
        val owner = event.origin?.consumerId ?: registeredPluginId
        emit(
            PluginRuntimeEvent(
                type = PluginSignalEvents.OUTPUT_READY,
                sessionId = event.sessionId,
                runId = event.runId.value,
                originRunId = event.origin?.requestId ?: event.runId.value,
                outputId = event.outputId,
                text = event.text,
                artifacts = event.artifacts,
            ),
            owner,
        )
    }

    fun background(event: AgentEvent): KernelEvent.OutputReady? {
        if (event.kind != AgentEvent.Kind.FINISHED || event.artifacts.isEmpty()) return null
        val origin = event.context.outputOrigin ?: return null
        val artifacts = event.artifacts.filter { it.kind == "image" || it.kind == "video" }
            .map { RunOutputArtifact(it.kind, it.uri, event.sourceTool) }
        if (artifacts.isEmpty()) return null
        return KernelEvent.OutputReady(
            sessionId = event.sessionId,
            runId = RunId(origin.requestId),
            outputId = "job:${event.jobId}",
            artifacts = artifacts,
            origin = origin,
        )
    }
}
