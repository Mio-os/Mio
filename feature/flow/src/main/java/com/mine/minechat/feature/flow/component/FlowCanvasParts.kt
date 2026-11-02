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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.geometry.Rect
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.feature.flow.R

/** 画布节点卡与起点卡尺寸（画布 dp 空间，定尺寸便于连接落点判定与端口锚定）。 */
internal val FlowNodeW = 148.dp
internal val FlowNodeH = 64.dp
internal val FlowStartW = 120.dp
internal val FlowStartH = 44.dp

/** 节点包围盒（canvas dp 单位）——连线拖放落点判定用。 */
internal fun nodeBounds(node: FlowNode): Rect =
    Rect(node.x, node.y, node.x + FlowNodeW.value, node.y + FlowNodeH.value)

/** 节点卡：名称 + 类型/状态副题 + 底部中央连接端口（端口手势由画布层注入 [portModifier]）。 */
@Composable
internal fun FlowNodeCard(
    node: FlowNode,
    subtitle: String,
    portModifier: Modifier,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.size(FlowNodeW, FlowNodeH)) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceBright,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxSize(),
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        PortDot(portModifier.align(Alignment.BottomCenter).offset(y = 7.dp))
    }
}

/** 起点卡（START 伪节点：用户输入；不可删不可配，端口可拖出首边）。 */
@Composable
internal fun FlowStartCard(portModifier: Modifier, label: String, modifier: Modifier = Modifier) {
    Box(modifier = modifier.size(FlowStartW, FlowStartH)) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.fillMaxSize(),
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
        PortDot(portModifier.align(Alignment.BottomCenter).offset(y = 7.dp))
    }
}

/** 连接端口：外圈描边圆点（拖出连线的手势挂载点）。 */
@Composable
private fun PortDot(modifier: Modifier) {
    Box(
        modifier = modifier
            .size(14.dp)
            .border(BorderStroke(2.dp, MaterialTheme.colorScheme.primary), CircleShape)
            .background(MaterialTheme.colorScheme.surface, CircleShape),
    )
}

/** 边标签胶囊（点击编辑边）：显示边类型，拖线时不可见。 */
@Composable
internal fun FlowEdgeChip(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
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

/** 图例行数据（画布空态提示用，图标可空）。 */
internal data class FlowLegend(val icon: ImageVector?, val text: String)

/** 节点卡副题：类型 + 历史策略 / 工具名（工具不可达加 ⚠ 标记——死引用可见即诊断）。 */
@Composable
internal fun nodeSubtitle(node: FlowNode, tools: List<ToolDefinition>): String = when (node.type) {
    com.mine.minechat.core.model.FlowNodeType.LLM ->
        stringResource(R.string.flow_node_llm) + " · " + when (node.historyStrategy) {
            com.mine.minechat.core.model.FlowHistoryStrategy.RECENT ->
                stringResource(R.string.flow_history_recent, node.recentTurns)
            com.mine.minechat.core.model.FlowHistoryStrategy.FULL ->
                stringResource(R.string.flow_history_full)
            else -> stringResource(R.string.flow_history_none)
        }
    com.mine.minechat.core.model.FlowNodeType.TOOL -> {
        val missing = node.toolName.isNotBlank() && tools.none { it.name == node.toolName }
        val name = node.toolName.ifBlank { stringResource(R.string.flow_tool_pick_hint) }
        stringResource(R.string.flow_node_tool) + " · " + name +
            if (missing) stringResource(R.string.flow_tool_missing_tag) else ""
    }
}
