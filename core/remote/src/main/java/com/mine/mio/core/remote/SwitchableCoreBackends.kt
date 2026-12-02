@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mine.mio.core.remote

import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionForkRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.ActiveBackgroundRun
import com.mine.mio.core.domain.session.AgentCommands
import com.mine.mio.core.domain.session.AgentDisplayEvent
import com.mine.mio.core.domain.session.AgentInteractions
import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.session.AgentQueries
import com.mine.mio.core.domain.session.AgentTerminalEvent
import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.domain.session.RuntimeTimelineUpdate
import com.mine.mio.core.domain.session.RuntimeTimelineUpdates
import com.mine.mio.core.domain.session.SendChat
import com.mine.mio.core.domain.session.SessionLifecycleCommands
import com.mine.mio.core.domain.session.SessionSendCommands
import com.mine.mio.core.domain.session.InteractionClient
import com.mine.mio.core.domain.tool.SessionPermissions
import com.mine.mio.core.domain.tool.SessionTodoSource
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.Goal
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.TimelineWindowRequest
import com.mine.mio.core.model.TokenUsage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SwitchableProviderRepository(private val router: BackendRouter) : ProviderRepository {
    override val providers: Flow<List<Provider>> = router.activeBackend.flatMapLatest { it.providers.providers }
    override suspend fun getById(id: String) = router.current.providers.getById(id)
    override suspend fun upsert(provider: Provider) = router.current.providers.upsert(provider)
    override suspend fun delete(id: String) = router.current.providers.delete(id)
    override suspend fun reorder(orderedIds: List<String>) = router.current.providers.reorder(orderedIds)
}

class SwitchableModelRepository(private val router: BackendRouter) : ModelRepository {
    override val models: Flow<List<ModelInfo>> = router.activeBackend.flatMapLatest { it.models.models }
    override fun modelsSnapshot() = router.current.models.modelsSnapshot()
    override suspend fun getById(id: String) = router.current.models.getById(id)
    override suspend fun getByProvider(providerId: String) = router.current.models.getByProvider(providerId)
    override suspend fun upsert(model: ModelInfo) = router.current.models.upsert(model)
    override suspend fun delete(id: String) = router.current.models.delete(id)
}

class SwitchableAssistantRepository(private val router: BackendRouter) : AssistantRepository {
    override val assistants: Flow<List<Assistant>> = router.activeBackend.flatMapLatest { it.assistants.assistants }
    override fun assistantsSnapshot() = router.current.assistants.assistantsSnapshot()
    override suspend fun assistantsNow() = router.current.assistants.assistantsNow()
    override suspend fun getById(id: String) = router.current.assistants.getById(id)
    override suspend fun upsert(assistant: Assistant) = router.current.assistants.upsert(assistant)
    override suspend fun delete(id: String) = router.current.assistants.delete(id)
    override suspend fun copy(id: String) = router.current.assistants.copy(id)
    override suspend fun assistantConfig(id: String) = router.current.assistants.assistantConfig(id)
    override suspend fun updateAssistantConfig(id: String, transform: (SessionConfig) -> SessionConfig) =
        router.current.assistants.updateAssistantConfig(id, transform)
}

class SwitchableSessionRepository(private val router: BackendRouter) : SessionRepository {
    override fun observeByAssistant(assistantId: String) = router.activeBackend.flatMapLatest { it.sessions.observeByAssistant(assistantId) }
    override fun observeMainSessions() = router.activeBackend.flatMapLatest { it.sessions.observeMainSessions() }
    override fun observeChildren(parentSessionId: String) = router.activeBackend.flatMapLatest { it.sessions.observeChildren(parentSessionId) }
    override suspend fun sessionIdsOfAssistant(assistantId: String) = router.current.sessions.sessionIdsOfAssistant(assistantId)
    override suspend fun mainSessionIds() = router.current.sessions.mainSessionIds()
    override suspend fun getById(id: String) = router.current.sessions.getById(id)
    override fun observeById(id: String) = router.activeBackend.flatMapLatest { it.sessions.observeById(id) }
    override suspend fun latestWithMessages(assistantId: String) = router.current.sessions.latestWithMessages(assistantId)
    override suspend fun upsert(session: ChatSession) = router.current.sessions.upsert(session)
    override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) =
        router.current.sessions.updateConfig(sessionId, transform)
    override suspend fun delete(id: String) = router.current.sessions.delete(id)
    override suspend fun delete(ids: List<String>) = router.current.sessions.delete(ids)
    override suspend fun setPinned(id: String, pinned: Boolean) = router.current.sessions.setPinned(id, pinned)
    override suspend fun setPinned(ids: List<String>, pinned: Boolean) = router.current.sessions.setPinned(ids, pinned)
    override suspend fun rename(id: String, title: String) = router.current.sessions.rename(id, title)
    override suspend fun touch(id: String) = router.current.sessions.touch(id)
    override suspend fun sweepOrphanChildren() = router.current.sessions.sweepOrphanChildren()
    override suspend fun sweepDerivedSessions(cutoff: Long) = router.current.sessions.sweepDerivedSessions(cutoff)
    override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) =
        router.current.sessions.sweepEmptySessions(keep, graceMs)
}

class SwitchableMessageRepository(private val router: BackendRouter) : MessageRepository {
    override suspend fun getTimeline(sessionId: String) = router.current.messages.getTimeline(sessionId)
    override suspend fun getWindow(sessionId: String, request: TimelineWindowRequest) = router.current.messages.getWindow(sessionId, request)
    override suspend fun hasAnyMessage(sessionId: String) = router.current.messages.hasAnyMessage(sessionId)
    override suspend fun appendUser(sessionId: String, id: String, parts: List<ChatMessagePart>, source: String) =
        router.current.messages.appendUser(sessionId, id, parts, source)
    override suspend fun setReceiptPlacement(receiptIds: List<String>, placement: ReceiptPlacement?) =
        router.current.messages.setReceiptPlacement(receiptIds, placement)
    override suspend fun seedGreeting(sessionId: String, groupId: String, texts: List<String>, selectedIndex: Int, createdAt: Long) =
        router.current.messages.seedGreeting(sessionId, groupId, texts, selectedIndex, createdAt)
    override suspend fun appendAssistant(sessionId: String, id: String, parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, createdAt: Long, finishedAt: Long?) =
        router.current.messages.appendAssistant(sessionId, id, parts, modelId, usage, lastUsage, stats, createdAt, finishedAt)
    override suspend fun persistAssistantCheckpoint(sessionId: String, id: String, parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, createdAt: Long, appendFromIndex: Int, regenerateTargetId: String?) =
        router.current.messages.persistAssistantCheckpoint(sessionId, id, parts, modelId, usage, lastUsage, stats, createdAt, appendFromIndex, regenerateTargetId)
    override suspend fun regenerate(existingId: String, id: String, parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, createdAt: Long, finishedAt: Long?) =
        router.current.messages.regenerate(existingId, id, parts, modelId, usage, lastUsage, stats, createdAt, finishedAt)
    override suspend fun insertSummary(sessionId: String, id: String, content: String, foldedFromId: String, foldedToId: String, modelId: String?) =
        router.current.messages.insertSummary(sessionId, id, content, foldedFromId, foldedToId, modelId)
    override suspend fun unfoldSummary(summaryId: String) = router.current.messages.unfoldSummary(summaryId)
    override suspend fun versionsOf(messageId: String) = router.current.messages.versionsOf(messageId)
    override suspend fun selectVersion(messageId: String) = router.current.messages.selectVersion(messageId)
    override suspend fun delete(messageId: String) = router.current.messages.delete(messageId)
    override suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>) = router.current.messages.editMessage(messageId, parts)
    override suspend fun resetAfter(messageId: String) = router.current.messages.resetAfter(messageId)
    override suspend fun isAttachmentReferenced(path: String) = router.current.messages.isAttachmentReferenced(path)
}

class SwitchableConfigRepository(private val router: BackendRouter) : ConfigRepository {
    override fun observeGlobal() = router.activeBackend.flatMapLatest { it.config.observeGlobal() }
    override suspend fun global() = router.current.config.global()
    override suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig) = router.current.config.updateGlobal(transform)
}

class SwitchableSelectionStore(private val router: BackendRouter) : SelectionStore {
    override val modelId = router.activeBackend.flatMapLatest { it.selection.modelId }
    override val assistantId = router.activeBackend.flatMapLatest { it.selection.assistantId }
    override val sessionId = router.activeBackend.flatMapLatest { it.selection.sessionId }
    override suspend fun setModelId(id: String) = router.current.selection.setModelId(id)
    override suspend fun setAssistantId(id: String) = router.current.selection.setAssistantId(id)
    override suspend fun setSessionId(id: String) = router.current.selection.setSessionId(id)
    override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) =
        router.current.selection.setAssistantAndSession(assistantId, sessionId)
    override fun startupSnapshot() = router.current.selection.startupSnapshot()
    override fun syncStartupMirror(snapshot: StartupSnapshot) = router.current.selection.syncStartupMirror(snapshot)
}

class SwitchableSessionForkRepository(private val router: BackendRouter) : SessionForkRepository {
    override suspend fun branchSession(sourceId: String) = router.current.sessionFork.branchSession(sourceId)
    override suspend fun forkWindow(sourceSessionId: String, targetSessionId: String, messageIds: List<String>, requireComplete: Boolean) =
        router.current.sessionFork.forkWindow(sourceSessionId, targetSessionId, messageIds, requireComplete)
    override suspend fun forkFull(sourceSessionId: String, targetSessionId: String) =
        router.current.sessionFork.forkFull(sourceSessionId, targetSessionId)
}

class SwitchableSessionSendCommands(private val router: BackendRouter) : SessionSendCommands {
    override suspend fun create(input: NewChat) = router.current.sessionSend.create(input)
    override suspend fun send(input: SendChat) = router.current.sessionSend.send(input)
}

class SwitchableSessionLifecycleCommands(private val router: BackendRouter) : SessionLifecycleCommands {
    override suspend fun deleteSessions(ids: List<String>) = router.current.sessionLifecycle.deleteSessions(ids)
}

class SwitchableAgentCommands(private val router: BackendRouter) : AgentCommands {
    override suspend fun submitExternal(sessionId: String, parts: List<ChatMessagePart>) = router.current.agentCommands.submitExternal(sessionId, parts)
    override suspend fun submitCard(sessionId: String, text: String) = router.current.agentCommands.submitCard(sessionId, text)
    override suspend fun cancelRun(runId: String) = router.current.agentCommands.cancelRun(runId)
    override suspend fun cancelSession(sessionId: String) = router.current.agentCommands.cancelSession(sessionId)
    override fun stopSession(sessionId: String) = router.current.agentCommands.stopSession(sessionId)
    override fun stopAndSendPending(sessionId: String, expectedRunId: String, pendingId: String) =
        router.current.agentCommands.stopAndSendPending(sessionId, expectedRunId, pendingId)
    override fun held(sessionId: String) = router.current.agentCommands.held(sessionId)
    override fun busy(sessionId: String) = router.current.agentCommands.busy(sessionId)
    override suspend fun regenerate(sessionId: String, messageId: String, replyId: String) =
        router.current.agentCommands.regenerate(sessionId, messageId, replyId)
    override suspend fun edit(sessionId: String, messageId: String, text: String) =
        router.current.agentCommands.edit(sessionId, messageId, text)
    override suspend fun deleteMessage(sessionId: String, messageId: String) =
        router.current.agentCommands.deleteMessage(sessionId, messageId)
    override suspend fun selectVersion(sessionId: String, versionId: String) =
        router.current.agentCommands.selectVersion(sessionId, versionId)
    override suspend fun chooseModel(sessionId: String?, assistantId: String, modelId: String) =
        router.current.agentCommands.chooseModel(sessionId, assistantId, modelId)
    override suspend fun compress(sessionId: String) = router.current.agentCommands.compress(sessionId)
    override fun pending(sessionId: String) = router.activeBackend.flatMapLatest { it.agentCommands.pending(sessionId) }
    override suspend fun enqueue(sessionId: String, parts: List<ChatMessagePart>) = router.current.agentCommands.enqueue(sessionId, parts)
    override fun promote(sessionId: String, id: String) = router.current.agentCommands.promote(sessionId, id)
    override fun removePending(sessionId: String, id: String) = router.current.agentCommands.removePending(sessionId, id)
    override fun takePending(sessionId: String, id: String) = router.current.agentCommands.takePending(sessionId, id)
}

class SwitchableAgentQueries(private val router: BackendRouter) : AgentQueries {
    override suspend fun run(runId: String) = router.current.agentQueries.run(runId)
    override suspend fun awaitRun(runId: String) = router.current.agentQueries.awaitRun(runId)
    override suspend fun runs() = router.current.agentQueries.runs()
    override suspend fun timeline(sessionId: String) = router.current.agentQueries.timeline(sessionId)
}

class SwitchableAgentInteractions(private val router: BackendRouter) : AgentInteractions {
    override suspend fun attach(sessionId: String): InteractionClient {
        val localScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val currentClient = MutableStateFlow<InteractionClient?>(null)
        val job = localScope.launch {
            router.activeBackend.collectLatest { backend ->
                val attached = runCatching { backend.agentInteractions.attach(sessionId) }.getOrNull()
                currentClient.value = attached
                try {
                    awaitCancellation()
                } finally {
                    if (currentClient.value === attached) currentClient.value = null
                    runCatching { attached?.close() }
                }
            }
        }
        return object : InteractionClient {
            override val rootSessionId: String = sessionId
            override val questions = currentClient.flatMapLatest { it?.questions ?: flowOf(emptyList()) }
            override val approvals = currentClient.flatMapLatest { it?.approvals ?: flowOf(emptyList()) }

            override fun answer(questionId: String, value: String) {
                currentClient.value?.answer(questionId, value)
            }

            override fun resolveApproval(requestId: String, allow: Boolean, rememberPattern: String?) {
                currentClient.value?.resolveApproval(requestId, allow, rememberPattern)
            }

            override fun close() {
                job.cancel()
                val old = currentClient.value
                currentClient.value = null
                runCatching { old?.close() }
                localScope.cancel()
            }
        }
    }
}

class SwitchableAgentPresentation(private val router: BackendRouter) : AgentPresentation {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    override val events: Flow<AgentDisplayEvent> = router.activeBackend.flatMapLatest { it.agentPresentation.events }
    override val terminalEvents: Flow<AgentTerminalEvent> = router.activeBackend.flatMapLatest { it.agentPresentation.terminalEvents }
    override val activeAutomationRuns: StateFlow<List<ActiveBackgroundRun>> =
        router.activeBackend.flatMapLatest { it.agentPresentation.activeAutomationRuns }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())
    override fun running(sessionId: String): Flow<Boolean> = router.activeBackend.flatMapLatest { it.agentPresentation.running(sessionId) }
    override fun live(sessionId: String): Flow<AgentLiveView?> = router.activeBackend.flatMapLatest { it.agentPresentation.live(sessionId) }
    override fun observeGoal(sessionId: String): StateFlow<Goal?> = router.current.agentPresentation.observeGoal(sessionId)
}

class SwitchableRuntimeTimelineUpdates(private val router: BackendRouter) : RuntimeTimelineUpdates {
    override val updates: Flow<RuntimeTimelineUpdate> = router.activeBackend.flatMapLatest { it.timelineUpdates.updates }
}

class SwitchableSessionPermissions(private val router: BackendRouter) : SessionPermissions {
    override fun observe(sessionId: String) = router.activeBackend.flatMapLatest { it.sessionPermissions.observe(sessionId) }
    override suspend fun requestChange(sessionId: String, mode: SessionPermission) =
        router.current.sessionPermissions.requestChange(sessionId, mode)
    override suspend fun confirmChange(sessionId: String, challengeId: String) =
        router.current.sessionPermissions.confirmChange(sessionId, challengeId)
    override suspend fun cancelChange(sessionId: String, challengeId: String) =
        router.current.sessionPermissions.cancelChange(sessionId, challengeId)
    override fun hasInteractionHost(sessionId: String): Boolean = router.current.sessionPermissions.hasInteractionHost(sessionId)
    override fun attachApprovalHost(sessionId: String): AutoCloseable =
        router.current.sessionPermissions.attachApprovalHost(sessionId)
    override fun pending(sessionId: String) = router.activeBackend.flatMapLatest { it.sessionPermissions.pending(sessionId) }
    override fun resolve(sessionId: String, requestId: String, allow: Boolean, rememberPattern: String?) =
        router.current.sessionPermissions.resolve(sessionId, requestId, allow, rememberPattern)
}

class SwitchableSessionTodoSource(private val router: BackendRouter) : SessionTodoSource {
    override fun list(sessionId: String) = router.activeBackend.flatMapLatest { it.todos.list(sessionId) }
    override suspend fun preload(sessionId: String) = router.current.todos.preload(sessionId)
}
