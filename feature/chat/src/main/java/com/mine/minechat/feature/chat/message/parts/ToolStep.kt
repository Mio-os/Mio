package com.mine.minechat.feature.chat.message.parts

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.chat.R
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.log.ProbeGate
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

// 工具执行中呼吸动画参数：图标与标题在半透明~全亮间往复，模拟「逐渐高亮」的加载特效
private const val ToolRunningAlphaMin = 0.35f
private const val ToolRunningAlphaMax = 1f
private const val ToolRunningPulseMillis = 900

// 单个工具调用步骤：MCP 图标 + 「工具：名称」摘要行，仅占时间线一行。
// 执行中做呼吸式高亮动画；完整参数/结果/回显图点击从底部 ToolResultSheet 查看，不进列表内联展开。
@Composable
fun ToolStep(part: ChatMessagePart.Tool, images: List<ChatMessagePart.Image> = emptyList()) {
    val hasArguments = part.arguments.isNotBlank()
    val hasResult = part.content.isNotBlank()
    val expandable = hasArguments || hasResult || images.isNotEmpty()
    var showSheet by remember { mutableStateOf(false) }
    // diff 解析：键参数变化才重算，重组零成本；running 态 arguments 空 → null 不渲染徽章
    val diff = remember(part.name, part.arguments) { parseToolDiff(part.name, part.arguments) }

    // 执行中：alpha 呼吸下沉 graphicsLayer（draw 层读动画值，零重组）；已完成恒 1、静态渲染
    val runningAlpha: State<Float>? = if (part.running) {
        val transition = rememberInfiniteTransition(label = "toolRunning")
        transition.animateFloat(
            initialValue = ToolRunningAlphaMin,
            targetValue = ToolRunningAlphaMax,
            animationSpec = infiniteRepeatable(
                animation = tween(ToolRunningPulseMillis, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "toolRunningAlpha",
        )
    } else {
        null
    }

    // 执行中用 primary 高亮呼吸；已完成回归原有静态配色（图标 onSurfaceVariant / 标题 secondary）
    val iconColor = if (part.running) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val labelColor = if (part.running) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.secondary
    }

    ThinkingStepRow(
        icon = { ToolStepIcon(iconColor = iconColor) },
        label = { ToolStepLabel(name = part.name, labelColor = labelColor) },
        extra = if (diff != null) {
            { ToolDiffBadge(diff) }
        } else {
            null
        },
        expanded = false,
        onExpandedChange = {},
        contentVisible = false,
        content = null,
        onClick = if (expandable) {
            { showSheet = true }
        } else {
            null
        },
        // 呼吸 alpha 全行包裹（图标+标题同呼吸）——layer 块内读值不失效组合
        modifier = Modifier.graphicsLayer { alpha = runningAlpha?.value ?: 1f },
    )

    if (showSheet) {
        ToolResultSheet(part = part, diff = diff, images = images, onDismiss = { showSheet = false })
    }
}

// MCP 图标（呼吸 alpha/配色由主件推导后下传）。
@Composable
private fun ToolStepIcon(iconColor: Color) {
    Icon(
        imageVector = AppIcons.Settings_Mcp,
        contentDescription = null,
        modifier = Modifier.size(ChatPartsDimens.stepIconSize),
        tint = iconColor,
    )
}

// 「工具：名称」标题小字。
@Composable
private fun ToolStepLabel(name: String, labelColor: Color) {
    Text(
        text = stringResource(R.string.chat_tool_prefix, name),
        style = MaterialTheme.typography.titleSmall,
        color = labelColor,
    )
}

@Preview(showBackground = true)
@Composable
private fun ToolStepPreview() {
    MineChatTheme {
        Column {
            ToolStep(ChatMessagePart.Tool("web_search", running = true))
            ToolStep(ChatMessagePart.Tool("web_search", "搜索结果：……（占位）", arguments = "{\"query\":\"test\"}"))
            ToolStep(
                ChatMessagePart.Tool(
                    "workenv_edit_file",
                    "已编辑 a.txt（替换 1 处）",
                    arguments = "{\"path\":\"a.txt\",\"old_text\":\"line two: beta\",\"new_text\":\"line two: delta\"}",
                ),
            )
        }
    }
}

// 工具详情底部面板：标题 + 变更预览 + 请求参数 + 响应内容 + 回显图，超过一屏时纵向滚动。
@Composable
private fun ToolResultSheet(
    part: ChatMessagePart.Tool,
    diff: ToolDiff?,
    images: List<ChatMessagePart.Image>,
    onDismiss: () -> Unit,
) {
    val hasArguments = part.arguments.isNotBlank()
    val hasResult = part.content.isNotBlank()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // 只留 Hidden/Expanded 两档：回显图是异步长高的大块，三档半开位会造成「先全显再塌缩」的可见跳动
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
    ) {
        // 「显示消息气泡」门在独立窗口内重设为开：面板要抬出聊天流读，内部走着同一表面门，跟着关会丢底变裸字
        CompositionLocalProvider(LocalMessageSurfaceVisible provides true) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Dimens.spacingL),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                Text(
                    text = stringResource(R.string.chat_tool_prefix, part.name),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.textColors.primary,
                )
                // 变更预览：红绿块置顶
                if (diff != null) {
                    ToolSection(title = stringResource(R.string.chat_tool_diff_title)) {
                        ToolDiffBlock(diff)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                if (hasArguments) {
                    ToolJsonSection(title = stringResource(R.string.chat_tool_request), body = part.arguments)
                }
                if (hasArguments && hasResult) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                if (hasResult) {
                    ToolJsonSection(title = stringResource(R.string.chat_tool_response), body = part.content)
                }
                if ((hasArguments || hasResult) && images.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                // 回显图：与用户发图同款渲染件（72% 宽），多张按序
                images.forEach { image ->
                    ImageAttachment(image.url)
                }
            }
        }
        Spacer(
            modifier = Modifier
                .navigationBarsPadding()
                .height(Dimens.spacingM),
        )
    }
}
