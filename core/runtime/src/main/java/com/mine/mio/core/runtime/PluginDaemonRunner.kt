package com.mine.mio.core.runtime

import com.mine.mio.core.domain.repository.MessageRepository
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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
    private val latestDescriptors = ConcurrentHashMap<String, PluginRuntimeDescriptor>()
    private val runOrigins = ConcurrentHashMap<String, String>()
    private val activeRunBySession = ConcurrentHashMap<String, String>()

    init {
        scope.launch { adapter.descriptors.collect(::reconcilePlugins) }
        scope.launch {
            val kernel = runtime.awaitReady()
            kernel.events.collect(::handleKernelEvent)
        }
    }

    fun registerPluginRun(runId: String, sessionId: String, pluginId: String) {
        runOrigins[runId] = pluginId
        activeRunBySession.putIfAbsent(sessionId, runId)
        if (runOrigins.size > MAX_TRACKED_RUNS) {
            runOrigins.keys.take(runOrigins.size - MAX_TRACKED_RUNS).forEach { runOrigins.remove(it) }
        }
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
            workerJobs.remove(id)?.second?.cancel()
            latestDescriptors.remove(id)
        }
        val nextStatuses = LinkedHashMap<String, PluginRuntimeStatus>()
        var runnableCount = 0

        list.forEach { desc ->
            latestDescriptors[desc.pluginId] = desc
            when {
                !desc.enabled -> {
                    workerJobs.remove(desc.pluginId)?.second?.cancel()
                    nextStatuses[desc.pluginId] = PluginRuntimeStatus(desc.pluginId, PluginRuntimeStatus.State.IDLE, "已停用")
                }
                desc.missingRequiredSettings.isNotEmpty() -> {
                    workerJobs.remove(desc.pluginId)?.second?.cancel()
                    val detail = "缺少必填配置：${desc.missingRequiredSettings.joinToString("、")}"
                    nextStatuses[desc.pluginId] = PluginRuntimeStatus(desc.pluginId, PluginRuntimeStatus.State.MISSING_CONFIG, detail)
                }
                else -> {
                    runnableCount++
                    val existing = workerJobs[desc.pluginId]
                    if (existing == null || existing.first != desc.configRevision || !existing.second.isActive) {
                        existing?.second?.cancel()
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
            is KernelEvent.TurnStarted -> activeRunBySession[event.sessionId] = event.runId.value
            is KernelEvent.TurnFailed -> handleTurnFailed(event)
            is KernelEvent.TurnEnded -> handleTurnEnded(event)
            else -> Unit
        }
    }

    private fun handleTurnFailed(event: KernelEvent.TurnFailed) {
        val runId = activeRunBySession[event.sessionId]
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
        activeRunBySession.remove(event.sessionId, runId)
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

    private fun dispatchAsync(desc: PluginRuntimeDescriptor, event: PluginRuntimeEvent) {
        scope.launch {
            try {
                adapter.dispatchEvent(desc.pluginId, event)
                updateStatus(desc.pluginId, PluginRuntimeStatus.State.RUNNING, "运行中", touched = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                MineLog.w("PluginDaemon", "插件事件回调异常：${desc.pluginId} (${event.type})", e)
                updateStatus(desc.pluginId, PluginRuntimeStatus.State.ERROR, "事件回调失败：${e.message ?: e.javaClass.simpleName}")
            }
        }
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
