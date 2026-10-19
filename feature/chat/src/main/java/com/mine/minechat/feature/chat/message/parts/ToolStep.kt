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
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.parts.richtext.MarkdownCodeBlock
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.log.ProbeGate
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import kotlinx.serialization.json.Json

// 工具执行中呼吸动画参数：图标与标题在半透明~全亮间往复，模拟「逐渐高亮」的加载特效
private const val ToolRunningAlphaMin = 0.35f
private const val ToolRunningAlphaMax = 1f
private const val ToolRunningPulseMillis = 900

// 工具分区正文用的 JSON 美化器（标准缩进 2 空格；解析失败由调用方兜底原样返回）
private val ToolJson = Json { prettyPrint = true; ignoreUnknownKeys = true }

/**
 * 单个工具调用步骤：MCP 图标（对齐设置页 MCP 入口）+ 「工具：名称」摘要行，仅占时间线一行。
 * [part.running] == true（模型已发起、响应未回）时图标与标题做呼吸式高亮动画；完成/落库态静态渲染。
 * 完整「请求参数 / 响应内容 / 回显图」不进列表内联展开（避免大结果把列表撑高、打断流式生成时的钉底跟随，对齐 MR），
 * 点击从底部弹出 [ToolResultSheet] 查看。
 * [images] = 该工具的回显图（2026-10-18 r2 拍板「图收进工具行」：[pairToolImages] 配对产物，
 * 渲染进面板响应内容下方，时间线不独立成块；空 = 普通工具）。
 * 2026-09-26 ④ B批拆包：主件只留呼吸动画取值推导 + sheet 编排；图标/标题 lambda 拆 [ToolStepIcon] / [ToolStepLabel]。
 */
@Composable
fun ToolStep(part: ChatMessagePart.Tool, images: List<ChatMessagePart.Image> = emptyList()) {
    val hasArguments = part.arguments.isNotBlank()
    val hasResult = part.content.isNotBlank()
    val expandable = hasArguments || hasResult || images.isNotEmpty()
    var showSheet by remember { mutableStateOf(false) }
    // diff 解析（工具 diff 预览）：键参数变化才重算，重组零成本；running 态 arguments 空 → null 不渲染徽章
    val diff = remember(part.name, part.arguments) { parseToolDiff(part.name, part.arguments) }

    // 执行中：alpha 呼吸**下沉 graphicsLayer（draw 层读动画值）**——2026-10-18 十四拍 C 路根治：
    // 旧写法组合态读 alpha ⇒ rememberInfiniteTransition 每 vsync 重组本行 2~4 次/帧（帧证，
    // 流式 worst 帧共犯）；layer 块读 State 只失效该层重绘，零重组。已完成：恒 1（动画移除、静态渲染）。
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
        // 呼吸 alpha 全行包裹（图标+标题同呼吸，等价旧双 color.copy(alpha) 观感）——layer 块内读值不失效组合
        modifier = Modifier.graphicsLayer { alpha = runningAlpha?.value ?: 1f },
    )

    if (showSheet) {
        ToolResultSheet(part = part, diff = diff, images = images, onDismiss = { showSheet = false })
    }
}

/** MCP 图标（呼吸 alpha/配色由主件推导后下传）。2026-09-26 ④ B批拆包自 [ToolStep]。 */
@Composable
private fun ToolStepIcon(iconColor: Color) {
    Icon(
        imageVector = AppIcons.Settings_Mcp,
        contentDescription = null,
        modifier = Modifier.size(ChatPartsDimens.stepIconSize),
        tint = iconColor,
    )
}

/** 「工具：名称」标题小字。2026-09-26 ④ B批拆包自 [ToolStep]。 */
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

/** 工具详情底部面板：标题「工具：名称」+ 变更预览（workenv 四件）+ 请求参数 + 响应内容 + 回显图（r2：图收进面板响应下方），超过一屏时纵向滚动。 */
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
        // alpha28 迁移：skipPartiallyExpanded=true ≙ 只留 Hidden/Expanded 两档（2026-10-18 真机反馈修跳变）：
        // 默认三档带「半开档」——内容高跨过阈值时弹窗落半开位；回显图是异步长高的大块（解码前零高），
        // 开窗后才把内容顶过阈值 ⇒ 锚点重结算 = 「先全显再塌缩」的可见跳动。两档后多高开多高，无可塌缩档。
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
    ) {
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
                color = MaterialTheme.colorScheme.onSurface,
            )
            // 变更预览（工具 diff 预览）：红绿块置顶（diff 存在 ⇒ arguments 必非空，后随参数段必有内容）
            if (diff != null) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.chat_tool_diff_title),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    ToolDiffBlock(diff)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            if (hasArguments) {
                ToolSection(title = stringResource(R.string.chat_tool_request), body = part.arguments)
            }
            if (hasArguments && hasResult) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            if (hasResult) {
                ToolSection(title = stringResource(R.string.chat_tool_response), body = part.content)
            }
            if ((hasArguments || hasResult) && images.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            // 回显图（r2）：与用户发图同款渲染件（72% 宽），多张按序
            images.forEach { image ->
                ImageAttachment(image.url)
            }
        }
        Spacer(
            modifier = Modifier
                .navigationBarsPadding()
                .height(Dimens.spacingM),
        )
    }
}

/** 工具正文的一个分区：小标题 + 代码块包裹的正文（复用 [MarkdownCodeBlock]，双击翻面可复制）。 */
@Composable
private fun ToolSection(title: String, body: String) {
    Column(
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary,
        )
        MarkdownCodeBlock(
            code = remember(body) { prettifyJson(body) },
            language = "json",
        )
    }
}

/** JSON 美化：合法 JSON 重新序列化为标准缩进格式（2 空格、大括号换行分层）；非 JSON（纯文本结果）原样返回。 */
private fun prettifyJson(raw: String): String =
    runCatching { ToolJson.encodeToString(Json.parseToJsonElement(raw)) }.getOrDefault(raw)