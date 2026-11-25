package com.mine.mio.feature.chat.message.parts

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
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens

// 时间线步骤行的共享布局（恒占满宽）：左图标槽 + 标题行 + 右侧箭头 + 内容区。
// 有 onClick 时整行点击触发外部动作，否则有内容时可点切换展开/收起（关波纹）。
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
    releaseWhenClosed: Boolean = false,
    onContentHeight: ((Float) -> Unit)? = null, // 内容区实测高上报（px），自动闭合时用作收缩差额
) {
    val hasContent = content != null
    val expansion = rememberManualExpansion()
    // onClick 优先于展开/折叠：非空则整行点击触发外部动作，否则只有有内容才可点切换展开
    val clickTarget: (() -> Unit)? = onClick ?: if (hasContent) {
        expansionClick(expansion, expanded, onExpandedChange)
    } else null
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
        // 内容显现/隐去交给 RevealBox（满尺寸测一次 + 裁剪揭示，两方向对称；不叠 fade）
        RevealBox(visible = contentVisible && hasContent, releaseWhenClosed = releaseWhenClosed, expansion = expansion) {
            // 实测高挂 RevealBox 内侧：外侧读到的是插值后的裁剪高度，差额取样要的是内容满尺寸高
            val heightModifier = if (onContentHeight != null) {
                Modifier.onGloballyPositioned { onContentHeight(it.size.height.toFloat()) }
            } else {
                Modifier
            }
            ThinkingStepContentBox(content = content, onClick = clickTarget, modifier = heightModifier)
        }
    }
}

private fun expansionClick(expansion: ManualExpansion, expanded: Boolean, onChange: (Boolean) -> Unit): () -> Unit = {
    expansion.toggle(expanding = !expanded)
    onChange(!expanded)
}

// 左图标槽：icon 非空居中安放，否则画小圆点。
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

// 右侧箭头：onClick 非空固定右向（外部动作提示），否则有内容时随展开态旋转。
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

// 时间线内容区：左侧竖线（drawBehind）+ 缩进内边距 + 内容槽（content 为空早 return）。
@Composable
private fun ThinkingStepContentBox(
    content: (@Composable () -> Unit)?,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (content == null) return
    val lineColor = MaterialTheme.colorScheme.outlineVariant
    // 展开后的正文区也可点收起（点击目标与标题行同源，工具步骤的开详情语义自动继承）；
    // 不叠 indication，与标题行一致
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
