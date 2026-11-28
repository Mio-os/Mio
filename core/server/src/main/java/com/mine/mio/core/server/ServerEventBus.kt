package com.mine.mio.core.server

import com.mine.mio.core.domain.session.AgentDisplayEvent
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.session.AgentTerminalEvent
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.ServerEventEnvelope
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

class ServerEventBus(
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val seq = AtomicLong(0L)
    private val _events = MutableSharedFlow<ServerEventEnvelope>(extraBufferCapacity = 512)
    val events: SharedFlow<ServerEventEnvelope> = _events.asSharedFlow()

    fun publish(event: ServerEvent): ServerEventEnvelope {
        val envelope = ServerEventEnvelope(
            seq = seq.incrementAndGet(),
            timestampMs = clock(),
            event = event,
        )
        _events.tryEmit(envelope)
        return envelope
    }

    fun invalidate(scope: String, id: String? = null) {
        publish(ServerEvent.Invalidate(scope = scope, id = id))
    }

    fun bridgePresentation(presentation: AgentPresentation, scope: CoroutineScope): List<Job> = listOf(
        scope.launch {
            presentation.events.collect { display ->
                publish(display.toServerEvent())
            }
        },
        scope.launch {
            presentation.terminalEvents.collect { terminal ->
                publish(terminal.toServerEvent())
            }
        },
    )
}

internal fun AgentDisplayEvent.toServerEvent(): ServerEvent = when (this) {
    is AgentDisplayEvent.Started -> ServerEvent.DisplayStarted(sessionId = sessionId, replyId = replyId)
    is AgentDisplayEvent.Ended -> ServerEvent.DisplayEnded(sessionId = sessionId, replyId = replyId)
    is AgentDisplayEvent.Failed -> ServerEvent.DisplayFailed(sessionId = sessionId, message = message, runId = runId)
    is AgentDisplayEvent.Parts -> ServerEvent.DisplayParts(sessionId = sessionId, replyId = replyId, parts = parts)
    is AgentDisplayEvent.Stats -> ServerEvent.DisplayStats(
        sessionId = sessionId,
        replyId = replyId,
        usage = usage,
        stats = stats,
    )
}

internal fun AgentTerminalEvent.toServerEvent(): ServerEvent = ServerEvent.Terminal(
    sessionId = sessionId,
    runId = runId,
    kind = kind.name,
    replyId = replyId,
    message = message,
)
