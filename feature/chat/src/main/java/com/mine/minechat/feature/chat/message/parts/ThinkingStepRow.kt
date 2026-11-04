package com.mine.minechat.feature.chat.message.parts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens

/**
 * 时间线步骤行的共享布局（collapsedAdaptiveWidth 恒占满宽）。
 * 左图标槽内直接放图标字形（透明底）；行可点：有 [onClick] 时整行点击触发外部动作（如打开工具详情 sheet），
 * 否则有内容时可点切换展开/收起（clickable 关闭波纹）。
 * ④ B批拆包：主件只留点击目标推导 + Row 骨架；图标槽拆 [ThinkingStepIconSlot]、
 * 右侧箭头拆 [ThinkingStepChevron]、时间线内容区拆 [ThinkingStepContentBox]。
 */
@Composable
internal fun ThinkingStepRow(
    icon: (@Composable () -> Unit)?,
    label: @Composable () -> Unit,
    extra: (@Composable () -> Unit)?,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    contentVisible: Boolean,
    content: (@Composable () -> Unit)?,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** 内容区实测高上报（px，含标题行下方正文；未测为零开销）——自动闭合时用作收缩差额。 */
    onContentHeight: ((Float) -> Unit)? = null,
) {
    val hasContent = content != null
    // onClick 优先于展开/折叠：非空则整行点击触发外部动作，否则只有有内容才可点切换展开
    val clickTarget: (() -> Unit)? = onClick ?: if (hasContent) {
        { onExpandedChange(!expanded) }
    } else {
        null
    }
    val interactionSource = remember { MutableInteractionSource() }
    // modifier 落根 Column：ToolStep 挂呼吸 graphicsLayer
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (clickTarget != null) {
                        Modifier
                            .clip(MaterialTheme.shapes.small)
                            .clickable(
                                interactionSource = interactionSource,
                                indication = null,
                                onClick = clickTarget,
                            )
                    } else {
                        Modifier
                    },
                )
                .padding(vertical = ChatPartsDimens.labelRowVertical),
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThinkingStepIconSlot(icon = icon)
            Box(modifier = Modifier.weight(1f)) { label() }
            if (extra != null) extra()
            ThinkingStepChevron(onClick = onClick, hasContent = hasContent, expanded = expanded)
        }
        // 内容显现/隐去交给 RevealBox（六拍换药：内容满尺寸测一次 + 裁剪揭示；
        // AnimatedVisibility 逐帧变约束重测是卡顿源）：两方向对称——展开 = 内容自首帧在场、
        // 被容器一寸寸露出；收起 = 容器先关、文字被挡掉、关完才不渲染。不叠 fade（观感要的是
        // 「被容器挡住」而非「自身淡出」）。
        RevealBox(visible = contentVisible && hasContent) {
            // 实测高挂 RevealBox **内侧**：RevealBox 报告的是插值后的裁剪高度（收起到 0 就归零），
            // 差额取样要的却是内容本体的满尺寸高，挂外侧每次都读到动画中间值。
            val heightModifier = if (onContentHeight != null) {
                Modifier.onGloballyPositioned { onContentHeight(it.size.height.toFloat()) }
            } else {
                Modifier
            }
            ThinkingStepContentBox(content = content, onClick = clickTarget, modifier = heightModifier)
        }
    }
}

/** 左图标槽：[icon] 非空居中安放，否则画小圆点。④ B批拆包自 [ThinkingStepRow]。 */
@Composable
private fun ThinkingStepIconSlot(icon: (@Composable () -> Unit)?) {
    Box(
        modifier = Modifier.width(ChatPartsDimens.iconSlotWidth),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier.size(ChatPartsDimens.stepIconSize),
                contentAlignment = Alignment.Center,
            ) {
                icon()
            }
        } else {
            Box(
                modifier = Modifier
                    .size(ChatPartsDimens.iconDotSize)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant),
            )
        }
    }
}

/** 右侧箭头：[onClick] 非空固定右向（外部动作提示、不随展开态旋转），否则有内容时随展开态旋转。④ B批拆包自 [ThinkingStepRow]。 */
@Composable
private fun ThinkingStepChevron(onClick: (() -> Unit)?, hasContent: Boolean, expanded: Boolean) {
    if (onClick != null) {
        // 外部动作（如打开工具详情）→ 右向箭头提示可点，不随展开态旋转
        Icon(
            imageVector = AppIcons.Chevron_Right,
            contentDescription = null,
            modifier = Modifier.size(ChatPartsDimens.stepIconSize),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else if (hasContent) {
        Icon(
            imageVector = AppIcons.Chevron_Right,
            contentDescription = null,
            modifier = Modifier
                .size(ChatPartsDimens.stepIconSize)
                .rotate(if (expanded) -90f else 90f),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 时间线内容区：左侧竖线（drawBehind）+ 缩进内边距 + 内容槽（[content] 为空早 return）。④ B批拆包自 [ThinkingStepRow]。 */
@Composable
private fun ThinkingStepContentBox(
    content: (@Composable () -> Unit)?,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (content == null) return
    val lineColor = MaterialTheme.colorScheme.outlineVariant
    //：展开后的正文区也可点收起（原先只有标题行可点 ⇒ 点内容毫无反应，
    // 实测 #6/#7 点击 y=422/445 无任何状态变更）。点击目标与标题行同源（[clickTarget]），
    // 故「工具步骤 = 开详情 sheet」语义自动继承，不会误收起。
    // 不叠 indication：与标题行一致（关波纹，避免长正文上出现整块高亮）。
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(modifier)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .drawBehind {
                val x = ChatPartsDimens.timelineLineX.toPx()
                val top = ChatPartsDimens.contentTopPadding.toPx()
                val bottom = ChatPartsDimens.contentBottomPadding.toPx()
                drawLine(
                    color = lineColor,
                    start = Offset(x, top),
                    end = Offset(x, size.height - bottom),
                    strokeWidth = ChatPartsDimens.lineStrokeWidth.toPx(),
                )
            }
            .padding(
                start = ChatPartsDimens.contentIndent,
                top = ChatPartsDimens.contentTopPadding,
                bottom = ChatPartsDimens.contentBottomPadding,
            ),
    ) {
        content()
    }
}