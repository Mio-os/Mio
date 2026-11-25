package com.mine.mio.core.runtime

import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.tool.PluginDirectedEvent
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginRuntimeAdapter
import com.mine.mio.core.domain.tool.PluginRuntimeDescriptor
import com.mine.mio.core.domain.tool.PluginRuntimeEvent
import com.mine.mio.core.domain.tool.PluginRuntimeEventTypes
import com.mine.mio.core.domain.tool.PluginRuntimeStatus
import com.mine.mio.core.domain.tool.PluginRuntimeStatusProvider
import com.mine.mio.core.kernel.KernelEvent
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

// 精简插件后台调度器（core:runtime）：
// 只做三件事：1) 驱动声明了 runtime 的插件执行 onStart/onPoll；2) 向订阅方转发内核事件；3) 维护实时运行态与保活计数。
// 绝不内置任何具体平台路由、群聊缓冲或自动建会话规则——全部业务逻辑归外部插件自己实现。
class PluginDaemonRunner(
    private val adapter: PluginRuntimeAdapter,
    private val runtime: AgentRuntime,
    private val messages: MessageRepository,
    private val scope: CoroutineScope,
    private val onActivePluginsChanged: (Int) -> Unit = {},
) : PluginRuntimeStatusProvider {

    private val _statuses = MutableStateFlow<Map<String, PluginRuntimeStatus>>(emptyMap())
    override val statuses: StateFlow<Map<String, PluginRuntimeStatus>> = _statuses.asStateFlow()

    private val workerJobs = mutableMapOf<String, Pair<Long, Job>>()
    private val eventQueues = ConcurrentHashMap<String, Pair<Channel<PluginRuntimeEvent>, Job>>()
    private val latestDescriptors = ConcurrentHashMap<String, PluginRuntimeDescriptor>()
    private val runOrigins = ConcurrentHashMap<String, String>()
    private val outputs = PluginOutputDelivery(::runnableSubscribers, ::dispatchAsync)
    private val descriptorsReady = CompletableDeferred<Unit>()

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            runtime.kernel.deliveryEvents.collect { event ->
                descriptorsReady.await()
                handleKernelEvent(event)
            }
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            adapter.descriptors.collect { list ->
                reconcilePlugins(list)
                descriptorsReady.complete(Unit)
            }
        }
        scope.launch { adapter.directedEvents.collect(::handleDirectedEvent) }
    }

    fun registerPluginRun(runId: String, sessionId: String, pluginId: String) {
        runOrigins[runId] = pluginId
        if (runOrigins.size > MAX_TRACKED_RUNS) {
            runOrigins.keys.take(runOrigins.size - MAX_TRACKED_RUNS).forEach { runOrigins.remove(it) }
        }
    }

    fun unregisterPluginRun(runId: String, sessionId: String) {
        runOrigins.remove(runId)
    }

    fun notifyBackgroundResult(event: com.mine.mio.core.domain.tool.AgentEvent) {
        outputs.background(event)?.let(runtime.kernel::publishOutput)
    }

    fun notifySessionDeleted(sessionId: String) {
        val event = PluginRuntimeEvent(type = PluginRuntimeEventTypes.SESSION_DELETED, sessionId = sessionId)
        runnableSubscribers(PluginRuntimeEventTypes.SESSION_DELETED)
            .filter { PluginPermission.SESSIONS_READ.key in it.permissions || PluginPermission.SESSIONS_WRITE.key in it.permissions }
            .forEach { desc -> dispatchAsync(desc, event) }
    }

    private fun reconcilePlugins(list: List<PluginRuntimeDescriptor>) {
        val currentIds = list.mapTo(hashSetOf()) { it.pluginId }
        workerJobs.keys.filter { it !in currentIds }.forEach { id ->
            stopPlugin(id)
            latestDescriptors.remove(id)
        }
        val nextStatuses = LinkedHashMap<String, PluginRuntimeStatus>()
        var runnableCount = 0

        list.forEach { desc ->
            latestDescriptors[desc.pluginId] = desc
            when {
                !desc.enabled -> {
                    stopPlugin(desc.pluginId)
                    nextStatuses[desc.pluginId] = PluginRuntimeStatus(desc.pluginId, PluginRuntimeStatus.State.IDLE, "已停用")
                }
                desc.missingRequiredSettings.isNotEmpty() -> {
                    stopPlugin(desc.pluginId)
                    val detail = "缺少必填配置：${desc.missingRequiredSettings.joinToString("、")}"
                    nextStatuses[desc.pluginId] = PluginRuntimeStatus(desc.pluginId, PluginRuntimeStatus.State.MISSING_CONFIG, detail)
                }
                else -> {
                    runnableCount++
                    val existing = workerJobs[desc.pluginId]
                    if (existing == null || existing.first != desc.configRevision || !existing.second.isActive) {
                        if (existing != null) stopPlugin(desc.pluginId)
                        workerJobs[desc.pluginId] = desc.configRevision to launchWorker(desc)
                    }
                    nextStatuses[desc.pluginId] = _statuses.value[desc.pluginId]
                        ?: PluginRuntimeStatus(desc.pluginId, PluginRuntimeStatus.State.RUNNING, "运行中")
                }
            }
        }
        _statuses.value = nextStatuses
        onActivePluginsChanged(runnableCount)
    }

    private fun stopPlugin(pluginId: String) {
        workerJobs.remove(pluginId)?.second?.cancel()
        eventQueues.remove(pluginId)?.let { (ch, job) ->
            ch.close()
            job.cancel()
        }
        adapter.stop(pluginId)
    }

    private fun handleDirectedEvent(directed: PluginDirectedEvent) {
        val desc = latestDescriptors[directed.pluginId] ?: return
        val type = directed.event.type
        if (!desc.enabled || desc.missingRequiredSettings.isNotEmpty() || !desc.hasOnEvent || type !in desc.subscribedEvents) {
            return
        }
        if (type in PluginRuntimeEventTypes.WS_EVENTS && PluginPermission.WEBSOCKET.key !in desc.permissions) {
            return
        }
        dispatchAsync(desc, directed.event)
    }

    private fun launchWorker(desc: PluginRuntimeDescriptor): Job = scope.launch {
        if (desc.hasOnStart) {
            try {
                adapter.start(desc.pluginId)
                updateStatus(desc.pluginId, PluginRuntimeStatus.State.RUNNING, "运行中", touched = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                MineLog.w("PluginDaemon", "插件启动钩子异常：${desc.pluginId}", e)
                updateStatus(desc.pluginId, PluginRuntimeStatus.State.ERROR, e.message ?: e.javaClass.simpleName)
            }
        }
        if (!desc.hasOnPoll) {
            updateStatus(desc.pluginId, PluginRuntimeStatus.State.RUNNING, "运行中")
            return@launch
        }
        var backoffMs = desc.pollIntervalMs.coerceAtLeast(500L)
        while (isActive) {
            try {
                adapter.poll(desc.pluginId)
                backoffMs = desc.pollIntervalMs.coerceAtLeast(500L)
                updateStatus(desc.pluginId, PluginRuntimeStatus.State.RUNNING, "运行中")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                MineLog.w("PluginDaemon", "插件轮询异常：${desc.pluginId}", e)
                updateStatus(desc.pluginId, PluginRuntimeStatus.State.ERROR, e.message ?: e.javaClass.simpleName)
                backoffMs = (backoffMs * 2L).coerceAtMost(MAX_BACKOFF_MS)
            }
            delay(backoffMs)
        }
    }

    private suspend fun handleKernelEvent(event: KernelEvent) {
        when (event) {
            is KernelEvent.OutputReady -> outputs.ready(event, runOrigins[event.runId.value])
            is KernelEvent.TurnFailed -> handleTurnFailed(event)
            is KernelEvent.TurnEnded -> handleTurnEnded(event)
            else -> Unit
        }
    }

    private fun handleTurnFailed(event: KernelEvent.TurnFailed) {
        val runId = event.runId?.value
        val originPluginId = runId?.let { runOrigins[it] }
        val subscribers = runnableSubscribers(PluginRuntimeEventTypes.TURN_FAILED)
        subscribers.forEach { desc ->
            val self = originPluginId != null && originPluginId == desc.pluginId
            if (!self && PluginPermission.MESSAGES_READ.key !in desc.permissions) return@forEach
            dispatchAsync(
                desc,
                PluginRuntimeEvent(
                    type = PluginRuntimeEventTypes.TURN_FAILED,
                    sessionId = event.sessionId,
                    runId = runId,
                    error = event.message,
                    initiatedBySelf = self,
                ),
            )
        }
    }

    private suspend fun handleTurnEnded(event: KernelEvent.TurnEnded) {
        val runId = event.runId.value
        val originPluginId = runOrigins.remove(runId)
        if (event.reason != "completed") return

        val subscribers = runnableSubscribers(PluginRuntimeEventTypes.TURN_ENDED).filter { desc ->
            val self = originPluginId != null && originPluginId == desc.pluginId
            self || PluginPermission.MESSAGES_READ.key in desc.permissions
        }
        if (subscribers.isEmpty()) return

        val timeline = messages.getTimeline(event.sessionId).messages
        val assistantMsg = event.messageId?.let { id -> timeline.firstOrNull { it.id == id } }
            ?: timeline.lastOrNull { it.role == ChatRole.Assistant }
        val text = assistantMsg?.parts?.filterIsInstance<ChatMessagePart.Text>()
            ?.joinToString("\n") { it.content }?.trim().orEmpty()
        val images = assistantMsg?.parts?.filterIsInstance<ChatMessagePart.Image>()
            ?.map { it.url }?.filter { it.isNotBlank() }.orEmpty()

        subscribers.forEach { desc ->
            val self = originPluginId != null && originPluginId == desc.pluginId
            dispatchAsync(
                desc,
                PluginRuntimeEvent(
                    type = PluginRuntimeEventTypes.TURN_ENDED,
                    sessionId = event.sessionId,
                    runId = runId,
                    messageId = assistantMsg?.id ?: event.messageId,
                    reason = event.reason,
                    text = text,
                    images = images,
                    initiatedBySelf = self,
                ),
            )
        }
    }

    private fun runnableSubscribers(eventType: String): List<PluginRuntimeDescriptor> =
        latestDescriptors.values.filter { desc ->
            desc.enabled &&
                desc.missingRequiredSettings.isEmpty() &&
                desc.hasOnEvent &&
                eventType in desc.subscribedEvents
        }

    // 按插件单通道串行派发事件：保证 ws.open → ws.message → ws.closed 与 turn.ended 严格按到达顺序执行，避免 mio.kv 并发竞态。
    private fun dispatchAsync(desc: PluginRuntimeDescriptor, event: PluginRuntimeEvent) {
        val pair = eventQueues.computeIfAbsent(desc.pluginId) { pluginId ->
            val ch = Channel<PluginRuntimeEvent>(Channel.UNLIMITED)
            val job = scope.launch {
                for (ev in ch) {
                    try {
                        adapter.dispatchEvent(pluginId, ev)
                        updateStatus(pluginId, PluginRuntimeStatus.State.RUNNING, "运行中", touched = true)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        MineLog.w("PluginDaemon", "插件事件回调异常：$pluginId (${ev.type})", e)
                        updateStatus(pluginId, PluginRuntimeStatus.State.ERROR, "事件回调失败：${e.message ?: e.javaClass.simpleName}")
                    }
                }
            }
            ch to job
        }
        pair.first.trySend(event)
    }

    private fun updateStatus(pluginId: String, state: PluginRuntimeStatus.State, detail: String, touched: Boolean = false) {
        _statuses.update { map ->
            val prev = map[pluginId]
            val at = if (touched) System.currentTimeMillis() else (prev?.lastActivityAt ?: 0L)
            map + (pluginId to PluginRuntimeStatus(pluginId, state, detail, at))
        }
    }

    companion object {
        private const val MAX_BACKOFF_MS = 30_000L
        private const val MAX_TRACKED_RUNS = 512
    }
}
