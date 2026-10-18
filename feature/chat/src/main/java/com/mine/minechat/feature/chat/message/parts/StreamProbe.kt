package com.mine.minechat.feature.chat.message.parts

import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalView
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.log.ProbeGate
import java.util.Locale

/**
 * **流式思考卡展开卡顿取证 v2**（TODO(debug) 结案后整体移除；2026-10-18 十四拍装 / 十六拍升级：
 * 用户令「继续增加探针」——十五拍 A/C 双修后复验仍卡 ⇒ 盲区补测）。
 *
 * ## 升级点（十六拍）
 * - **任意点开即武装**（旧版只在流式期武装 ⇒ 已结束消息点开零记录 = 盲区，用户复验正落此）；
 * - **E 路消息项测量**：LazyList item 根整树每帧测量成本（列表重排嫌疑）；
 * - **F 路整卡绘制**：ThinkingBlock Surface 全链 draw 计时（含 hazeBlur 玻璃模糊——T7 专项实测
 *   底噪 15-16ms；**头号嫌疑 = 揭示动画高度逐帧变 ⇒ 模糊区域逐帧重算 ⇒ 每帧全价重模糊**，
 *   恰好解释「动画即卡、静止即顺」）；
 * - 帧时间轴宿主移 [MessageListBody]（列表级常驻一份，被动观测）。
 *
 * ## 手段（沿 BoxProbe 骨架：内存缓冲主线程无锁、OnPreDraw 被动不产帧、静息间隔不计）
 * 武装 = 任一思考卡点开（tap 自武装）；落盘 = 帧静息 1.5s（Handler 定时器）。平台口径由
 * adb gfxinfo framestats 外部对拍。
 */
internal object StreamProbe {
    private const val TAG = "StreamProbe"
    private const val FRAME_CAP = 1200
    private const val WORST_N = 12
    private const val JANK_MS = 17.5
    private const val IDLE_DUMP_MS = 1500L
    private const val FORCE_DUMP_MS = 10_000L

    /** 一帧记录：帧间隔 + 本帧内各路归因 + 事件注记。 */
    private class FrameRec {
        var dtMs = 0.0
        var cardMs = 0.0
        var itemMs = 0.0
        var cardDrawMs = 0.0
        var toolRecomposes = 0
        var scrollDx = 0L
        var note = ""
    }

    private var armed = false
    private var truncated = false
    private val frames = ArrayList<FrameRec>(FRAME_CAP)
    private var current: FrameRec? = null
    private var lastPreDrawNs = 0L
    private var lastScrollKey = 0L
    private val mainHandler = Handler(Looper.getMainLooper())
    private val idleDump = Runnable { if (armed) disarm("帧静息 ${IDLE_DUMP_MS}ms") }
    // 十六拍·a：静息落盘有死角——「中断生成把工具卡在 running」⇒ 呼吸动画永续 ⇒ 帧永不静息 ⇒
    // 永不落盘（真机实证：武装 3 分钟无倾倒）。补强制死线：武装 10s 无条件倾倒。
    private val forceDump = Runnable { if (armed) disarm("强制死线 ${FORCE_DUMP_MS}ms") }

    // A 路：tap → 内容首布局
    private var tapNanos = 0L
    private val tapResults = ArrayList<String>()

    fun arm() {
        if (!ProbeGate.ON || armed) return
        armed = true
        truncated = false
        frames.clear()
        current = null
        lastPreDrawNs = 0L
        tapResults.clear()
        mainHandler.removeCallbacks(idleDump)
        mainHandler.removeCallbacks(forceDump)
        mainHandler.postDelayed(idleDump, IDLE_DUMP_MS)
        mainHandler.postDelayed(forceDump, FORCE_DUMP_MS)
        MineLog.w(TAG, "武装（点开触发；静息 ${IDLE_DUMP_MS}ms 或死线 ${FORCE_DUMP_MS}ms 落盘）")
    }

    fun disarm(reason: String = "宿主离组") {
        if (!armed) return
        armed = false
        mainHandler.removeCallbacks(idleDump)
        mainHandler.removeCallbacks(forceDump)
        current?.let { finalize(it) }
        dump()
        frames.clear()
        current = null
        MineLog.w(TAG, "解除（$reason）：以上为本次全量取证")
    }

    /** 帧开关（OnPreDrawListener，主线程）：收上一帧、开新帧；续命静息落盘定时器。
     * [scrollKey] = G 路滚动位置指纹（首项 index×1e6 + offset）——逐帧差 = 滚动补偿环的直接量
     * （用户观察「顶部展开抖、中间展开顺」= 顶部生长扰动锚线 ⇒ 补偿逐帧介入 ⇒ 反馈环与动画互搏）。 */
    fun onPreDraw(nowNs: Long, scrollKey: Long) {
        if (!armed) return
        mainHandler.removeCallbacks(idleDump)
        mainHandler.postDelayed(idleDump, IDLE_DUMP_MS)
        current?.let {
            it.dtMs = (nowNs - lastPreDrawNs) / 1_000_000.0
            it.scrollDx = scrollKey - lastScrollKey
            finalize(it)
        }
        lastScrollKey = scrollKey
        if (frames.size >= FRAME_CAP) {
            if (!truncated) {
                truncated = true
                MineLog.w(TAG, "帧缓冲满 $FRAME_CAP，其后帧只汇总不入明细")
            }
            current = null
            lastPreDrawNs = nowNs
            return
        }
        current = FrameRec()
        lastPreDrawNs = nowNs
    }

    /** B 路：思考卡整卡测量耗时（流式增长 + 展开动画的每帧成本）。 */
    fun onCardMeasure(costNs: Long) {
        if (!armed) return
        val rec = current ?: return
        rec.cardMs += costNs / 1_000_000.0
    }

    /** E 路：消息项（LazyList item 根）整树测量耗时——列表重排的直接量。 */
    fun onItemMeasure(costNs: Long) {
        if (!armed) return
        val rec = current ?: return
        rec.itemMs += costNs / 1_000_000.0
    }

    /** F 路：思考卡整卡绘制耗时（含 hazeBlur——头号嫌疑：动画期每帧全价重模糊）。 */
    fun onCardDraw(costNs: Long) {
        if (!armed) return
        val rec = current ?: return
        rec.cardDrawMs += costNs / 1_000_000.0
    }

    /** C 路：工具行重组计数（呼吸 alpha 组合态读 ⇒ 每 vsync 一次；一次即证，次数即放大率）。 */
    fun onToolRecompose() {
        if (!armed) return
        val rec = current ?: return
        rec.toolRecomposes++
    }

    /** A 路起点：展开控制点击（状态变更前记，归因到点击帧；**自武装**）。 */
    fun onExpandTap() {
        if (!ProbeGate.ON) return
        if (!armed) arm()
        tapNanos = System.nanoTime()
        current?.let { it.note = it.note + "tap " }
    }

    /** A 路终点：隐藏步骤内容首次布局（tap → 首布局 = 点开帧组合 spike 的整帧代价）。 */
    fun onContentFirstLayout() {
        if (!armed || tapNanos == 0L) return
        val latencyMs = (System.nanoTime() - tapNanos) / 1_000_000.0
        tapNanos = 0L
        current?.let { it.note = it.note + "首布局=+${f1(latencyMs)}ms " }
        tapResults += "点开 →隐藏步骤首布局 +${f1(latencyMs)}ms"
    }

    private fun finalize(rec: FrameRec) {
        frames += rec
    }

    private fun dump() {
        if (frames.isEmpty()) {
            MineLog.w(TAG, "解除：无帧记录（全程未重绘）")
            return
        }
        // 静息间隔（>250ms 无重绘 = 生成间隙/停手，不是掉帧）：不进 jank/worst（BoxProbe 首轮教训）
        val active = frames.filter { it.dtMs < 250.0 }
        if (active.isEmpty()) {
            MineLog.w(TAG, "解除：${frames.size} 帧全部为静息间隔（无动画记录）")
            return
        }
        val dts = active.map { it.dtMs }.sorted()
        val janky = active.count { it.dtMs > JANK_MS }
        val cardMax = active.maxOf { it.cardMs }
        val itemMax = active.maxOf { it.itemMs }
        val drawMax = active.maxOf { it.cardDrawMs }
        val toolMax = active.maxOf { it.toolRecomposes }
        val scrollActive = active.count { it.scrollDx != 0L }
        val scrollMaxAbs = active.maxOf { kotlin.math.abs(it.scrollDx) }
        MineLog.w(
            TAG,
            "总结: 活跃帧=${active.size}(静息${frames.size - active.size}不计) 超预算=$janky " +
                "中位=${f1(dts[dts.size / 2])}ms 最大=${f1(dts.last())}ms | 卡测量max=${f1(cardMax)}ms " +
                "项测量max=${f1(itemMax)}ms 卡绘制max=${f1(drawMax)}ms 工具行重组max=${toolMax}次/帧 " +
                "G滚补偿=$scrollActive 帧有滚动(单帧最大位移 $scrollMaxAbs)",
        )
        active.sortedByDescending { it.dtMs }.take(WORST_N).forEach {
            MineLog.w(
                TAG,
                "worst dt=${f1(it.dtMs)}ms 卡测量=${f1(it.cardMs)} 项测量=${f1(it.itemMs)} " +
                    "卡绘制=${f1(it.cardDrawMs)} 工具行重组=${it.toolRecomposes}次 滚=${it.scrollDx} ${it.note}",
            )
        }
        tapResults.forEach { MineLog.w(TAG, "A路 $it") }
    }

    private fun f1(v: Double): String = String.format(Locale.US, "%.1f", v)
}

/** 帧时间轴宿主（MessageListBody 用，列表级一份）：OnPreDraw 被动观测不产帧，未武装零记录。
 * [listState] 喂 G 路滚动指纹（首项 index×1e6 + offset，逐帧差 = 滚动补偿环直接量）。 */
@Composable
internal fun StreamProbeHost(view: View, listState: LazyListState?) {
    if (!ProbeGate.ON) return
    DisposableEffect(view, listState) {
        val observer = view.viewTreeObserver
        val listener = ViewTreeObserver.OnPreDrawListener {
            val key = 1_000_000L * (listState?.firstVisibleItemIndex ?: 0) +
                (listState?.firstVisibleItemScrollOffset ?: 0)
            StreamProbe.onPreDraw(System.nanoTime(), key)
            true
        }
        runCatching { observer.addOnPreDrawListener(listener) }
        onDispose {
            runCatching { view.viewTreeObserver.removeOnPreDrawListener(listener) }
            StreamProbe.disarm()
        }
    }
}/** B 路挂点：思考卡整卡测量计时（调用处闸控：`if (ProbeGate.ON) … else this`）。 */
internal fun Modifier.streamCardMeasureProbe(): Modifier = layout { measurable, constraints ->
    val t0 = System.nanoTime()
    val placeable = measurable.measure(constraints)
    StreamProbe.onCardMeasure(System.nanoTime() - t0)
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** E 路挂点：消息项（LazyList item 根）整树测量计时（调用处闸控同上）。 */
internal fun Modifier.streamItemMeasureProbe(): Modifier = layout { measurable, constraints ->
    val t0 = System.nanoTime()
    val placeable = measurable.measure(constraints)
    StreamProbe.onItemMeasure(System.nanoTime() - t0)
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** F 路挂点：思考卡整卡绘制计时（须排在 .surface() 之外侧以罩住 hazeBlur；调用处闸控同上）。 */
internal fun Modifier.streamCardDrawProbe(): Modifier = drawWithContent {
    val t0 = System.nanoTime()
    drawContent()
    StreamProbe.onCardDraw(System.nanoTime() - t0)
}
