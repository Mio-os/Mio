package com.mine.minechat.feature.chat.message.parts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.LocalListAnchor
import com.mine.minechat.feature.chat.message.rememberReadingToken
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.surfaceStylePack
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import dev.chrisbanes.haze.HazeState

// 折叠时保留的尾部步骤数 / 卡片形状 / 内边距
private val ChainCollapsedVisibleCount = 2
private val ThinkingCardShape = RoundedCornerShape(16.dp)
private val ThinkingHorizontalPadding = 12.dp
private val ThinkingVerticalPadding = 4.dp

/**
 * 思考链时间线卡片：左竖线 + 逐步图标 + 逐步可折叠内容。
 * 思考 / 工具步骤混排按原序渲染；步骤 > [ChainCollapsedVisibleCount] 时顶部出现「再显示 N 步 / 收起」折叠控制。
 * 显隐动画：隐藏步骤段与步骤正文各自 `AnimatedVisibility(expandVertically/shrinkVertically)`
 * 承载——**尺寸与内容生命周期回到同一条时间线**，两方向都由裁剪驱动（收起 = 容器先关、文字被容器挡掉、
 * 关完才不渲染）；此前「整卡 `animateContentSize` + 内容裸 `if`」的组合只在展开方向碰巧成立（内容恰好在场）。
 */
@Composable
fun ThinkingBlock(
    steps: List<ChatMessagePart>,
    modifier: Modifier = Modifier,
    blur: Boolean = false,
    hazeState: HazeState? = null,
    autoCollapse: Boolean = true,
) {
    // 列表读位通道（十七拍·展开即脱跟）：列表内 = MessageListBody provide 的 ListAnchor；
    // 弹窗/Preview = null 空转（弹窗窗滚动与列表无涉）
    val listAnchor = LocalListAnchor.current
    // r2「图收进工具行」：先配对（图配给紧随其前的工具行、渲染进其详情面板），折叠窗口按**渲染步**计——
    // 图不渲染时间线行 ⇒ 不占步数，「再显示 N 步」的 N 与可见行严格一致
    val chain = pairToolImages(steps)
    val canCollapse = chain.size > ChainCollapsedVisibleCount
    // autoCollapse=true → 思考完毕自动折叠（默认）；false → 默认展开，由用户手动折叠
    var expanded by rememberSaveable(autoCollapse) { mutableStateOf(!autoCollapse) }
    // 只有用户点过折叠控制才算读位；默认展开（autoCollapse=false）不阻塞流式跟随
    var userToggled by remember { mutableStateOf(false) }
    rememberReadingToken(active = expanded && userToggled, listAnchor = listAnchor)
    val style = surfaceStylePack(blur && hazeState != null).thinking.respectMessageSurface()
    Surface(
        shape = ThinkingCardShape,
        // 填充/描边全由 Modifier.surface 收口，Surface 只做壳
        color = Color.Transparent,
        // 显式 contentColor：透明壳时 contentColorFor 推导不出 onSurface，正文会变黑
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.fillMaxWidth()
            .surface(style, ThinkingCardShape, hazeState),
    ) {
        val hiddenSteps = if (canCollapse) chain.dropLast(ChainCollapsedVisibleCount) else emptyList()
        val tailSteps = if (canCollapse) chain.takeLast(ChainCollapsedVisibleCount) else chain
        Column(
            modifier = Modifier.padding(horizontal = ThinkingHorizontalPadding, vertical = ThinkingVerticalPadding),
        ) {
            if (canCollapse) {
                ChainCollapseControl(
                    expanded = expanded,
                    hiddenCount = chain.size - ChainCollapsedVisibleCount,
                    onToggle = {
                        // 二十一拍：读位由 rememberReadingToken 按 expanded 电平自动成对上报，
                        // 不再下发一次性定时器（旧 UserReading 只停观察器①②，意图④仍照拽）。
                        userToggled = true
                        expanded = !expanded
                    },
                )
            }
            Box {
                Column {
                    // 隐藏步骤单独一段显隐动画（六拍换 RevealBox：内容满尺寸测一次、
                    // 容器高度插值 + 裁剪揭示——AnimatedVisibility 的逐帧变约束重测是卡顿源；观感不变：
                    // 展开被容器一寸寸露出、收起被挡掉、关完才不渲染）
                    if (canCollapse) {
                        RevealBox(visible = expanded) {
                            Column {
                                hiddenSteps.forEach { step ->
                                    key(step.stepKey()) { StepItem(step) }
                                }
                            }
                        }
                    }
                    tailSteps.forEach { step ->
                        key(step.stepKey()) { StepItem(step) }
                    }
                }
            }
        }
    }
}

/** 步骤分派：思考 → [ReasoningStep]、工具 → [ToolStep]（带其回显图）、无主图防御 → 独立 [ImageAttachment]（r2）。 */
@Composable
private fun StepItem(step: ChainStep) {
    when (step) {
        is ChainStep.Think -> ReasoningStep(step.part)
        is ChainStep.Tool -> ToolStep(step.part, step.images)
        is ChainStep.StandaloneImage -> ImageAttachment(step.part.url)
    }
}

/** 渲染步在时间线里的稳定 key：思考用 createdAt、工器具名+入参、图用 url——避免折叠窗口（takeLast）滑动时 remember 状态按位置错位。 */
private fun ChainStep.stepKey(): String = when (this) {
    is ChainStep.Think -> "thinking_${part.createdAt}"
    is ChainStep.Tool -> "tool_${part.name}_${part.arguments.hashCode()}"
    is ChainStep.StandaloneImage -> "image_${part.url}"
}

/** 折叠控制行「收起 / 再显示 N 步」，左图标与步骤图标槽对齐。 */
@Composable
private fun ChainCollapseControl(expanded: Boolean, hiddenCount: Int, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onToggle)
            .padding(vertical = ThinkingVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.width(ChatPartsDimens.iconSlotWidth), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = AppIcons.Chevron_Right,
                contentDescription = null,
                modifier = Modifier
                    .size(ChatPartsDimens.stepIconSize)
                    .rotate(if (expanded) -90f else 90f),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Text(
            text = if (expanded) {
                stringResource(R.string.chat_chain_collapse)
            } else {
                stringResource(R.string.chat_chain_show_more, hiddenCount)
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = Dimens.spacingS),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ThinkingBlockPreview() {
    MineChatTheme {
        ThinkingBlock(
            steps = listOf(
                ChatMessagePart.Thinking(
                    "**梳理需求**\n先拆解一下用户的问题：他贴了一段代码，我需要逐行分析……",
                    createdAt = 1_700_000_000_000L,
                    finishedAt = 1_700_000_004_500L,
                ),
                ChatMessagePart.Tool("web_search", "搜索结果：……（占位）"),
                ChatMessagePart.Thinking(
                    "综合搜索结果，确定最终回复。",
                    createdAt = 1_700_000_005_000L,
                    finishedAt = 1_700_000_008_000L,
                ),
            ),
        )
    }
}