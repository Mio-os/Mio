package com.mine.mio.core.runtime

import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginRuntimeDescriptor
import com.mine.mio.core.domain.tool.PluginRuntimeEvent
import com.mine.mio.core.domain.tool.PluginRuntimeEventTypes
import com.mine.mio.core.kernel.KernelEvent
import com.mine.mio.core.kernel.RunId
import com.mine.mio.core.model.RunOutputArtifact

// 正文批次与后台产物共用输出事件；来源随 RunContext 续传，不猜测会话最近一次请求。
internal class PluginOutputDelivery(
    private val subscribers: (String) -> List<PluginRuntimeDescriptor>,
    private val dispatch: (PluginRuntimeDescriptor, PluginRuntimeEvent) -> Unit,
) {
    fun ready(event: KernelEvent.OutputReady, registeredPluginId: String?) {
        val owner = event.origin?.consumerId ?: registeredPluginId
        publish(
            owner = owner,
            event = PluginRuntimeEvent(
                type = PluginRuntimeEventTypes.OUTPUT_READY,
                sessionId = event.sessionId,
                runId = event.runId.value,
                originRunId = event.origin?.requestId ?: event.runId.value,
                outputId = event.outputId,
                text = event.text,
                artifacts = event.artifacts,
            ),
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

    private fun publish(owner: String?, event: PluginRuntimeEvent) {
        subscribers(PluginRuntimeEventTypes.OUTPUT_READY).forEach { desc ->
            val self = owner == desc.pluginId
            if (self || PluginPermission.MESSAGES_READ.key in desc.permissions) {
                dispatch(desc, event.copy(initiatedBySelf = self))
            }
        }
    }
}
