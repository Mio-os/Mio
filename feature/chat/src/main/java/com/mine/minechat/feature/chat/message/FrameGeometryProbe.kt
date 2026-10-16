package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import com.mine.minechat.core.model.log.MineLog
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * 「新块首次出现」的**逐帧几何**取证（TODO(debug) 结案后整体移除）。
 * **双窗口**：思考窗（②首个思考 chunk = 卡片首次组合）+ 正文窗（④正文首帧）——键盘窗独立住在
 * [FrameGeometryImeProbe]（同包 FrameGeometryProbeHost.kt）——
 * 同一帧流各自独立倒计时；f=0 = 该事件的「首个可见布局帧」。
 *
 * ## 已坐实（正文窗，5 窗口同签名）
 * ③与④同帧（7/7 轮差 0ms）；f=0 末项底边溢出锚线 +156、次帧归零；item 高度一帧
 * 690→846 无中间值 ⇒ `animateContentSize` 对首次组合不产生补间（内侧/外侧皆然）。
 * 本轮缺口：**②时刻的帧级几何**——此前窗口只对准 ④，② 在窗外数秒（现象①的取证盲区）。
 *
 * ## A：为什么必须量「元素级」高度（上一版缺陷）
 * 上一版读 `visibleItemsInfo.last().size` 当「末项高」⇒ 恒 15px 不变。**那是假的**：
 * 列表末尾是 `Spacer(scrollBottomAnchorSize = 5.dp)`（`MessageList.messageItems` 的
 * `key="scroll-bottom"`），5dp ≈ 15px。**量到的是锚点占位，不是正文气泡。**
 * 故本版改由 [GeoNode] 直接挂在**思考卡 / 正文块**上，各自报自己的高度。
 *
 * ## B：为什么不用 `listState.firstVisibleItemIndex`（上一版缺陷）
 * `Pin` 走 `requestScrollToItem(count + 4)`，该请求**先写进 `firstVisibleItemIndex`**、
 * 再由测量端 clamp 回真实位置 ⇒ 过渡期读到 `first=17 / 总数=13`（物理不可能）。
 * 本版一律取 **`visibleItemsInfo`**（布局后的世界），不再读 [LazyListState] 的请求态字段。
 *
 * ## C：可见项 key（回答「f0→f1 有没有换锚」）
 * 只记首项 key 与末 3 项 `index:size`，**不记全部项**。
 *
 * ## 节点注册为何不重蹈「全局单例串卡」
 * [GeoNode] **每个实例自带单调序号**，取高度时按 `label` 选**序号最大者**（= 最新组合的那张，
 * 即流式中的末尾消息）。多卡并存时不会互相覆盖（首轮 `ThinkingProbe` 全局单例的教训见其 KDoc）。
 *
 * ## 采样窗口（把同步 IO 压到最小）
 * 两窗各自只保留事件前后各 24 帧；窗口外一帧不写。落盘在**帧回调之外**执行，
 * 避免 48 行同步文件 IO 挤进同一帧自造卡顿（T17 教训）。
 */
internal object FrameGeometryProbe {
    private const val TAG = "GeoProbe"

    /** 键盘弧收官总闸（2026-10-14 九轮）：false = 全部采集/采样/落盘静默，挂点保留待唤醒
     *  （改 true 重编译即恢复取证）。运行时成本 ≈ 0。
     *  2026-10-16 待办 #37 三源生成期门根治真机验证通过（15 窗 / 0 点火 / 增高向 4-4 顶锚零回拉）；
     *  **用户令留观不回收**——保持 true 跑日常，回归随时留痕。 */
    internal const val GEO_ON = true

    /** 首帧前保留帧数。 */
    private const val BEFORE = 24

    /** 首帧后继续采集帧数（补偿若发生必在此窗口内）。 */
    private const val AFTER = 24

    /** 整轮兜底时限（**墙钟，不是帧数**）：思考可达 20s+，帧数上限会先于正文首帧耗尽。 */
    private const val MAX_WALL_MS = 600_000L

    /** 采集态（Compose 状态：`arm()` 置真 → Host 启帧循环 → 落盘后置假）。 */
    internal var armed by mutableStateOf(false)
        private set

    private val lock = Any()

    // 双窗口状态（思考窗②/正文窗④）：同一帧流，各自独立的环形缓冲与倒计时
    private val ringThinking = ArrayDeque<String>()
    private val ringAnswer = ArrayDeque<String>()
    private var thinkingSeen = false
    private var thinkingAfter = 0
    private var thinkingDone = false
    private var answerSeen = false
    private var answerAfter = 0
    private var answerDone = false
    private var frames = 0

    /** 最近一次 `Pin` 执行时刻（纳秒）。 */
    @Volatile
    private var lastPinNanos = 0L
    // 键盘窗的状态/标记/采集循环整体住在 FrameGeometryImeProbe（同包 FrameGeometryProbeHost.kt，
    // 2026-10-14 拆出：本文件加键盘窗后破 300 硬门）；sample() 读其 heightPx 与时刻字段。

    // ── 元素级几何登记处 ────────────────────────────────────────────────
    private val registry = ConcurrentHashMap<Int, GeoNode>()
    private val seqGen = AtomicInteger()

    internal fun nextSeq(): Int = seqGen.incrementAndGet()
    internal fun register(node: GeoNode) { registry[node.seq] = node }
    internal fun unregister(node: GeoNode) { registry.remove(node.seq) }

    /** 取某 label 下**序号最大**（最新组合）的节点；无则 null。 */
    private fun latest(label: String): GeoNode? {
        var best: GeoNode? = null
        for (n in registry.values) {
            if (n.label == label && (best == null || n.seq > best.seq)) best = n
        }
        return best
    }

    private fun heightOf(label: String): Int = latest(label)?.height ?: -1
    private fun topOf(label: String): Float = latest(label)?.top ?: Float.NaN

    /** 节点底边 y（top+height；键盘八轮：栏底=键盘顶缘、哨底=正文物理底边）；无则 NaN。 */
    private fun bottomOf(label: String): Float = latest(label)?.let { it.top + it.height } ?: Float.NaN

    /** 开一轮采集（点发送/继续时由 `ThinkingTimeline.send` 调用）。 */
    internal fun arm() {
        if (!GEO_ON) return
        synchronized(lock) {
            ringThinking.clear()
            ringAnswer.clear()
            thinkingSeen = false
            thinkingAfter = 0
            thinkingDone = false
            answerSeen = false
            answerAfter = 0
            answerDone = false
            frames = 0
            lastPinNanos = 0L
        }
        armed = true
    }

    /** `Pin` 指令已下发（`requestScrollToItem`）。 */
    internal fun notePin() {
        if (!GEO_ON) return
        lastPinNanos = System.nanoTime()
    }

    /** ②首个思考 chunk（卡片首次组合）—— 思考窗「后 24 帧」倒计时起点。 */
    internal fun noteThinkingFirstChunk() {
        if (!GEO_ON) return
        synchronized(lock) { thinkingSeen = true }
    }

    /** ④正文首帧到达 —— 正文窗「后 24 帧」倒计时起点。 */
    internal fun noteAnswerFirstFrame() {
        if (!GEO_ON) return
        synchronized(lock) { answerSeen = true }
    }

    /** 逐帧采样循环（仅 [armed] 期间运行；双窗各自收口，两窗齐了才解除武装）。 */
    internal suspend fun run(listState: LazyListState, followState: FollowState, padding: State<Float>) {
        // ⚠ 2026-10-13 事故：上一版用 `frames < MAX_FRAMES(2400)` 当兜底 ⇒ 120Hz 下仅 20 秒，
        // 而「点发送 → 思考结束」实测可达 23.9s（思考内容长时更久）。轮1 因此在正文首帧**之前**
        // 就耗尽帧数退出循环 ⇒ 整个窗口一帧都没落盘（该轮 GeoProbe 条数 = 0，铁证）。
        // 兜底必须用**墙钟**：帧上限与「思考时长」的量纲根本不可比。
        val startNanos = System.nanoTime()
        while (armed && (System.nanoTime() - startNanos) / 1_000_000 < MAX_WALL_MS) {
            var tDone = false
            var aDone = false
            withFrameNanos { frameNanos ->
                frames++
                val line = sample(listState, followState, padding.value, frameNanos)
                synchronized(lock) {
                    // 思考窗：收口后停止进料（窗口冻结，帧流继续喂正文窗）
                    if (!thinkingDone) {
                        ringThinking.addLast(line)
                        if (ringThinking.size > BEFORE + AFTER) ringThinking.removeFirst()
                        if (thinkingSeen) thinkingAfter++
                        if (thinkingSeen && thinkingAfter >= AFTER) tDone = true
                    }
                    // 正文窗：与旧单窗语义一致
                    if (!answerDone) {
                        ringAnswer.addLast(line)
                        if (ringAnswer.size > BEFORE + AFTER) ringAnswer.removeFirst()
                        if (answerSeen) answerAfter++
                        if (answerSeen && answerAfter >= AFTER) aDone = true
                    }
                }
            }
            // 落盘移到帧回调之外：48 行同步文件 IO 若挤在同一帧里会自造卡顿并污染测量
            if (tDone) {
                thinkingDone = true
                dumpWindow("思考", ringThinking)
            }
            if (aDone) {
                answerDone = true
                dumpWindow("正文", ringAnswer)
            }
            if (thinkingDone && answerDone) armed = false
        }
        // 兜底退出（某窗事件未到 / 用户中途放弃）：已齐照常、未齐也落盘，否则该轮无痕
        if (armed) {
            MineLog.w(TAG, "GEO 兜底退出（思考=$thinkingSeen 正文=$answerSeen 总帧=$frames）")
            if (!thinkingDone) dumpWindow("思考", ringThinking)
            if (!answerDone) dumpWindow("正文", ringAnswer)
            armed = false
        }
    }

    /** 采集一帧，格式化成落盘行（序号在 [dumpWindow] 时按各窗起点回填）。
     *  internal：键盘窗子探针 [FrameGeometryImeProbe] 复用同一条帧行。 */
    internal fun sample(
        listState: LazyListState,
        followState: FollowState,
        bottomPaddingPx: Float,
        frameNanos: Long,
    ): String {
        val info = listState.layoutInfo
        val vis = info.visibleItemsInfo
        val last = vis.lastOrNull()
        val overflow = if (last == null) 0
        else ((last.offset + last.size) - (info.viewportEndOffset - bottomPaddingPx)).toInt()
        // B：一律用 visibleItemsInfo（布局后世界），不读 listState 的请求态字段
        val firstItem = vis.firstOrNull()
        val sincePin = if (lastPinNanos == 0L) -1L else (frameNanos - lastPinNanos) / 1_000_000
        val tail = vis.takeLast(3).joinToString(",") { "${it.index}:${it.size}" }
        val firstKey = firstItem?.key?.toString()?.take(14) ?: "-"
        val thinkTop = topOf(LABEL_THINKING)
        // VP/PD/栏域/哨兵/锚线（2026-10-14 键盘二轮起逐步闭合）：PD 经 host 的 rememberUpdatedState
        // **活值**传入（旧冻参版 ±872 假象消灭，越线口径与观察器一致）；栏（ComposerBar 气泡）
        // 与哨兵（scroll-bottom 项）由 GeoNode 报根坐标——栏底≈键盘顶缘、哨底=正文物理底边、锚=越线基准
        val sinceImeDelta = FrameGeometryImeProbe.sinceDeltaMs(frameNanos)
        val sinceImeSend = FrameGeometryImeProbe.sinceSendMs(frameNanos)
        fun f(v: Float) = if (v.isNaN()) "-" else v.toInt().toString()
        return String.format(
            Locale.US,
            "越线=%+d 首=%d(%s)@%d 可见=%d 末3=[%s] 思考h=%d 正文h=%d 思考top=%s 正文top=%s " +
                "总数=%d 可前滚=%s 跟随=%s imeH=%d VP=%d PD=%d 栏top=%s 栏h=%s 栏底=%s 哨底=%s 锚=%d%s%s%s",
            overflow,
            firstItem?.index ?: -1, firstKey, firstItem?.offset ?: -1, vis.size, tail,
            heightOf(LABEL_THINKING), heightOf(LABEL_ANSWER),
            if (thinkTop.isNaN()) "-" else thinkTop.toInt().toString(),
            topOf(LABEL_ANSWER).let { if (it.isNaN()) "-" else it.toInt().toString() },
            info.totalItemsCount, listState.canScrollForward, followState.following,
            FrameGeometryImeProbe.heightPx,
            info.viewportEndOffset,
            bottomPaddingPx.toInt(),
            f(topOf(LABEL_BAR)), f(heightOf(LABEL_BAR).toFloat()), f(bottomOf(LABEL_BAR)),
            f(bottomOf(LABEL_SENTINEL)),
            (info.viewportEndOffset - bottomPaddingPx).toInt(),
            if (sincePin in 0..300) " pin后=${sincePin}ms" else "",
            if (sinceImeDelta in 0..300) " imeD后=${sinceImeDelta}ms" else "",
            if (sinceImeSend in 0..300) " imeS后=${sinceImeSend}ms" else "",
        )
    }

    /** 落盘一个窗口（[name] = 思考/正文；f=0 = 该窗事件的「首个可见布局帧」）。 */
    private fun dumpWindow(name: String, ring: ArrayDeque<String>) {
        val list = synchronized(lock) { ring.toList() }
        if (list.isEmpty()) return
        MineLog.w(TAG, "GEO ${name}窗开始 帧数=${list.size} (首帧前 $BEFORE / 后 $AFTER)")
        list.forEachIndexed { i, s ->
            MineLog.w(TAG, String.format(Locale.US, "GEO f=%+03d %s", i - BEFORE, s))
        }
        MineLog.w(TAG, "GEO ${name}窗结束")
    }

    internal const val LABEL_THINKING = "thinking"
    internal const val LABEL_ANSWER = "answer"
    internal const val LABEL_BAR = "bar"        // ComposerBar 气泡整域（键盘八轮：栏底≈键盘顶缘）
    internal const val LABEL_SENTINEL = "sentinel" // scroll-bottom 项：正文物理底边（键盘八轮）
}
// composable 挂载层（GeoNode / rememberGeoNode / FrameGeometryProbeHost）拆至同包
// FrameGeometryProbeHost.kt（2026-10-14：本文件加键盘窗后破 300 硬门）。
