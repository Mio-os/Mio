package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.mine.minechat.core.designsystem.format.compactNumber
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.GenerationStats
import com.mine.minechat.core.model.TokenUsage
import kotlinx.coroutines.delay
import java.util.Locale

// 统计行尺寸
private val StatsIconSize = 16.dp
private val StatsRowPaddingH = 4.dp
private val StatsItemGap = 4.dp
private val StatsBlockGap = 16.dp
private val PeekDelayMs = 280L
// 浮窗与块顶边的净空
private val PeekGap = 8.dp

private fun Double.oneDecimal(): String = "%.1f".format(Locale.US, this)

private fun Int.fullNumber(): String = "%,d".format(Locale.US, this)

/** 时长：「3.7秒」/「55分40秒」/「1时2分」（<60s 保留一位小数，≥60s 取整）。 */
private fun Long.compactDuration(): String {
    val totalSec = this / 1000.0
    if (totalSec < 60.0) return "%.1f秒".format(Locale.US, totalSec)
    val s = (totalSec + 0.5).toInt()
    val h = s / 3600
    val m = (s % 3600) / 60
    return if (h > 0) "${h}时${m}分" else "${m}分${s % 60}秒"
}

/**
 * 消息技术统计行：
 * 两块各一枚图标 + 文字——
 * `[表盘] 34req · 46.3tok/s   [知识库] 314 tok · 缓存91%`
 * 数据为**本次生成累计**（多轮工具循环求和；旧「末轮快照」语义已退役）。
 * 每块**长按浮窗**（按住 280ms 显示、松手即隐）：块 1 = 模型/工具耗时、TTFT、TPS（平均口径）；
 * 块 2 = 缓存命中、未缓存输入、缓存读取、输出（原始累计，千分位全数字）。
 * 无 usage 回报的网关按用户拍板显示 0（不留白）；用户消息（usage/stats 双 null）整行不出现。
 */
@Composable
fun MessageStatsLine(message: ChatMessage) {
    val usage = message.usage
    val stats = message.stats
    if (usage == null && stats == null) return
    // 不透明度 0.5 沿拍板（0.25 太淡 → 0.75 偏浓 → 折中）
    val color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
    val st = stats ?: GenerationStats()
    val u = usage ?: TokenUsage()

    // TPS = Σ输出 ÷ Σ接收期（模型用时 − ΣTTFT）——纯流式口径，不含工具与等首字
    val receiveSec = (st.modelTimeMs - st.ttftSumMs) / 1000.0
    val tps = if (receiveSec > 0.0) u.completionTokens / receiveSec else 0.0
    val cachePct = if (u.promptTokens > 0) u.cachedTokens * 100 / u.promptTokens else 0
    val ttftAvgMs = if (st.ttftCount > 0) st.ttftSumMs / st.ttftCount else -1L

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(StatsBlockGap),
        modifier = Modifier.padding(horizontal = StatsRowPaddingH),
    ) {
        // 统计行不变量：凡落库的生成回复，usage 与 stats 必写
        //（provider 不回 usage = 真实 0 值，非 null）——两块无条件渲染，无隐藏分支。
        StatsBlock(
            icon = AppIcons.Chat_Gauge,
            text = "${st.requestCount}req · ${tps.oneDecimal()}tok/s",
            color = color,
            edgeAligned = false,
        ) {
            PeekRow("模型用时", st.modelTimeMs.compactDuration())
            PeekRow("工具调用用时", st.toolTimeMs.compactDuration())
            PeekRow("首 token 平均（TTFT）", if (ttftAvgMs >= 0) ttftAvgMs.compactDuration() else "—")
            PeekRow("输出速度（TPS）", "${tps.oneDecimal()} tok/s")
        }
        StatsBlock(
            icon = AppIcons.Settings_Knowledge,
            text = "${(u.promptTokens + u.completionTokens).compactNumber()} tok · 缓存${cachePct}%",
            color = color,
            edgeAligned = true,
        ) {
            PeekRow("缓存命中", "$cachePct%")
            PeekRow("未缓存输入", "${(u.promptTokens - u.cachedTokens).fullNumber()} tok")
            PeekRow("缓存读取", "${u.cachedTokens.fullNumber()} tok")
            PeekRow("输出", "${u.completionTokens.fullNumber()} tok")
        }
    }
}

/** 一块统计（图标 + 文字 + 长按浮窗）：[edgeAligned] 决定浮窗贴块左缘（首块）或右缘（末块，防越屏右）。 */
@Composable
private fun StatsBlock(
    icon: ImageVector,
    text: String,
    color: Color,
    edgeAligned: Boolean,
    detail: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var peek by remember { mutableStateOf(false) }
    LaunchedEffect(pressed) {
        if (pressed) {
            delay(PeekDelayMs)
            peek = true // 按住超时 → 浮窗；期间松手（pressed 变 false）则本协程重启走 else
        } else peek = false
    }
    // Box 包住「块行 + 浮窗」：浮窗在树内是零尺寸节点，但绝不能让它当外层 spacedBy Row 的直接孩子——
    // 间距会为它多让一格，按下的瞬间右侧整块被顶跳 16dp。
    // 进 Box 后：布局恒定（Box 尺寸只由块行决定）+ 浮窗锚定 = 块自身边界。
    var blockHeightPx by remember { mutableStateOf(0) }
    Box(modifier = Modifier.onSizeChanged { blockHeightPx = it.height }) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(StatsItemGap),
            // clickable 只为产 press 交互（无点击语义、无涟漪）；与横滑切版本不同手势轴，不冲突
            modifier = Modifier.clickable(interactionSource = interaction, indication = null) {},
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(StatsIconSize),
            )
            Text(text = text, style = MaterialTheme.typography.labelSmall, color = color)
        }
        if (peek) {
            StatsPeekPopup(edgeAligned = edgeAligned, blockHeightPx = blockHeightPx) { detail() }
        }
    }
}

/**
 * 浮窗本体：抬到**块顶之上**（Bottom* 对齐把窗底贴 Box 底，再整体上移 实测块高 + [PeekGap]——
 * 手指与整块完全露出，验收反馈③「挡手」；此前只抬 6dp 窗身压在按压点上）。
 * Popup 独立窗层不被列表裁剪，松手随 peek=false 消失。
 */
@Composable
private fun StatsPeekPopup(edgeAligned: Boolean, blockHeightPx: Int, content: @Composable () -> Unit) {
    val gapPx = with(LocalDensity.current) { PeekGap.roundToPx() }
    Popup(
        alignment = if (edgeAligned) Alignment.BottomEnd else Alignment.BottomStart,
        offset = IntOffset(0, -(blockHeightPx + gapPx)),
        properties = PopupProperties(focusable = false),
        onDismissRequest = {},
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            tonalElevation = 2.dp,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            // 宽度 = IntrinsicSize.**Max**（最宽一行的整行宽，一行不折 ⇒ 横向长、纵向窄）。
            // 误用 Min（= 最长一个不可断词的宽）会把列压到比整行窄 ⇒ 标签/数值全部折行、
            // 面板变又高又窄占半屏。
            Column(
                modifier = Modifier.width(IntrinsicSize.Max).padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                content()
            }
        }
    }
}

/**
 * 统计行占位（甲案 2026-11-02「高度恒定律」）：与 [MessageStatsLine] 块行**同构**的空骨架——
 * 16dp 图标槽 + 同字号空文本，行高逐字节一致（labelSmall 行高随字体缩放变 ⇒ 占位**必须同构、
 * 禁写死 dp**）。流式期撑住终态行高，生成结束同帧换装真行——高度零增量 ⇒ 收尾底边零位移
 * （病根：行组在跟随停火后长出 ~50dp，列表停旧 max、底边被推低；官方依据 = Compose lists 文档
 * 「异步落地前后保持尺寸一致 + 占位」）。零内容零交互：空文本非编造数据，无 clickable。
 */
@Composable
internal fun MessageStatsLinePlaceholder() {
    // 与真行同构：两块 + 同一 StatsBlockGap。窄屏/大字号下真行可能折行，占位只放一块时
    // 换装会多出 ~一行高 ⇒ 非生成期无 Pin ⇒ 底边被推低（批 5·P2）。
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(StatsBlockGap),
        modifier = Modifier.padding(horizontal = StatsRowPaddingH),
    ) {
        repeat(2) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.size(StatsIconSize))
                Spacer(Modifier.width(StatsItemGap))
                Text(text = "", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** 浮窗内一行：左标签右值（labelMedium，值右对齐）。 */
@Composable
private fun PeekRow(label: String, value: String) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
