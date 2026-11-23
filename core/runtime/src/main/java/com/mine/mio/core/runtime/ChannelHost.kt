package com.mine.mio.core.runtime

import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.tool.ChannelInboundMessage
import com.mine.mio.core.domain.tool.ChannelOutboundMessage
import com.mine.mio.core.domain.tool.ChannelPluginDescriptor
import com.mine.mio.core.domain.tool.ChannelStatus
import com.mine.mio.core.domain.tool.ChannelStatusProvider
import com.mine.mio.core.domain.tool.ChannelTargetBinding
import com.mine.mio.core.domain.tool.PluginChannelAdapter
import com.mine.mio.core.domain.tool.userRunContext
import com.mine.mio.core.kernel.KernelEvent
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

// 宿主私有通道宿主（插件不可见）：
// 统一托管通道插件轮询生命周期、群聊缓冲、确定性路由、AgentKernel 入站投递与回复完成自动出站回发。
class ChannelHost(
    private val adapter: PluginChannelAdapter,
    private val runtime: AgentRuntime,
    private val sessions: SessionRepository,
    private val assistants: AssistantRepository,
    private val messages: MessageRepository,
    private val routeStore: ChannelRouteStore,
    private val scope: CoroutineScope,
    private val buffer: ChannelBuffer = ChannelBuffer(),
    private val onActiveChannelsChanged: (Int) -> Unit = {},
) : ChannelStatusProvider {

    private val _statuses = MutableStateFlow<Map<String, ChannelStatus>>(emptyMap())
    override val statuses: StateFlow<Map<String, ChannelStatus>> = _statuses.asStateFlow()

    private val pollJobs = mutableMapOf<String, Pair<Long, Job>>()
    private val latestDescriptors = mutableMapOf<String, ChannelPluginDescriptor>()

    init {
        startDescriptorObserver()
        startOutboundObserver()
    }

    private fun startDescriptorObserver() {
        scope.launch {
            adapter.descriptors.collect { list ->
                reconcilePlugins(list)
            }
        }
    }

    private fun startOutboundObserver() {
        scope.launch {
            val kernel = runtime.awaitReady()
            kernel.events.collect { event ->
                if (event is KernelEvent.TurnEnded && event.reason == "completed") {
                    dispatchOutbound(event.sessionId, event.messageId)
                }
            }
        }
    }

    private fun reconcilePlugins(list: List<ChannelPluginDescriptor>) {
        val currentIds = list.mapTo(hashSetOf()) { it.pluginId }
        val removed = pollJobs.keys.filter { it !in currentIds }
        removed.forEach { id ->
            pollJobs.remove(id)?.second?.cancel()
            latestDescriptors.remove(id)
            buffer.clearPlugin(id)
            routeStore.removeByPlugin(id)
        }
        val nextStatuses = LinkedHashMap<String, ChannelStatus>()
        var runnableCount = 0

        list.forEach { desc ->
            latestDescriptors[desc.pluginId] = desc
            val activeRoutes = routeStore.countByPlugin(desc.pluginId)
            when {
                !desc.enabled -> {
                    pollJobs.remove(desc.pluginId)?.second?.cancel()
                    nextStatuses[desc.pluginId] = ChannelStatus(desc.pluginId, ChannelStatus.State.IDLE, "已停用", activeRoutes)
                }
                desc.missingRequiredSettings.isNotEmpty() -> {
                    pollJobs.remove(desc.pluginId)?.second?.cancel()
                    nextStatuses[desc.pluginId] = ChannelStatus(
                        pluginId = desc.pluginId,
                        state = ChannelStatus.State.MISSING_CONFIG,
                        detail = "缺少必填配置：${desc.missingRequiredSettings.joinToString("、")}",
                        activeRoutes = activeRoutes,
                    )
                }
                else -> {
                    runnableCount++
                    val existing = pollJobs[desc.pluginId]
                    if (existing == null || existing.first != desc.configRevision || !existing.second.isActive) {
                        existing?.second?.cancel()
                        pollJobs[desc.pluginId] = desc.configRevision to launchPoller(desc)
                    }
                    val prev = _statuses.value[desc.pluginId]
                    nextStatuses[desc.pluginId] = prev?.copy(activeRoutes = activeRoutes)
                        ?: ChannelStatus(desc.pluginId, ChannelStatus.State.RUNNING, "运行中", activeRoutes)
                }
            }
        }
        _statuses.value = nextStatuses
        onActiveChannelsChanged(runnableCount)
    }

    private fun launchPoller(desc: ChannelPluginDescriptor): Job = scope.launch {
        var backoffMs = desc.pollIntervalMs.coerceAtLeast(500L)
        while (isActive) {
            try {
                val pending = mutableListOf<ChannelInboundMessage>()
                adapter.poll(desc.pluginId) { msg -> pending += msg }
                backoffMs = desc.pollIntervalMs.coerceAtLeast(500L)
                updateStatus(desc.pluginId, ChannelStatus.State.RUNNING, "运行中")
                for (msg in pending) {
                    handleInbound(desc, msg)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                MineLog.w("ChannelHost", "插件通道轮询异常：${desc.pluginId}", e)
                updateStatus(desc.pluginId, ChannelStatus.State.ERROR, e.message ?: e.javaClass.simpleName)
                backoffMs = (backoffMs * 2L).coerceAtMost(MAX_BACKOFF_MS)
            }
            delay(backoffMs)
        }
    }

    internal suspend fun handleInbound(desc: ChannelPluginDescriptor, msg: ChannelInboundMessage) {
        val turn = buffer.ingest(desc, msg) ?: return
        val sessionId = resolveSessionId(desc, turn.sessionKey, msg) ?: return
        routeStore.upsert(
            ChannelRouteRecord(
                sessionKey = turn.sessionKey,
                pluginId = desc.pluginId,
                sessionId = sessionId,
                chatId = msg.chatId,
                threadId = msg.threadId,
                lastMessageId = msg.messageId,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        val parts = buildList {
            if (turn.promptText.isNotBlank()) add(ChatMessagePart.Text(turn.promptText))
            turn.images.forEach { url -> if (url.isNotBlank()) add(ChatMessagePart.Image(url)) }
        }
        if (parts.isEmpty()) return
        val kernel = runtime.awaitReady()
        kernel.submit(
            TurnRequest.Send(
                sessionId = sessionId,
                input = parts,
                source = RunSource.EXTERNAL,
                context = sessions.userRunContext(sessionId),
            ),
        )
        updateStatus(desc.pluginId, ChannelStatus.State.RUNNING, "运行中", touched = true)
    }

    private suspend fun resolveSessionId(
        desc: ChannelPluginDescriptor,
        sessionKey: String,
        msg: ChannelInboundMessage,
    ): String? {
        when (val target = desc.targetBinding) {
            is ChannelTargetBinding.Session -> {
                if (sessions.getById(target.sessionId) != null) return target.sessionId
                updateStatus(desc.pluginId, ChannelStatus.State.ERROR, "绑定的目标会话不存在")
                return null
            }
            is ChannelTargetBinding.Assistant -> {
                return resolveOrCreateForAssistant(desc, sessionKey, target.assistantId, msg)
            }
            null -> {
                val fallback = assistants.assistantsNow().firstOrNull() ?: return null
                return resolveOrCreateForAssistant(desc, sessionKey, fallback.id, msg)
            }
        }
    }

    private suspend fun resolveOrCreateForAssistant(
        desc: ChannelPluginDescriptor,
        sessionKey: String,
        assistantId: String,
        msg: ChannelInboundMessage,
    ): String? {
        val existing = routeStore.bySessionKey(sessionKey)
        if (existing != null && sessions.getById(existing.sessionId) != null) {
            return existing.sessionId
        }
        val assistant = assistants.getById(assistantId) ?: run {
            updateStatus(desc.pluginId, ChannelStatus.State.ERROR, "绑定的目标助手不存在")
            return null
        }
        val now = System.currentTimeMillis()
        val label = msg.senderName.ifBlank { msg.chatId }.take(24)
        val newSession = ChatSession(
            id = UUID.randomUUID().toString(),
            title = "${desc.pluginName} · $label",
            assistantId = assistant.id,
            modelId = assistant.modelId,
            createdAt = now,
            updatedAt = now,
        )
        val baseConfig = assistants.assistantConfig(assistant.id)
        sessions.createSession(newSession) { baseConfig }
        return newSession.id
    }

    private suspend fun dispatchOutbound(sessionId: String, messageId: String?) {
        val route = routeStore.bySessionId(sessionId) ?: return
        val desc = latestDescriptors[route.pluginId]?.takeIf { it.enabled } ?: return
        val timeline = messages.getTimeline(sessionId).messages
        val assistantMsg = messageId?.let { id -> timeline.firstOrNull { it.id == id } }
            ?: timeline.lastOrNull { it.role == ChatRole.Assistant }
            ?: return
        val text = assistantMsg.parts
            .filterIsInstance<ChatMessagePart.Text>()
            .joinToString("\n") { it.content }
            .trim()
        val images = assistantMsg.parts
            .filterIsInstance<ChatMessagePart.Image>()
            .map { it.url }
            .filter { it.isNotBlank() }
        if (text == NO_REPLY_MARKER && images.isEmpty()) return
        if (text.isEmpty() && images.isEmpty()) return
        try {
            adapter.send(
                desc.pluginId,
                ChannelOutboundMessage(
                    chatId = route.chatId,
                    threadId = route.threadId,
                    replyToMessageId = route.lastMessageId,
                    text = text,
                    images = images,
                ),
            )
            updateStatus(desc.pluginId, ChannelStatus.State.RUNNING, "运行中", touched = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            MineLog.w("ChannelHost", "插件通道出站发送失败：${desc.pluginId}", e)
            updateStatus(desc.pluginId, ChannelStatus.State.ERROR, "发送失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun updateStatus(pluginId: String, state: ChannelStatus.State, detail: String, touched: Boolean = false) {
        val routes = routeStore.countByPlugin(pluginId)
        _statuses.update { map ->
            val prev = map[pluginId]
            map + (
                pluginId to ChannelStatus(
                    pluginId = pluginId,
                    state = state,
                    detail = detail,
                    activeRoutes = routes,
                    lastActivityAt = if (touched) System.currentTimeMillis() else (prev?.lastActivityAt ?: 0L),
                )
                )
        }
    }

    companion object {
        const val NO_REPLY_MARKER = "NO_REPLY"
        private const val MAX_BACKOFF_MS = 30_000L
    }
}
