package com.mine.mio.core.remote

import com.mine.mio.core.domain.attachment.AttachmentPaths
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.LibraryImageReferencePrefix
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.session.ActiveBackgroundRun
import com.mine.mio.core.domain.session.AgentCommands
import com.mine.mio.core.domain.session.AgentDisplayEvent
import com.mine.mio.core.domain.session.AgentInteractions
import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.session.AgentQueries
import com.mine.mio.core.domain.session.AgentRunView
import com.mine.mio.core.domain.session.AgentTerminalEvent
import com.mine.mio.core.domain.session.AgentTerminalKind
import com.mine.mio.core.domain.session.BudgetOutcome
import com.mine.mio.core.domain.session.InteractionClient
import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.domain.session.PendingMessage
import com.mine.mio.core.domain.session.RuntimeTimelineUpdate
import com.mine.mio.core.domain.session.RuntimeTimelineUpdates
import com.mine.mio.core.domain.session.SendChat
import com.mine.mio.core.domain.session.SendChatResult
import com.mine.mio.core.domain.session.SessionLifecycleCommands
import com.mine.mio.core.domain.session.SessionSendCommands
import com.mine.mio.core.domain.task.SkipReason
import com.mine.mio.core.domain.tool.PendingQuestion
import com.mine.mio.core.domain.tool.SessionPermissions
import com.mine.mio.core.domain.tool.SessionTodoSource
import com.mine.mio.core.domain.tool.ToolApprovalRequest
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.Goal
import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.model.SessionPermissionState
import com.mine.mio.core.model.SessionTimeline
import com.mine.mio.core.model.TodoItem
import com.mine.mio.core.server.api.ActiveBackgroundRunDto
import com.mine.mio.core.server.api.ApprovalResolveDto
import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.ChooseModelDto
import com.mine.mio.core.server.api.CompressResponseDto
import com.mine.mio.core.server.api.DeleteMessageDto
import com.mine.mio.core.server.api.EditMessageDto
import com.mine.mio.core.server.api.GreetingPreviewDto
import com.mine.mio.core.server.api.IdListDto
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.NewChatDto
import com.mine.mio.core.server.api.PermissionChallengeDto
import com.mine.mio.core.server.api.PermissionChangeRequestDto
import com.mine.mio.core.server.api.QuestionAnswerDto
import com.mine.mio.core.server.api.RegenerateDto
import com.mine.mio.core.server.api.RegenerateResponseDto
import com.mine.mio.core.server.api.RunIdResponseDto
import com.mine.mio.core.server.api.RunViewDto
import com.mine.mio.core.server.api.SelectVersionDto
import com.mine.mio.core.server.api.SendChatDto
import com.mine.mio.core.server.api.SendChatResponseDto
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.StopAndSendPendingDto
import com.mine.mio.core.server.api.SubmitCardDto
import com.mine.mio.core.server.api.SubmitExternalDto
import com.mine.mio.core.server.api.TakePendingResponseDto
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch

// 远端发送前将手机本地 file:// 待发图片自动上传至目标节点图库并改写为 mio-image:// 引用，
// 消除手机私有路径泄漏到 Server 的问题；发送成功后同步清理 image_draft 临时草稿文件。
private suspend fun uploadLocalDraftImages(
    parts: List<ChatMessagePart>,
    media: MediaRepository?,
): Pair<List<ChatMessagePart>, List<java.io.File>> {
    if (media == null) return parts to emptyList()
    val draftsToClean = ArrayList<java.io.File>()
    val rewritten = parts.map { part ->
        if (part !is ChatMessagePart.Image || part.url.startsWith(LibraryImageReferencePrefix)) return@map part
        val localPath = AttachmentPaths.localPathOf(part.url) ?: return@map part
        val file = java.io.File(localPath)
        if (!file.isFile || file.length() <= 0L) return@map part
        val cleanName = file.name.takeUnless { it.startsWith("camera_") }
            ?.substringAfter('_', file.name)
            ?.ifBlank { file.name }
            ?: file.name
        val ref = media.importImage(
            ImageBytes { out -> file.inputStream().use { it.copyTo(out) } },
            cleanName,
        )
        if (file.parentFile?.name == AttachmentRepository.ImageDraftDirName) {
            draftsToClean += file
        }
        part.copy(url = ref)
    }
    return rewritten to draftsToClean
}

internal class RemoteSessionSendCommands(
    private val client: RemoteHttpClient,
    private val media: MediaRepository? = null,
) : SessionSendCommands {
    override suspend fun create(input: NewChat): ChatSession =
        client.post("/sessions/new", NewChatDto(input.assistantId, input.modelId, input.workspace))

    override suspend fun send(input: SendChat): SendChatResult {
        val (parts, drafts) = uploadLocalDraftImages(input.parts, media)
        val resp: SendChatResponseDto = client.post(
            "/sessions/send",
            SendChatDto(
                sessionId = input.sessionId,
                newChat = NewChatDto(input.newChat.assistantId, input.newChat.modelId, input.newChat.workspace),
                parts = parts,
                requestId = input.requestId,
                greeting = input.greeting?.let { GreetingPreviewDto(it.texts, it.selectedIndex) },
            ),
        )
        return if (resp.accepted) {
            drafts.forEach { runCatching { it.delete() } }
            SendChatResult.Accepted(resp.sessionId, resp.runId, resp.queued)
        } else {
            SendChatResult.Rejected(resp.message ?: "Rejected by remote server")
        }
    }
}

internal class RemoteSessionLifecycleCommands(private val client: RemoteHttpClient) : SessionLifecycleCommands {
    override suspend fun deleteSessions(ids: List<String>) {
        client.post<IdListDto, BoolResponseDto>("/sessions/batch-delete", IdListDto(ids))
    }
}

internal class RemoteAgentCommands(
    private val client: RemoteHttpClient,
    private val scope: CoroutineScope,
    private val hub: RemoteSessionHub,
    private val media: MediaRepository? = null,
) : AgentCommands {
    override suspend fun submitExternal(sessionId: String, parts: List<ChatMessagePart>): String {
        val (uploaded, drafts) = uploadLocalDraftImages(parts, media)
        return client.post<SubmitExternalDto, RunIdResponseDto>(
            "/sessions/${enc(sessionId)}/submit",
            SubmitExternalDto(uploaded),
        ).runId.also {
            drafts.forEach { runCatching { it.delete() } }
        }
    }

    override suspend fun submitCard(sessionId: String, text: String) {
        client.post<SubmitCardDto, BoolResponseDto>("/sessions/${enc(sessionId)}/submit-card", SubmitCardDto(text))
    }

    override suspend fun cancelRun(runId: String): Boolean =
        client.postEmpty<BoolResponseDto>("/runs/${enc(runId)}/cancel").ok

    override suspend fun cancelSession(sessionId: String): Boolean =
        client.postEmpty<BoolResponseDto>("/sessions/${enc(sessionId)}/cancel").ok

    override fun stopSession(sessionId: String) {
        scope.launch { runCatching { client.postEmpty<BoolResponseDto>("/sessions/${enc(sessionId)}/stop") } }
    }

    override fun stopAndSendPending(sessionId: String, expectedRunId: String, pendingId: String): Boolean {
        if (hub.currentPending(sessionId).none { it.id == pendingId }) return false
        scope.launch {
            runCatching {
                client.post<StopAndSendPendingDto, BoolResponseDto>(
                    "/sessions/${enc(sessionId)}/pending/stop-and-send",
                    StopAndSendPendingDto(expectedRunId, pendingId),
                )
            }
        }
        return true
    }

    override fun held(sessionId: String): Boolean = false
    override fun busy(sessionId: String): Boolean = hub.isRunning(sessionId)

    override suspend fun regenerate(sessionId: String, messageId: String, replyId: String): String? =
        client.post<RegenerateDto, RegenerateResponseDto>(
            "/sessions/${enc(sessionId)}/regenerate",
            RegenerateDto(messageId, replyId),
        ).runId

    override suspend fun edit(sessionId: String, messageId: String, text: String) {
        client.post<EditMessageDto, BoolResponseDto>("/sessions/${enc(sessionId)}/edit", EditMessageDto(messageId, text))
    }

    override suspend fun deleteMessage(sessionId: String, messageId: String) {
        client.post<DeleteMessageDto, BoolResponseDto>(
            "/sessions/${enc(sessionId)}/delete-message",
            DeleteMessageDto(messageId),
        )
    }

    override suspend fun selectVersion(sessionId: String, versionId: String) {
        client.post<SelectVersionDto, BoolResponseDto>(
            "/sessions/${enc(sessionId)}/select-version",
            SelectVersionDto(versionId),
        )
    }

    override suspend fun chooseModel(sessionId: String?, assistantId: String, modelId: String) {
        client.post<ChooseModelDto, BoolResponseDto>("/models/choose", ChooseModelDto(sessionId, assistantId, modelId))
    }

    override suspend fun compress(sessionId: String): BudgetOutcome? {
        val dto = client.postEmpty<CompressResponseDto>("/sessions/${enc(sessionId)}/compress")
        return when (dto.outcome) {
            "COMPRESSED" -> BudgetOutcome.Compressed(dto.chain, dto.foldedCount)
            "SKIPPED" -> BudgetOutcome.Skipped(dto.reason?.let { r -> SkipReason.entries.firstOrNull { it.name == r } })
            "FAILED" -> BudgetOutcome.Failed(dto.reason)
            else -> null
        }
    }

    override fun pending(sessionId: String): Flow<List<PendingMessage>> = hub.observePending(sessionId)

    override suspend fun enqueue(sessionId: String, parts: List<ChatMessagePart>): Boolean {
        val ok = client.post<SubmitExternalDto, BoolResponseDto>("/sessions/${enc(sessionId)}/enqueue", SubmitExternalDto(parts)).ok
        if (ok) scope.launch { hub.refreshSnapshot(sessionId) }
        return ok
    }

    override fun promote(sessionId: String, id: String): Boolean {
        if (hub.currentPending(sessionId).none { it.id == id }) return false
        scope.launch {
            runCatching {
                client.postEmpty<BoolResponseDto>("/sessions/${enc(sessionId)}/pending/${enc(id)}/promote")
            }
            hub.refreshSnapshot(sessionId)
        }
        return true
    }

    override fun removePending(sessionId: String, id: String): Boolean {
        if (hub.currentPending(sessionId).none { it.id == id }) return false
        hub.optimisticRemovePending(sessionId, id)
        scope.launch {
            runCatching {
                client.delete<BoolResponseDto>("/sessions/${enc(sessionId)}/pending/${enc(id)}")
            }
            hub.refreshSnapshot(sessionId)
        }
        return true
    }

    override fun takePending(sessionId: String, id: String): List<ChatMessagePart>? {
        val item = hub.currentPending(sessionId).firstOrNull { it.id == id } ?: return null
        val parts = item.parts ?: item.message.texts.map { ChatMessagePart.Text(it) }
        hub.optimisticRemovePending(sessionId, id)
        scope.launch {
            runCatching {
                client.postEmpty<TakePendingResponseDto>("/sessions/${enc(sessionId)}/pending/${enc(id)}/take")
            }
            hub.refreshSnapshot(sessionId)
        }
        return parts
    }
}

internal class RemoteAgentQueries(private val client: RemoteHttpClient) : AgentQueries {
    override suspend fun run(runId: String): AgentRunView? =
        client.getOrNull<RunViewDto>("/runs/${enc(runId)}")?.toDomain()

    override suspend fun awaitRun(runId: String): AgentRunView? {
        while (true) {
            val view = run(runId) ?: return null
            if (view.state != AgentRunView.State.QUEUED && view.state != AgentRunView.State.RUNNING) return view
            delay(200)
        }
    }

    override suspend fun runs(): List<AgentRunView> =
        client.get<List<RunViewDto>>("/runs").map { it.toDomain() }

    override suspend fun timeline(sessionId: String): List<ChatMessage> =
        client.get<SessionTimeline>("/sessions/${enc(sessionId)}/messages").messages
}

internal class RemoteAgentPresentation(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    private val hub: RemoteSessionHub,
    scope: CoroutineScope,
) : AgentPresentation {
    internal val activeAutomationRunsFlow: RemoteCachedFlow<List<ActiveBackgroundRun>> =
        remoteObservedFlow(stream, InvalidateScopes.ACTIVE_AUTOMATIONS, InvalidateScopes.AUTOMATIONS) {
            client.get<List<ActiveBackgroundRunDto>>("/runs/active-automations").map { dto ->
                ActiveBackgroundRun(
                    runId = dto.runId,
                    sessionId = dto.sessionId,
                    title = dto.title,
                    startedAt = dto.startedAt,
                )
            }
        }

    override val activeAutomationRuns: StateFlow<List<ActiveBackgroundRun>> =
        activeAutomationRunsFlow.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val streamEvents: Flow<AgentDisplayEvent> = stream.events.mapNotNull { env ->
        when (val ev = env.event) {
            is ServerEvent.DisplayStarted -> AgentDisplayEvent.Started(ev.sessionId, ev.replyId)
            is ServerEvent.DisplayEnded -> {
                hub.partsReconstructor.clear(ev.sessionId, ev.replyId)
                AgentDisplayEvent.Ended(ev.sessionId, ev.replyId)
            }
            is ServerEvent.DisplayFailed -> {
                hub.partsReconstructor.clearSession(ev.sessionId)
                AgentDisplayEvent.Failed(ev.sessionId, ev.message, ev.runId)
            }
            is ServerEvent.DisplayParts -> {
                val parts = hub.partsReconstructor.applyFull(ev.sessionId, ev.replyId, ev.parts)
                AgentDisplayEvent.Parts(ev.sessionId, ev.replyId, parts)
            }
            is ServerEvent.DisplayPartsDelta -> when (val r = hub.partsReconstructor.applyDelta(ev)) {
                is RemotePartsReconstructor.DeltaResult.Applied ->
                    AgentDisplayEvent.Parts(ev.sessionId, ev.replyId, r.parts)
                RemotePartsReconstructor.DeltaResult.Duplicate -> null
                RemotePartsReconstructor.DeltaResult.NeedSnapshot -> {
                    scope.launch { hub.refreshSnapshot(ev.sessionId) }
                    null
                }
            }
            is ServerEvent.DisplayStats -> AgentDisplayEvent.Stats(ev.sessionId, ev.replyId, ev.usage, ev.stats)
            is ServerEvent.HookExecuted -> AgentDisplayEvent.HookExecuted(
                sessionId = ev.sessionId,
                hookId = ev.hookId,
                event = ev.event,
                outcome = ev.outcome,
                durationMs = ev.durationMs,
                detail = ev.detail,
                runId = ev.runId,
            )
            else -> null
        }
    }

    override val events: Flow<AgentDisplayEvent> = merge(streamEvents, hub.hydratedParts)

    override val terminalEvents: Flow<AgentTerminalEvent> = stream.events.mapNotNull { env ->
        val ev = env.event as? ServerEvent.Terminal ?: return@mapNotNull null
        AgentTerminalEvent(
            sessionId = ev.sessionId,
            runId = ev.runId,
            kind = AgentTerminalKind.entries.firstOrNull { it.name == ev.kind } ?: AgentTerminalKind.FAILED,
            replyId = ev.replyId,
            message = ev.message,
        )
    }

    override fun running(sessionId: String): Flow<Boolean> = hub.observeRunning(sessionId)

    override fun live(sessionId: String): Flow<AgentLiveView?> = hub.observeLive(sessionId)

    override fun observeGoal(sessionId: String): StateFlow<Goal?> = hub.goalStateFlow(sessionId)
}

internal class RemoteRuntimeTimelineUpdates(
    private val stream: ServerEventStream,
    private val hub: RemoteSessionHub,
) : RuntimeTimelineUpdates {
    override val updates: Flow<RuntimeTimelineUpdate> = stream.events.transform { env ->
        when (val ev = env.event) {
            is ServerEvent.Invalidate -> {
                val targetId = ev.id
                when {
                    ev.scope == InvalidateScopes.MESSAGES && !targetId.isNullOrBlank() -> {
                        val rid = ev.replyId
                        val parts = ev.message?.parts ?: hub.partsReconstructor.consumeLatest(targetId, rid)
                        if (ev.message != null) hub.partsReconstructor.clear(targetId, rid ?: ev.message?.id)
                        emit(
                            RuntimeTimelineUpdate(
                                sessionId = targetId,
                                replyId = rid,
                                parts = parts,
                                committedMessage = ev.message,
                                slotVersions = ev.versions,
                            ),
                        )
                    }
                    // SSE 断线重连后先拉齐权威快照（仅当成功拿到服务端快照时才允许 reconcileIdle 清理残留 _live，C2）。
                    ev.scope == InvalidateScopes.ALL -> {
                        hub.watchedSessionIds().forEach { sid ->
                            val refreshed = hub.refreshSnapshot(sid)
                            emit(RuntimeTimelineUpdate(sid, reconcileIdle = refreshed))
                        }
                    }
                }
            }
            else -> Unit
        }
    }
}

internal class RemoteAgentInteractions(
    private val client: RemoteHttpClient,
    private val hub: RemoteSessionHub,
) : AgentInteractions {
    override suspend fun attach(sessionId: String): InteractionClient {
        val localScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val lease = hub.acquireWatch(sessionId)
        return object : InteractionClient {
            override val rootSessionId: String = sessionId
            override val questions: Flow<List<PendingQuestion>> = hub.observeQuestions(sessionId)
            override val approvals: Flow<List<ToolApprovalRequest>> = hub.observeApprovals(sessionId)

            override fun answer(questionId: String, value: String) {
                localScope.launch {
                    runCatching {
                        client.post<QuestionAnswerDto, BoolResponseDto>(
                            "/questions/${enc(questionId)}",
                            QuestionAnswerDto(sessionId, value),
                        )
                    }
                    hub.refreshSnapshot(sessionId)
                }
            }

            override fun resolveApproval(requestId: String, allow: Boolean, rememberPattern: String?) {
                localScope.launch {
                    runCatching {
                        client.post<ApprovalResolveDto, BoolResponseDto>(
                            "/approvals/${enc(requestId)}",
                            ApprovalResolveDto(sessionId, allow, rememberPattern),
                        )
                    }
                    hub.refreshSnapshot(sessionId)
                }
            }

            override fun close() {
                lease.close()
                localScope.cancel()
            }
        }
    }
}

internal class RemoteSessionPermissions(
    private val client: RemoteHttpClient,
    private val scope: CoroutineScope,
    private val hub: RemoteSessionHub,
) : SessionPermissions {
    override fun observe(sessionId: String): Flow<SessionPermissionState> = hub.observePermission(sessionId)

    override suspend fun requestChange(sessionId: String, mode: SessionPermission) {
        val updated = client.post<PermissionChangeRequestDto, SessionPermissionState>(
            "/sessions/${enc(sessionId)}/permission",
            PermissionChangeRequestDto(mode),
        )
        hub.applyPermission(sessionId, updated)
    }

    override suspend fun confirmChange(sessionId: String, challengeId: String) {
        val updated = client.post<PermissionChallengeDto, SessionPermissionState>(
            "/sessions/${enc(sessionId)}/permission/confirm",
            PermissionChallengeDto(challengeId),
        )
        hub.applyPermission(sessionId, updated)
    }

    override suspend fun cancelChange(sessionId: String, challengeId: String) {
        val updated = client.post<PermissionChallengeDto, SessionPermissionState>(
            "/sessions/${enc(sessionId)}/permission/cancel",
            PermissionChallengeDto(challengeId),
        )
        hub.applyPermission(sessionId, updated)
    }

    override fun hasInteractionHost(sessionId: String): Boolean = sessionId in hub.watchedSessionIds()

    override fun attachApprovalHost(sessionId: String): AutoCloseable = hub.acquireWatch(sessionId)

    override fun pending(sessionId: String): Flow<List<ToolApprovalRequest>> = hub.observeApprovals(sessionId)

    override fun resolve(sessionId: String, requestId: String, allow: Boolean, rememberPattern: String?) {
        scope.launch {
            runCatching {
                client.post<ApprovalResolveDto, BoolResponseDto>(
                    "/approvals/${enc(requestId)}",
                    ApprovalResolveDto(sessionId, allow, rememberPattern),
                )
            }
            hub.refreshSnapshot(sessionId)
        }
    }
}

internal class RemoteSessionTodoSource(
    private val hub: RemoteSessionHub,
) : SessionTodoSource {
    override fun list(sessionId: String): Flow<List<TodoItem>> = hub.observeTodos(sessionId)
    override suspend fun preload(sessionId: String) {
        hub.refreshSnapshot(sessionId)
    }
}

private fun RunViewDto.toDomain(): AgentRunView = AgentRunView(
    runId = runId,
    sessionId = sessionId,
    source = source,
    state = AgentRunView.State.entries.firstOrNull { it.name == state } ?: AgentRunView.State.FAILED,
    resultMessageId = resultMessageId,
    failureCode = failureCode,
    startedAt = startedAt,
)
