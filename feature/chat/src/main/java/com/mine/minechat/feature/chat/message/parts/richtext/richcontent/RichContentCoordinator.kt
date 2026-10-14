package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 富内容**图表协调器**（方案 §3.3，一等组件 D7）：串行队列 + 代次护栏 + 取消 + 超时降级 +
 * 流式门（settle 去抖）。渲染本体隔在 [RichRenderEngine]（WebView 壳/直载/缓存命中），
 * 协调器纯 JVM 逻辑零 Android——单测直喂假引擎。
 *
 * ## 契约（逐条钉死）
 * - **流式门（流式期不渲·落定才渲）**：`request` 起一个 settle 去抖窗（150ms 默认，2026-10-11
 *   由 50 提升——真机 delta 间隔抖动实测见 [RichCoordinatorConfig]）；窗口内同块
 *   再 request（内容增长 ⇒ 新代次）⇒ 窗口重置——流式增长永不入队，内容稳定一个窗后才渲。
 *   「落定信号」由此覆盖（DB 消息天然稳定；落定后的重组合走幂等分支零额外任务）。
 * - **代次护栏（blockId+revision）**：任务**出队时**与**结果写入前**双重校验当前代次——
 *   出队不符丢弃（被顶/被取消的排队任务），写入不符丢弃（在飞旧回调）。swipe/重生成/编辑
 *   使「落定后再变」成常态，这是硬契约（D7）不是优化。
 * - **取消 = 作废不是中止**：`cancel` 撤代次 + 排队任务出队即弃 + 在飞结果写入即弃；
 *   引擎层已派发的原生调用不可中断（坑点 #2），迟到结果由护栏丢弃。
 * - **超时降级**：`withTimeoutOrNull` 到点 ⇒ [RichBlockState.Failed]（"timeout"）⇒ 卡片降级
 *   源码卡；被超时取消的引擎协程照常走护栏（其结果到不了状态流）。
 * - **失败不毒化队列**：引擎异常 ⇒ 该块 Failed；worker 存活继续消费后续任务。
 * - **幂等**：同代次且状态非 Idle 的重复 request 为 no-op（Ready 定格 / Pending·Rendering 在飞）；
 *   **Failed 同代次不自动重试**（降级定格——换内容或宽度才成新代次）。
 * - **线程纪律**：全部入口（request/cancel/stateFor）须在 [scope] 的单线程语境调用
 *   （生产 = 宿主 Main.immediate；测试 = TestDispatcher——同 LruMap「仅限主线程」契约先例）。
 */
internal class RichContentCoordinator(
    private val scope: CoroutineScope,
    private val engine: RichRenderEngine,
    private val config: RichCoordinatorConfig = RichCoordinatorConfig(),
) {
    /** blockKey → 状态流（UI 观察口；getOrPut 创建，Idle 起步）。 */
    private val states = mutableMapOf<String, MutableStateFlow<RichBlockState>>()

    /** blockKey → 当前代次（最新 request 的 revision；cancel 即撤）。 */
    private val revisions = mutableMapOf<String, String>()

    /** blockKey → settle 去抖 job（流式门）。 */
    private val debounce = mutableMapOf<String, Job>()

    /** 串行任务队列（单 worker ⇒ 引擎一次一任务，单实例物理约束 D4）。 */
    private val queue = Channel<RichRenderSpec>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (spec in queue) execute(spec)
        }
    }

    /** 观察指定块的任务状态（未请求也安全——Idle 流）。 */
    fun stateFor(id: RichBlockId): StateFlow<RichBlockState> = flowFor(id.key)

    /**
     * 门 v3 中间发射（L1 可显示帧；2026-10-11）：宿主接引擎 [onIntermediate] 转进来。**与最终写入
     * 同权代次校验**（取消/被顶/激活抢占 ⇒ 迟到中间帧照弃）；StateFlow 语义对账：conflation 只吞
     * 被超越的中间值、永不吞最新值 ⇒ 最终必达；raster 是 ByteArray、data class equals = 引用相等 ⇒
     * equals 合并在本链不触发、双发射恒可观察；L1→L2 时距 ≥ floor−首探针 ≫ collector 挂起窗
     * （验收 T1–T5 钉，RichDualEmissionTest）。**中间帧不落盘**（put 只在最终路径）。
     */
    fun emitIntermediate(spec: RichRenderSpec, payload: RichSnapshotPayload) {
        val key = spec.id.key
        if (revisions[key] != spec.revision) return // 旧代次中间帧：弃
        flowFor(key).value = RichBlockState.Ready(payload)
    }

    /**
     * 全队列空转（T13 内存阶梯的宿主判据）：无 Pending/Rendering 块 ⇒ 无在飞/排队/去抖中
     * 的任务 ⇒ 宿主可安全释放空闲 WebView。Ready/Failed/Idle = 终态或从未请求，不阻塞释放。
     */
    fun isIdle(): Boolean = states.values.all {
        it.value !is RichBlockState.Pending && it.value !is RichBlockState.Rendering
    }

    /** 请求渲染（幂等/流式门/代次见类 KDoc 契约）。 */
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
    }

    /** 取消（删消息/重生成/切会话）：撤代次 + 弃排队 + 作废在飞（结果到不了状态流）。 */
    fun cancel(id: RichBlockId) {
        val key = id.key
        debounce.remove(key)?.cancel()
        revisions.remove(key)
        flowFor(key).value = RichBlockState.Idle
    }

    /**
     * 装载期预恢复（2026-10-14 滚动卡顿治理续）：把已从磁盘仓读出的产物**直接回填**
     * [RichBlockState.Ready]——不排队不去抖：流式门为流式内容而设，这里恢复的是稳定库内容，
     * 绕开 150ms settle 窗才能赶在冷组合之前（Idle 源码卡闪一帧 → Ready 才换快照卡 = 症状本体，
     * 首帧=终帧铁律）。后续卡片内同代次 request 命中幂等分支零任务；代次不符（换宽/换肤/内容变）
     * ⇒ 卡自身 request 照常覆盖重渲——预恢复永不挡正路，输掉竞速也只是回到旧行为。
     * 幂等实例护栏：同代次且已 Ready ⇒ 不换 payload 实例（位图缓存按字节实例键命中，换实例 = 白解码）。
     * 线程纪律同 request：须在 [scope] 的单线程语境（生产 = Main.immediate）调用。
     */
    fun restore(spec: RichRenderSpec, payload: RichSnapshotPayload) {
        val key = spec.id.key
        if (revisions[key] == spec.revision && flowFor(key).value is RichBlockState.Ready) return
        revisions[key] = spec.revision
        debounce.remove(key)?.cancel() // 同代次在抖动的 settle job 已无意义；异代次的其护栏自弃
        flowFor(key).value = RichBlockState.Ready(payload)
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
        flow.value = when {
            outcome.isFailure -> RichBlockState.Failed(outcome.exceptionOrNull()?.message ?: "engine-failure")
            payload == null -> RichBlockState.Failed("timeout")
            else -> RichBlockState.Ready(payload)
        }
    }

    private fun flowFor(key: String): MutableStateFlow<RichBlockState> =
        states.getOrPut(key) { MutableStateFlow(RichBlockState.Idle) }
}
