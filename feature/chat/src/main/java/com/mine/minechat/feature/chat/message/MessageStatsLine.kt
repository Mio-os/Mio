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
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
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
// 每块长按浮窗看明细；无 usage 回报显示 0，用户消息（双 null）整行不出现
@Composable
fun MessageStatsLine(message: ChatMessage) {
    val usage = message.usage
    val stats = message.stats
    if (usage == null && stats == null) return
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
        // 统计行不变量：凡落库的生成回复 usage 与 stats 必写（不回 usage = 真实 0 值非 null），两块无条件渲染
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

// 一块统计（图标 + 文字 + 长按浮窗）：edgeAligned 决定浮窗贴块左缘（首块）或右缘（末块，防越屏右）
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
    // Box 包住「块行 + 浮窗」：布局恒定（尺寸只由块行决定）+ 浮窗锚定块自身边界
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

// 浮窗本体：抬到块顶之上（块高 + PeekGap 上移），Popup 独立窗层不被列表裁剪，松手即隐
@Composable
private fun StatsPeekPopup(edgeAligned: Boolean, blockHeightPx: Int, content: @Composable () -> Unit) {
    val gapPx = with(LocalDensity.current) { PeekGap.roundToPx() }
    Popup(
        alignment = if (edgeAligned) Alignment.BottomEnd else Alignment.BottomStart,
        offset = IntOffset(0, -(blockHeightPx + gapPx)),
        properties = PopupProperties(focusable = false),
        onDismissRequest = {},
    ) {
        // 填充归 surface 收口（surfaceContainerHigh 纯色槽）
        val popupShape = RoundedCornerShape(12.dp)
        Surface(
            shape = popupShape,
            tonalElevation = 2.dp,
            color = Color.Transparent,
            modifier = Modifier.surface(solidStyle(SchemeColorSlot.SurfaceContainerHigh), popupShape),
        ) {
            // 宽度 = IntrinsicSize.Max（最宽一行的整行宽，一行不折 ⇒ 横向长、纵向窄）
            Column(
                modifier = Modifier.width(IntrinsicSize.Max).padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                content()
            }
        }
    }
}

// 统计行占位：与真行同构的空骨架（行高逐字节一致，禁写死 dp），流式期撑住终态行高，
// 生成结束同帧换装真行；零内容零交互
@Composable
internal fun MessageStatsLinePlaceholder() {
    // 与真行同构：两块 + 同一 StatsBlockGap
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

// 浮窗内一行：左标签右值（labelMedium，值右对齐）
@Composable
private fun PeekRow(label: String, value: String) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.textColors.secondary)
        Text(
            value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.primary,
        )
    }
}
