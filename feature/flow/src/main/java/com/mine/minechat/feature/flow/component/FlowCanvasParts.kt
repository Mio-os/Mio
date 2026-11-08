package com.mine.minechat.feature.flow.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidColor
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.BorderStroke
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.feature.flow.FlowStartPos
import com.mine.minechat.feature.flow.R

// 画布节点卡与起终点卡尺寸（画布 dp 空间）。
internal val FlowNodeW = 148.dp
internal val FlowNodeH = 64.dp
internal val FlowStartW = 120.dp
internal val FlowStartH = 44.dp
internal val FlowEndW = 120.dp
internal val FlowEndH = 44.dp

// 端口命中热区半径（canvas dp），比视觉点大做手指容错。
internal const val PortHitRadius = 20f

// 节点包围盒（canvas dp），连线拖放落点判定用。
internal fun nodeBounds(node: FlowNode): Rect =
    Rect(node.x, node.y, node.x + FlowNodeW.value, node.y + FlowNodeH.value)

// 「用户输入」卡位置：存 payload，未定过用兜底坐标。
internal fun flowStartPos(graph: FlowGraph): Pair<Float, Float> {
    val x = graph.startX
    val y = graph.startY
    return if (x != null && y != null) x to y else FlowStartPos
}

// 「最终输出」卡位置：存 payload，未定过用兜底坐标。
internal fun flowEndPos(graph: FlowGraph): Pair<Float, Float> {
    val x = graph.endX
    val y = graph.endY
    return if (x != null && y != null) x to y else FlowStartPos.first to (FlowStartPos.second + 320f)
}

// 节点卡：名称 + 策略副题 + 顶入点 / 底出点；出点手势由画布层注入 portModifier。
@Composable
internal fun FlowNodeCard(
    node: FlowNode,
    subtitle: String,
    portModifier: Modifier,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.size(FlowNodeW, FlowNodeH)) {
        // 填充归 surface 收口（surfaceBright 纯色槽）；节点描边是结构线，保持 M3 border
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color.Transparent,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier
                .fillMaxSize()
                .surface(solidStyle(SchemeColorSlot.SurfaceBright), RoundedCornerShape(12.dp)),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text(
                    text = node.name.ifBlank { node.id },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.textColors.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        PortDot(Modifier.align(Alignment.TopCenter).offset(y = (-7).dp), filled = false) // 入点
        PortDot(portModifier.align(Alignment.BottomCenter).offset(y = 7.dp), filled = true) // 出点
    }
}

// 起点卡（START 伪节点：用户输入，只有底出点，不可删不可配）。
@Composable
internal fun FlowStartCard(portModifier: Modifier, label: String, modifier: Modifier = Modifier) {
    Box(modifier = modifier.size(FlowStartW, FlowStartH)) {
        // 填充归 surface 收口（primaryContainer 纯色槽）
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Color.Transparent,
            modifier = Modifier
                .fillMaxSize()
                .surface(solidStyle(SchemeColorSlot.PrimaryContainer), RoundedCornerShape(10.dp)),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        PortDot(portModifier.align(Alignment.BottomCenter).offset(y = 7.dp), filled = true)
    }
}

// 终点卡（终局伪节点：最终输出，只有顶入点；连到它的节点产出即最终答案）。
@Composable
internal fun FlowEndCard(label: String, modifier: Modifier = Modifier) {
    Box(modifier = modifier.size(FlowEndW, FlowEndH)) {
        // 填充归 surface 收口（tertiaryContainer 纯色槽）
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Color.Transparent,
            modifier = Modifier
                .fillMaxSize()
                .surface(solidStyle(SchemeColorSlot.TertiaryContainer), RoundedCornerShape(10.dp)),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        PortDot(Modifier.align(Alignment.TopCenter).offset(y = (-7).dp), filled = false)
    }
}

// 连接端口：实心 = 出点（可拖线），空心 = 入点（接收落线）。
@Composable
private fun PortDot(modifier: Modifier, filled: Boolean) {
    val fill = if (filled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface
    Box(
        modifier = modifier
            .size(14.dp)
            .border(BorderStroke(2.dp, MaterialTheme.colorScheme.primary), CircleShape)
            .background(fill, CircleShape),
    )
}

// 边标签胶囊：点击编辑边；无条件边显示「编辑」。
@Composable
internal fun FlowEdgeChip(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    // 可点击 M3 宿主走 containerColor 适配器（外层 surface 会跟随 48dp 最小触达包装变 48）
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = solidColor(SchemeColorSlot.SecondaryContainer),
        onClick = onClick,
        modifier = modifier,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            maxLines = 1,
        )
    }
}

// 图例行数据（画布空态提示用，图标可空）。
internal data class FlowLegend(val icon: ImageVector?, val text: String)

// 节点卡副题：历史策略；自定义输入再补一行标记。
@Composable
internal fun nodeSubtitle(node: FlowNode): String = buildString {
    append(
        when (node.history) {
            com.mine.minechat.core.model.FlowHistory.RECENT ->
                stringResource(R.string.flow_history_recent, node.recentTurns)
            com.mine.minechat.core.model.FlowHistory.FULL -> stringResource(R.string.flow_history_full)
            else -> stringResource(R.string.flow_history_none)
        }
    )
    if (node.input != null) append(" · " + stringResource(R.string.flow_input_custom_tag))
}
