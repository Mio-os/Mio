package com.mine.mio.core.runtime

import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.domain.tool.PluginDirectedEvent
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginRuntimeAdapter
import com.mine.mio.core.domain.tool.PluginRuntimeDescriptor
import com.mine.mio.core.domain.tool.PluginRuntimeEvent
import com.mine.mio.core.domain.tool.PluginRuntimeStatus
import com.mine.mio.core.domain.tool.PluginRuntimeStatusProvider
import com.mine.mio.core.domain.tool.PluginSignalEvents
import com.mine.mio.core.kernel.KernelEvent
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
import java.util.concurrent.atomic.AtomicLong

// 统一信号灯后台调度器（core:runtime）：
// 只做三件事：1) 驱动声明了 runtime 的插件执行 onStart/onPoll；2) 按统一信号灯订阅表（支持精确/前缀通配/custom.*）有序投递轻信号；3) 维护运行态与保活计数。
// 绝不内置任何具体平台路由或业务判断——与/或/过滤/丢弃全部由外部插件在 onEvent 中自主决策。
class PluginDaemonRunner(
    private val adapter: PluginRuntimeAdapter,
    private val runtime: AgentRuntime,
    private val scope: CoroutineScope,
    private val onActivePluginsChanged: (Int) -> Unit = {},
) : PluginRuntimeStatusProvider {

    private val _statuses = MutableStateFlow<Map<String, PluginRuntimeStatus>>(emptyMap())
    override val statuses: StateFlow<Map<String, PluginRuntimeStatus>> = _statuses.asStateFlow()

    private val workerJobs = mutableMapOf<String, Pair<Long, Job>>()
    private val eventQueues = ConcurrentHashMap<String, Pair<Channel<PluginRuntimeEvent>, Job>>()
    private val latestDescriptors = ConcurrentHashMap<String, PluginRuntimeDescriptor>()
    private val runOrigins = ConcurrentHashMap<String, String>()
    private val runOriginOrder = ArrayDeque<String>()
    private val emittedTurnErrorRuns = ConcurrentHashMap<String, Long>()
    private val emittedTurnErrorOrder = ArrayDeque<String>()
    private val signalSeq = AtomicLong(0L)
    private val outputs = PluginOutputDelivery(::emitSignal)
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
        synchronized(runOriginOrder) {
            runOriginOrder.addLast(runId)
            while (runOrigins.size > MAX_TRACKED_RUNS && runOriginOrder.isNotEmpty()) {
                runOrigins.remove(runOriginOrder.removeFirst())
            }
        }
    }

    fun unregisterPluginRun(runId: String, sessionId: String) {
        runOrigins.remove(runId)
    }

    fun notifyBackgroundResult(event: AgentEvent) {
        outputs.background(event)?.let(runtime.kernel::publishOutput)
    }

    fun notifySessionCreated(sessionId: String, assistantId: String? = null) {
        emitSignal(PluginRuntimeEvent(type = PluginSignalEvents.SESSION_CREATED, sessionId = sessionId, assistantId = assistantId))
    }

    fun notifySessionUpdated(sessionId: String, assistantId: String? = null) {
        emitSignal(PluginRuntimeEvent(type = PluginSignalEvents.SESSION_UPDATED, sessionId = sessionId, assistantId = assistantId))
    }

    fun notifySessionDeleted(sessionId: String, assistantId: String? = null) {
        emitSignal(PluginRuntimeEvent(type = PluginSignalEvents.SESSION_DELETED, sessionId = sessionId, assistantId = assistantId))
    }

    // 统一轻信号发射口：自动赋单调递增 seq 与时间戳，按订阅名单 + 隐私围栏精准投递；未订阅插件零唤醒。
    fun emitSignal(event: PluginRuntimeEvent, originPluginId: String? = null) {
        val type = event.type
        if (type == PluginSignalEvents.TURN_ERROR && !markTurnErrorOnce(event.runId)) return
        val subscribers = runnableSubscribers(type)
        if (subscribers.isEmpty()) return

        val stamped = event.copy(
            seq = if (event.seq > 0L) event.seq else signalSeq.incrementAndGet(),
            timestamp = if (event.timestamp > 0L) event.timestamp else System.currentTimeMillis(),
        )
        val owner = originPluginId ?: stamped.runId?.let { runOrigins[it] }
        val privacy = PluginSignalEvents.privacyOf(type)

        subscribers.forEach { desc ->
            val self = owner != null && owner == desc.pluginId
            val allowed = when (privacy) {
                PluginSignalEvents.SignalPrivacy.OPEN -> true
                PluginSignalEvents.SignalPrivacy.WEBSOCKET -> PluginPermission.WEBSOCKET.key in desc.permissions
                PluginSignalEvents.SignalPrivacy.SESSIONS_READ_OR_WRITE ->
                    PluginPermission.SESSIONS_READ.key in desc.permissions ||
                        PluginPermission.SESSIONS_WRITE.key in desc.permissions
                PluginSignalEvents.SignalPrivacy.SELF_OR_MESSAGES_READ ->
                    self || PluginPermission.MESSAGES_READ.key in desc.permissions
            }
            if (allowed) {
                dispatchAsync(desc, stamped.copy(initiatedBySelf = self))
            }
        }
    }

    private fun markTurnErrorOnce(runId: String?): Boolean {
        val key = runId?.takeIf { it.isNotBlank() } ?: return true
        val now = System.currentTimeMillis()
        if (emittedTurnErrorRuns.putIfAbsent(key, now) != null) return false
        synchronized(emittedTurnErrorOrder) {
            emittedTurnErrorOrder.addLast(key)
            while (emittedTurnErrorRuns.size > MAX_TRACKED_RUNS && emittedTurnErrorOrder.isNotEmpty()) {
                emittedTurnErrorRuns.remove(emittedTurnErrorOrder.removeFirst())
            }
        }
        return true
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
        if (!desc.enabled || desc.missingRequiredSettings.isNotEmpty() || !desc.hasOnEvent || !desc.subscribesTo(type)) {
            return
        }
        if (type in PluginSignalEvents.WS_EVENTS && PluginPermission.WEBSOCKET.key !in desc.permissions) {
            return
        }
        val stamped = directed.event.copy(
            seq = if (directed.event.seq > 0L) directed.event.seq else signalSeq.incrementAndGet(),
            timestamp = if (directed.event.timestamp > 0L) directed.event.timestamp else System.currentTimeMillis(),
        )
        dispatchAsync(desc, stamped)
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

    private fun handleKernelEvent(event: KernelEvent) {
        when (event) {
            is KernelEvent.OutputReady -> outputs.ready(event, runOrigins[event.runId.value])
            is KernelEvent.TurnFailed -> {
                val runId = event.runId?.value
                val owner = runId?.let { runOrigins[it] }
                emitSignal(
                    PluginRuntimeEvent(
                        type = PluginSignalEvents.TURN_ERROR,
                        sessionId = event.sessionId,
                        runId = runId,
                        error = event.message,
                    ),
                    originPluginId = owner,
                )
            }
            is KernelEvent.TurnEnded -> runOrigins.remove(event.runId.value)
            else -> Unit
        }
    }

    private fun runnableSubscribers(eventType: String): List<PluginRuntimeDescriptor> =
        latestDescriptors.values.filter { desc ->
            desc.enabled &&
                desc.missingRequiredSettings.isEmpty() &&
                desc.hasOnEvent &&
                desc.subscribesTo(eventType)
        }

    // 按插件单通道串行派发事件：保证 ws.* 与全套生命周期信号严格按到达顺序执行，避免 mio.kv 并发竞态。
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
                        MineLog.w("PluginDaemon", "插件事件回调异常：$pluginId/${ev.type}", e)
                        updateStatus(pluginId, PluginRuntimeStatus.State.ERROR, e.message ?: e.javaClass.simpleName)
                    }
                }
            }
            ch to job
        }
        pair.first.trySend(event)
    }

    private fun updateStatus(pluginId: String, state: PluginRuntimeStatus.State, detail: String, touched: Boolean = false) {
        val now = System.currentTimeMillis()
        _statuses.update { map ->
            val prev = map[pluginId]
            val activity = if (touched) now else (prev?.lastActivityAt ?: now)
            map + (pluginId to PluginRuntimeStatus(pluginId, state, detail, activity))
        }
    }

    companion object {
        private const val MAX_BACKOFF_MS = 60_000L
        private const val MAX_TRACKED_RUNS = 512
    }
}
