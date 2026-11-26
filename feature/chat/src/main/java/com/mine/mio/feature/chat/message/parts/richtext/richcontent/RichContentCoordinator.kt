package com.mine.mio.feature.chat.message.parts.richtext.richcontent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// 富内容图表协调器：串行队列 + settle 去抖流式门 + 代次护栏 + 取消 + 超时降级。
// 契约：流式期不入队、内容稳定一个窗后才渲；任务出队与结果写入前双重验代次，作废迟到的旧结果；
// 同代次重复 request 幂等 no-op，Failed 不自动重试；
// 全部入口须在 scope 的单线程语境（生产 = Main.immediate）调用。渲染本体隔在 RichRenderEngine。
internal class RichContentCoordinator(
    private val scope: CoroutineScope,
    private val engine: RichRenderEngine,
    private val config: RichCoordinatorConfig = RichCoordinatorConfig(),
    // 暖仓快道的反查仓（null = 禁用，单测不注入即纯引擎语义）。
    private val store: RichContentSnapshotStore? = null,
) {
    // blockKey → 状态流（UI 观察口；getOrPut 创建，Idle 起步）。
    private val states = LinkedHashMap<String, MutableStateFlow<RichBlockState>>(16, 0.75f, true)
    private val leases = HashMap<String, Int>()

    // blockKey → 当前代次（最新 request 的 revision；cancel 即撤）。
    private val revisions = mutableMapOf<String, String>()

    // blockKey → settle 去抖 job（流式门）。
    private val debounce = mutableMapOf<String, Job>()

    // 载荷内存仓：键 = (language, source)，LRU 上限 8；换版本重访命中即同帧恢复，宽/主题取上次渲染原样。
    private val payloadMemory = com.mine.mio.core.model.cache.WeightedLruCache<RichContentSnapshotStore.Key, RichSnapshotPayload>(8, 8L * 1024 * 1024) {
        _, payload -> payload.svg.length * 5L + 128L
    }

    // 串行任务队列（单 worker，引擎一次一任务）。
    private val queue = Channel<RichRenderSpec>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (job in queue) execute(job)
        }
    }

    // 观察指定块的任务状态（未请求也安全——Idle 流）。
    fun stateFor(id: RichBlockId): StateFlow<RichBlockState> = flowFor(id.key)
    fun isCurrent(spec: RichRenderSpec): Boolean = revisions[spec.id.key] == spec.revision

    fun retain(id: RichBlockId): AutoCloseable {
        val key = id.key
        leases[key] = (leases[key] ?: 0) + 1
        return AutoCloseable {
            val remaining = checkNotNull(leases[key]) - 1
            if (remaining == 0) leases.remove(key) else leases[key] = remaining
            trimStates()
        }
    }

    // 全队列空转（内存阶梯的宿主判据）：无 Pending/Rendering 块 ⇒ 宿主可安全释放空闲 WebView。
    fun isIdle(): Boolean = states.values.all {
        it.value !is RichBlockState.Pending && it.value !is RichBlockState.Rendering
    }

    // 请求渲染（幂等/流式门/代次见类注释契约）。
    fun request(spec: RichRenderSpec) {
        val key = spec.id.key
        val flow = flowFor(key)
        if (revisions[key] == spec.revision && flow.value != RichBlockState.Idle) return
        revisions[key] = spec.revision
        flow.value = RichBlockState.Pending
        debounce.remove(key)?.cancel()
        debounce[key] = scope.launch {
            delay(config.settleMs)
            if (revisions[key] != spec.revision) return@launch
            queue.trySend(spec)
        }
        if (store != null) scope.launch { warmRestore(spec) } // 暖仓快道：命中即直填并顶掉 settle
    }

    // 暖仓快道：request 同程对卡片自算源码（换肤/宏展开后的真文本）反查磁盘仓——命中即 restore
    // 直填（跳过 settle/队列/引擎）；未命中零扰动走原路径。恢复前复验代次，不作僵尸恢复。
    private suspend fun warmRestore(spec: RichRenderSpec) {
        // 内存先行——同帧恢复；代次不符（已被顶/取消）即弃，不作僵尸恢复。
        payloadMemory.get(spec.snapshotKey())?.let { payload ->
            if (revisions[spec.id.key] != spec.revision) return // 已被顶/取消：不作僵尸恢复
            restore(spec, payload)
            return
        }
        val s = store ?: return
        val key = spec.snapshotKey()
        val payload = s.get(key) ?: return
        if (revisions[spec.id.key] != spec.revision) return // 已被顶/取消：不作僵尸恢复
        payloadMemory.put(key, payload)
        restore(spec, payload)
    }

    // 取消（删消息/重生成/切会话）：撤代次 + 弃排队 + 作废在飞（结果到不了状态流）。
    fun cancel(id: RichBlockId) {
        val key = id.key
        debounce.remove(key)?.cancel()
        revisions.remove(key)
        flowFor(key).value = RichBlockState.Idle
    }

    // 装载期预恢复：把磁盘仓读出的产物直接回填 Ready——不排队不去抖，赶在冷组合之前换上快照卡；
    // 代次不符由卡自身 request 照常覆盖重渲。同代次已 Ready 不换 payload 实例。
    // 须在 scope 的单线程语境调用。
    fun restore(spec: RichRenderSpec, payload: RichSnapshotPayload) {
        val key = spec.id.key
        val requested = revisions[key]
        if (requested != null && requested != spec.revision) return
        if (revisions[key] == spec.revision && flowFor(key).value is RichBlockState.Ready) return
        revisions[key] = spec.revision
        debounce.remove(key)?.cancel() // 同代次在抖动的 settle job 已无意义；异代次的其护栏自弃
        flowFor(key).value = RichBlockState.Ready(payload)
        trimStates()
    }

    private suspend fun execute(spec: RichRenderSpec) {
        val key = spec.id.key
        val flow = flowFor(key)
        if (revisions[key] != spec.revision) return // 出队即弃（被顶/被取消）
        flow.value = RichBlockState.Rendering
        val outcome = try {
            Result.success(withTimeoutOrNull(config.deadlineMs(spec.language)) { engine.render(spec) })
        } catch (e: CancellationException) {
            throw e // 协程取消必须穿透（runCatching 吞取消 = 僵尸 worker）
        } catch (e: Exception) {
            Result.failure(e)
        }
        if (revisions[key] != spec.revision) return // 在飞作废护栏（写入前双校验）
        val payload = outcome.getOrNull()
        if (payload != null) payloadMemory.put(spec.snapshotKey(), payload)
        flow.value = when {
            outcome.isFailure -> RichBlockState.Failed(outcome.exceptionOrNull()?.message ?: "engine-failure")
            payload == null -> RichBlockState.Failed("timeout")
            else -> RichBlockState.Ready(payload)
        }
        trimStates()
    }

    private fun flowFor(key: String): MutableStateFlow<RichBlockState> =
        states.getOrPut(key) { MutableStateFlow(RichBlockState.Idle) }

    private fun trimStates() {
        fun cost(value: RichBlockState): Long = 128L + ((value as? RichBlockState.Ready)?.payload?.svg?.length ?: 0) * 5L
        var bytes = states.values.sumOf { cost(it.value) }
        val iterator = states.iterator()
        while ((states.size > 256 || bytes > 8L * 1024 * 1024) && iterator.hasNext()) {
            val (key, flow) = iterator.next()
            if (key in leases || flow.value is RichBlockState.Pending || flow.value is RichBlockState.Rendering) continue
            bytes -= cost(flow.value)
            iterator.remove()
            revisions.remove(key)
        }
    }
}
