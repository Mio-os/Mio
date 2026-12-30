package com.mine.mio.feature.chat.message

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.AppPopover
import com.mine.mio.core.designsystem.format.compactNumber
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.TokenUsage
import java.util.Locale
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot

private val StatsPopupPadH = 14.dp
private val StatsRowPadV = 3.dp

// 统计行尺寸
private val StatsIconSize = 16.dp
private val StatsSingleLineHeight = 20.dp
private val StatsSingleLineVerticalPad = 4.dp
private val StatsRowPaddingH = 4.dp
private val StatsItemGap = 4.dp
private val StatsBlockGap = 16.dp
private val PeekDelayMs = 280L
// 浮窗与块顶边的净空
private val PeekGap = 8.dp

private fun Double.oneDecimal(): String = "%.1f".format(Locale.US, this)

private fun Int.fullNumber(): String = "%,d".format(Locale.US, this)

// 时长：「3.7秒」/「55分40秒」/「1时2分」（<60s 保留一位小数，≥60s 取整）
private fun Long.compactDuration(): String {
    val totalSec = this / 1000.0
    if (totalSec < 60.0) return "%.1f秒".format(Locale.US, totalSec)
    val s = (totalSec + 0.5).toInt()
    val h = s / 3600
    val m = (s % 3600) / 60
    return if (h > 0) "${h}时${m}分" else "${m}分${s % 60}秒"
}

// 消息技术统计行：两块（表盘 req/tok/s + 知识库 tok/缓存%），数据为本次生成累计；
// 每块长按浮窗看明细；无 usage 回报显示 0，用户消息（双 null）整行不出现。
// singleLineFixedHeight = true（活跃流式期）锁定固定高度单行 Relayout Boundary，阻断 150ms 文本宽度变化向上触发 LazyColumn 重测；
// 定稿态恢复 FlowRow 自适应折行，窄屏/大字号下完整展示不截断。
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MessageStatsLine(
    message: ChatMessage,
    singleLineFixedHeight: Boolean = false,
) {
    val usage = message.usage
    val stats = message.stats
    if (usage == null && stats == null) return
    val color = MaterialTheme.styleColors.colorScheme.secondary.copy(alpha = 0.5f)
    val st = stats ?: GenerationStats()
    val u = usage ?: TokenUsage()

    // TPS = Σ输出 ÷ Σ接收期（模型用时 − ΣTTFT）——纯流式口径，不含工具与等首字
    val receiveSec = (st.modelTimeMs - st.ttftSumMs) / 1000.0
    val tps = if (receiveSec > 0.0) u.completionTokens / receiveSec else 0.0
    val cachePct = if (u.promptTokens > 0) u.cachedTokens * 100 / u.promptTokens else 0
    val ttftAvgMs = if (st.ttftCount > 0) st.ttftSumMs / st.ttftCount else -1L
    val speedText = "${st.requestCount}req · ${tps.oneDecimal()}tok/s" + if (st.interrupted) " · 已中断" else ""
    val tokenText = "${(u.promptTokens + u.completionTokens).compactNumber()} tok · 缓存${cachePct}%"

    val speedDetail: @Composable () -> Unit = {
        PeekRow("模型用时", st.modelTimeMs.compactDuration())
        PeekRow("工具调用用时", st.toolTimeMs.compactDuration())
        PeekRow("首 token 平均（TTFT）", if (ttftAvgMs >= 0) ttftAvgMs.compactDuration() else "—")
        PeekRow("输出速度（TPS）", "${tps.oneDecimal()} tok/s")
    }
    val tokenDetail: @Composable () -> Unit = {
        PeekRow("缓存命中", "$cachePct%")
        PeekRow("未缓存输入", "${(u.promptTokens - u.cachedTokens).fullNumber()} tok")
        PeekRow("缓存读取", "${u.cachedTokens.fullNumber()} tok")
        PeekRow("输出", "${u.completionTokens.fullNumber()} tok")
    }

    val iconPack = LocalMioIconPack.current
    if (singleLineFixedHeight) {
        val density = LocalDensity.current
        val labelLineHeight = MaterialTheme.typography.labelSmall.lineHeight
        val scaledHeight = if (labelLineHeight.isSp) {
            with(density) { labelLineHeight.toDp() } + StatsSingleLineVerticalPad
        } else {
            StatsSingleLineHeight
        }
        val boundaryHeight = maxOf(StatsSingleLineHeight, scaledHeight)
        FixedHeightRelayoutBoundary(height = boundaryHeight) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(StatsBlockGap),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = StatsRowPaddingH),
            ) {
                StatsBlock(
                    icon = iconPack.resolve(MioIconKey.ChatGauge),
                    text = speedText,
                    color = color,
                    edgeAligned = false,
                    detail = speedDetail,
                )
                StatsBlock(
                    icon = iconPack.resolve(MioIconKey.SettingsKnowledge),
                    text = tokenText,
                    color = color,
                    edgeAligned = true,
                    modifier = Modifier.weight(1f, fill = false),
                    detail = tokenDetail,
                )
            }
        }
        return
    }

    FlowRow(
        verticalArrangement = Arrangement.spacedBy(StatsItemGap),
        horizontalArrangement = Arrangement.spacedBy(StatsBlockGap),
        modifier = Modifier.padding(horizontal = StatsRowPaddingH),
    ) {
        // 统计行不变量：凡落库的生成回复 usage 与 stats 必写（不回 usage = 真实 0 值非 null），两块无条件渲染
        StatsBlock(
            icon = iconPack.resolve(MioIconKey.ChatGauge),
            text = speedText,
            color = color,
            edgeAligned = false,
            detail = speedDetail,
        )
        StatsBlock(
            icon = iconPack.resolve(MioIconKey.SettingsKnowledge),
            text = tokenText,
            color = color,
            edgeAligned = true,
            detail = tokenDetail,
        )
    }
}

// 严格 Compose Relayout Boundary：在 placement 阶段（而非 measure 阶段）按固定宽高测量子节点，
// 令子文本变化仅触发本节点内部局部重摆，绝不向父级 Column 与 LazyColumn 冒泡 requestRemeasure()。
@Composable
private fun FixedHeightRelayoutBoundary(
    height: Dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Layout(
        content = content,
        modifier = modifier
            .fillMaxWidth()
            .height(height),
    ) { measurables, constraints ->
        if (constraints.hasBoundedWidth && constraints.hasBoundedHeight) {
            val width = constraints.maxWidth
            val heightPx = constraints.maxHeight
            layout(width, heightPx) {
                val childConstraints = Constraints.fixed(width, heightPx)
                for (measurable in measurables) {
                    measurable.measure(childConstraints).placeRelative(0, 0)
                }
            }
        } else {
            val placeables = measurables.map { it.measure(constraints) }
            val w = placeables.maxOfOrNull { it.width } ?: constraints.minWidth
            val h = placeables.maxOfOrNull { it.height } ?: constraints.minHeight
            layout(w, h) {
                for (placeable in placeables) {
                    placeable.placeRelative(0, 0)
                }
            }
        }
    }
}

// 一块统计（图标 + 文字 + 长按浮窗）：edgeAligned 决定浮窗贴块左缘（首块）或右缘（末块，防越屏右）
@Composable
private fun StatsBlock(
    icon: ImageVector,
    text: String,
    color: Color,
    edgeAligned: Boolean,
    modifier: Modifier = Modifier,
    detail: @Composable () -> Unit,
) {
    // 仅在真正被按住时才由 pointerInput 懒启手势协程；滑进视口零后台协程、零 onSizeChanged 写 state 触发二次重组。
    var peek by remember { mutableStateOf(false) }
    val blockHeightPx = remember { IntArray(1) }
    Box(modifier = modifier.onSizeChanged { blockHeightPx[0] = it.height }) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(StatsItemGap),
            // 非消费式按下监听：与竖向滚动、横滑切版本互不冲突；按满 PeekDelayMs 才弹出详情浮窗，松手即隐
            modifier = Modifier.pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    val timedOut = try {
                        withTimeout(PeekDelayMs) { waitForUpOrCancellation() }
                        false
                    } catch (_: PointerEventTimeoutCancellationException) {
                        true
                    }
                    if (timedOut) {
                        peek = true
                        try {
                            waitForUpOrCancellation()
                        } finally {
                            peek = false
                        }
                    }
                }
            },
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(StatsIconSize),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = color,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (peek) {
            StatsPeekPopup(
                edgeAligned = edgeAligned,
                blockHeightPx = blockHeightPx[0],
                onDismiss = { peek = false },
            ) { detail() }
        }
    }
}

// 浮窗本体：抬到块顶之上（块高 + PeekGap 上移），收口至 AppPopover（无焦点 + 前台守卫 + 返回键关闭），松手即隐
@Composable
private fun BoxScope.StatsPeekPopup(
    edgeAligned: Boolean,
    blockHeightPx: Int,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val gapPx = with(LocalDensity.current) { PeekGap.roundToPx() }
    AppPopover(
        expanded = true,
        onDismiss = onDismiss,
        alignment = if (edgeAligned) Alignment.BottomEnd else Alignment.BottomStart,
        offset = IntOffset(0, -(blockHeightPx + gapPx)),
        interceptOutsideTouch = false,
    ) {
        // 填充归 surface 收口（DialogSurface 槽位）
        val popupShape = MaterialTheme.mioShapes.shapeFor(MaterialTheme.mioShapes.mediumCorner)
        Box(
            modifier = Modifier.surface(LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface, null), popupShape),
        ) {
            // 宽度 = IntrinsicSize.Max（最宽一行的整行宽，一行不折 ⇒ 横向长、纵向窄）
            Column(
                modifier = Modifier.width(IntrinsicSize.Max).padding(horizontal = StatsPopupPadH, vertical = MaterialTheme.mioSpacing.compact),
            ) {
                content()
            }
        }
    }
}

// 浮窗内一行：左标签右值（labelMedium，值右对齐）
@Composable
private fun PeekRow(label: String, value: String) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = StatsRowPadV),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.textColors.secondary)
        Spacer(Modifier.width(StatsBlockGap))
        Text(
            value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.primary,
        )
    }
}
