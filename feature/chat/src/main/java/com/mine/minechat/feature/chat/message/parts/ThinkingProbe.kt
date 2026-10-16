package com.mine.minechat.feature.chat.message.parts

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.log.ProbeGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * 思考容器复现取证（**TODO(debug) 结案后整体移除**）。
 *
 * ## 首轮教训（为什么重写）
 * 首轮把 top/bottom 放在全局 object 里 ⇒ **多张卡互相覆盖**，量到的是「最后布局的那张」而非
 * 「你点的那张」。铁证：`#6 点击 y=445 卡高=132`——y 比卡高还大，点在卡外却记为卡内；且 12 次
 * 点击卡高恒 132（真展开必然变高）。故本轮改为**每张卡各持一个 [ThinkingProbeNode]**。
 *
 * ## 判别口径（回答「往上还是往下」）
 * 只需要**被点那张卡自己**的几何，`Δh`（自身高度）与 `Δtop`（屏幕位移）就能把情形分开：
 *  - `Δh>0 且 Δtop≈0`        ⇒ **向下长**（顶边不动，底边下移）
 *  - `Δh>0 且 Δtop≈-Δh`      ⇒ **向上长**（底边不动，顶边上移 —— 贴底钉住把底边锁了）
 *  - 介于两者之间             ⇒ 卡片增高与列表滚动同时发生（按比例分）
 * 这就是首轮缺的那一环：**必须扣掉列表滚动位移**，否则「卡片长高」和「列表在滚」混为一谈。
 * 另记 [listFollowing] / [listScrolling]——用来验证「方向不一致 = 贴底跟随态不同」这一假设。
 *
 * **为什么低频**：日志 sink 是同步文件 IO，逐帧打点自身会造成卡顿并污染测量（T17 教训）。
 * 几何只在内存留存最新值（@Volatile，不触发重组），仅「点击时 / +200ms / +700ms」各记一行。
 */
internal object ThinkingProbe {
    private const val TAG = "ThinkProbe"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val seq = AtomicInteger()

    /** 列表是否贴底跟随 / 是否在滚 / 首可见下标 / 总数（`MessageList` 用 snapshotFlow 持续镜像）。 */
    @Volatile
    internal var listFollowing = false

    @Volatile
    internal var listScrolling = false

    @Volatile
    internal var firstVisibleIndex = -1

    @Volatile
    internal var totalItems = -1

    /** 钉底线（视口底 − 底部内边距）：**若卡底恒等于此值，即证明是贴底钉底锁住了底边**。 */
    @Volatile
    internal var anchorLineY = Float.NaN

    /** 点击发生（**在状态变更之前**记录，否则读到的不是点击前几何）。 */
    internal fun onTap(node: ThinkingProbeNode, x: Float, y: Float) {
        val n = seq.incrementAndGet()
        val t0 = node.top
        val b0 = node.bottom
        val h0 = b0 - t0
        val atAnchor = if (anchorLineY.isNaN()) "?" else if (abs(b0 - anchorLineY) <= 2f) "是" else "否"
        MineLog.w(
            TAG,
            "#$n 点击 x=${x.toInt()} y=${y.toInt()} 卡高=${h0.toInt()} 落点=${zone(y, h0)} " +
                "跟随=$listFollowing 滚动中=$listScrolling 卡底在钉底线=$atAnchor" +
                "(钉底线=${anchorLineY.toInt()}) 首可见=$firstVisibleIndex/$totalItems | " +
                "前 top=${t0.toInt()} bot=${b0.toInt()}",
        )
        val start = System.nanoTime()
        scope.launch {
            delay(200)
            report(n, node, start, "200ms", t0, b0)
            delay(500)
            report(n, node, start, "700ms", t0, b0)
        }
    }

    private fun report(n: Int, node: ThinkingProbeNode, start: Long, mark: String, t0: Float, b0: Float) {
        val t1 = node.top
        val b1 = node.bottom
        val elapsed = (System.nanoTime() - start) / 1_000_000
        MineLog.w(
            TAG,
            "#$n +$mark(实${elapsed}ms) top=${t1.toInt()} bot=${b1.toInt()} h=${(b1 - t1).toInt()} " +
                "Δh=${((b1 - t1) - (b0 - t0)).toInt()} Δtop=${(t1 - t0).toInt()} 跟随=$listFollowing " +
                "滚动中=$listScrolling ⇒ ${verdict(t0, b0, t1, b1)}",
        )
    }

    /** 落点分区（按卡内相对高度粗分；仅辅助定位，判定方向不依赖它）。 */
    private fun zone(y: Float, h: Float): String = when {
        h <= 0f -> "?(无几何)"
        y < 0f -> "卡外(上)"
        y > h -> "卡外(下)"
        y < h * 0.3f -> "上部"
        y < h * 0.6f -> "中部"
        else -> "下部"
    }

    /** 分离「自身增高」与「列表滚动位移」——两个方向问题的唯一客观判据。 */
    private fun verdict(t0: Float, b0: Float, t1: Float, b1: Float): String {
        if (t0.isNaN() || t1.isNaN()) return "无几何"
        val dTop = t1 - t0
        val dBot = b1 - b0
        val grew = (b1 - t1) - (b0 - t0)
        // 判据用「哪条边钉住」而不是拿 dTop 凑等式（上一版 grew<0 时全部落到「混合」，是判据写错了）：
        // 顶边不动 = 卡片向下长/向上收；底边不动 = 卡片向上长/向下收。
        return when {
            abs(grew) <= 2f && abs(dTop) <= 3f -> "无变化"
            abs(grew) <= 2f -> "仅列表滚动(尺寸未变)"
            grew > 2f && abs(dTop) <= 3f -> "向下长(顶钉住)"
            grew > 2f && abs(dBot) <= 3f -> "向上长(底钉住)"
            grew < -2f && abs(dTop) <= 3f -> "向上收(顶钉住·底上移)"
            grew < -2f && abs(dBot) <= 3f -> "向下收(底钉住·顶下移)"
            else -> "混合(增高${grew.toInt()} 顶移${dTop.toInt()} 底移${dBot.toInt()})"
        }
    }

    /** 思考原文尾部取证：尾换行数、尾空白总长、末 3 行行宽、末 60 字符（换行转义）。 */
    fun contentTail(where: String, content: String) {
        if (content.isEmpty()) {
            MineLog.w(TAG, "文本[$where] **空文本**")
            return
        }
        val lines = content.split('\n')
        val tailWidths = lines.takeLast(3).joinToString(",") { it.length.toString() }
        val tail = content.takeLast(60)
            .replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
        MineLog.w(
            TAG,
            "文本[$where] len=${content.length} 行数=${lines.size} 尾换行=${trailingNewlines(content)} " +
                "尾空白=${trailingWhitespace(content)} 末3行宽=[$tailWidths] 尾=[$tail]",
        )
    }

    /** 步骤结构概要：判别「多出来的行」是否是一个内容为空的思考步骤（空步骤行假设）。 */
    fun stepsShape(steps: List<ChatMessagePart>) {
        val shape = steps.mapIndexed { i, part ->
            when (part) {
                is ChatMessagePart.Thinking ->
                    "[$i]思考 len=${part.content.length} 尾换行=${trailingNewlines(part.content)} 结束=${part.finishedAt != null}"
                is ChatMessagePart.Tool -> "[$i]工具(${part.name})"
                else -> "[$i]${part::class.simpleName ?: "?"}"
            }
        }.joinToString(" | ")
        MineLog.w(TAG, "结构 步数=${steps.size} $shape")
    }

    internal fun trailingNewlines(s: String): Int {
        var n = 0
        for (i in s.indices.reversed()) {
            val c = s[i]
            if (c == '\n') n++ else if (c == ' ' || c == '\t' || c == '\r') continue else break
        }
        return n
    }

    private fun trailingWhitespace(s: String): Int {
        var n = 0
        for (i in s.indices.reversed()) if (s[i].isWhitespace()) n++ else break
        return n
    }
}

/**
 * 单张卡的几何持有者（**每卡一份**；首轮全局单例的串卡缺陷由此根治）。
 * 只在**卡级**抓点击：卡自身的高度增量就足以判定长向，无需把探针塞进每个子行件。
 */
internal class ThinkingProbeNode {

    @Volatile
    internal var top = Float.NaN

    @Volatile
    internal var bottom = Float.NaN

    /** 被动探针：零消费（Initial pass、不 consume），不与既有手势打架。闸 = 全局 [ProbeGate]（关 = 空 Modifier 零回调）。 */
    internal fun modifier(): Modifier =
        if (ProbeGate.ON) {
            Modifier
                .onGloballyPositioned { coords ->
                    val y = coords.positionInRoot().y
                    top = y
                    bottom = y + coords.size.height
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(pass = PointerEventPass.Initial, requireUnconsumed = false)
                        ThinkingProbe.onTap(this@ThinkingProbeNode, down.position.x, down.position.y)
                        // 等本次手势抬起，避免一次点击被多帧重复计数
                        while (true) {
                            val e = awaitPointerEvent(PointerEventPass.Initial)
                            if (e.changes.none { it.pressed }) break
                        }
                    }
                }
        } else {
            Modifier
        }
}

/** 取（或建）本卡的探针节点。TODO(debug) 结案后删。 */
@Composable
internal fun rememberThinkingProbe(): ThinkingProbeNode = remember { ThinkingProbeNode() }
