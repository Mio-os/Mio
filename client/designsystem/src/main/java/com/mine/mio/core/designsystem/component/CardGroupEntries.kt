package com.mine.mio.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.RectangleShape
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.solidColor
import com.mine.mio.core.designsystem.theme.style.solidStyle
import com.mine.mio.core.designsystem.theme.style.surface
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

// CardGroup 的实现件：条目模型 + DSL 收集器 + 三种条目渲染器（公共 API 留在 CardGroup.kt）。
// internal = Kotlin 顶层 private 是文件作用域，跨文件即失效；仍不出 designsystem 模块

internal data class CardGroupItem(
    val onClick: (() -> Unit)?,
    val onLongClick: (() -> Unit)?,
    val modifier: Modifier,
    val headlineContent: @Composable () -> Unit,
    val supportingContent: (@Composable () -> Unit)?,
    val leadingContent: (@Composable () -> Unit)?,
    val trailingContent: (@Composable () -> Unit)?,
)

// 可展开条目：expanded 由调用方持有（组件无状态），expandedContent 是展开面板
internal data class CardGroupExpandableItem(
    val expanded: Boolean,
    val onExpandedChange: (Boolean) -> Unit,
    val modifier: Modifier,
    val headlineContent: @Composable () -> Unit,
    val supportingContent: (@Composable () -> Unit)?,
    val leadingContent: (@Composable () -> Unit)?,
    val trailingContent: (@Composable () -> Unit)?,
    val expandedContent: @Composable () -> Unit,
)

// 气泡内的一条内容：普通 item / 子标题（视觉分区）/ 可展开条目
internal sealed interface CardGroupEntry {
    data class Row(val item: CardGroupItem) : CardGroupEntry
    data class Header(val content: @Composable () -> Unit) : CardGroupEntry
    data class Expandable(val item: CardGroupExpandableItem) : CardGroupEntry
}

internal class CardGroupScopeImpl : CardGroupScope {
    val entries = mutableListOf<CardGroupEntry>()

    override fun item(
        onClick: (() -> Unit)?,
        onLongClick: (() -> Unit)?,
        modifier: Modifier,
        supportingContent: (@Composable () -> Unit)?,
        leadingContent: (@Composable () -> Unit)?,
        trailingContent: (@Composable () -> Unit)?,
        headlineContent: @Composable () -> Unit,
    ) {
        entries.add(
            CardGroupEntry.Row(
                CardGroupItem(
                    onClick = onClick,
                    onLongClick = onLongClick,
                    modifier = modifier,
                    headlineContent = headlineContent,
                    supportingContent = supportingContent,
                    leadingContent = leadingContent,
                    trailingContent = trailingContent,
                )
            )
        )
    }

    override fun header(content: @Composable () -> Unit) {
        entries.add(CardGroupEntry.Header(content))
    }

    override fun expandableItem(
        expanded: Boolean,
        onExpandedChange: (Boolean) -> Unit,
        modifier: Modifier,
        supportingContent: (@Composable () -> Unit)?,
        leadingContent: (@Composable () -> Unit)?,
        trailingContent: (@Composable () -> Unit)?,
        headlineContent: @Composable () -> Unit,
        expandedContent: @Composable () -> Unit,
    ) {
        entries.add(
            CardGroupEntry.Expandable(
                CardGroupExpandableItem(
                    expanded = expanded,
                    onExpandedChange = onExpandedChange,
                    modifier = modifier,
                    headlineContent = headlineContent,
                    supportingContent = supportingContent,
                    leadingContent = leadingContent,
                    trailingContent = trailingContent,
                    expandedContent = expandedContent,
                )
            )
        )
    }
}

@Composable
internal fun CardGroupListItem(
    item: CardGroupItem,
    isFirst: Boolean,
    isLast: Boolean,
    outerCorner: Dp = LocalMioStyleKit.current.shapes.groupOuterCorner,
) {
    val innerCorner = LocalMioStyleKit.current.shapes.groupInnerCorner
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    // 首条/末条（或跨子标题的边界）用外圆角、中间 item 用骨相内圆角；按下时整条浮起为全圆角
    val topCorner by animateDpAsState(
        targetValue = if (isPressed || isFirst) outerCorner else innerCorner,
        label = "CardGroupTopCorner",
    )
    val bottomCorner by animateDpAsState(
        targetValue = if (isPressed || isLast) outerCorner else innerCorner,
        label = "CardGroupBottomCorner",
    )

    ListItem(
        supportingContent = item.supportingContent,
        leadingContent = item.leadingContent,
        trailingContent = item.trailingContent,
        modifier = item.modifier
            .fillMaxWidth()
            .clip(
                RoundedCornerShape(
                    topStart = topCorner,
                    topEnd = topCorner,
                    bottomStart = bottomCorner,
                    bottomEnd = bottomCorner,
                )
            )
            .then(
                // 点击/长按任一非空即可点：combinedClickable 统一承载（涟漪按压效果与旧 clickable 一致）
                if (item.onClick != null || item.onLongClick != null) {
                    Modifier.combinedClickable(
                        interactionSource = interactionSource,
                        indication = LocalIndication.current,
                        onClick = { item.onClick?.invoke() },
                        onLongClick = item.onLongClick,
                    )
                } else Modifier
            ),
        colors = ListItemDefaults.colors(containerColor = solidColor(SchemeColorSlot.SurfaceBright)),
    ) {
        item.headlineContent()
    }
}

// 可展开条目：头部行与普通 item 同视觉，整段共用一个 clip 轮廓，
// 展开面板与头部无缝同气泡
@Composable
internal fun CardGroupExpandableListItem(
    item: CardGroupExpandableItem,
    isFirst: Boolean,
    isLast: Boolean,
    outerCorner: Dp = LocalMioStyleKit.current.shapes.groupOuterCorner,
) {
    val innerCorner = LocalMioStyleKit.current.shapes.groupInnerCorner
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val topCorner by animateDpAsState(
        targetValue = if (isPressed || isFirst) outerCorner else innerCorner,
        label = "CardGroupExpandableTopCorner",
    )
    val bottomCorner by animateDpAsState(
        targetValue = if (isPressed || isLast) outerCorner else innerCorner,
        label = "CardGroupExpandableBottomCorner",
    )

    Column(
        modifier = item.modifier
            .fillMaxWidth()
            .clip(
                RoundedCornerShape(
                    topStart = topCorner,
                    topEnd = topCorner,
                    bottomStart = bottomCorner,
                    bottomEnd = bottomCorner,
                )
            ),
    ) {
        ListItem(
            supportingContent = item.supportingContent,
            leadingContent = item.leadingContent,
            trailingContent = item.trailingContent,
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    stateDescription = if (item.expanded) "已展开" else "已收起"
                    if (item.expanded) {
                        collapse { item.onExpandedChange(false); true }
                    } else {
                        expand { item.onExpandedChange(true); true }
                    }
                }
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    onClick = { item.onExpandedChange(!item.expanded) },
                ),
            colors = ListItemDefaults.colors(containerColor = solidColor(SchemeColorSlot.SurfaceBright)),
        ) {
            item.headlineContent()
        }
        AnimatedVisibility(visible = item.expanded) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .surface(solidStyle(SchemeColorSlot.SurfaceBright), RectangleShape),
            ) {
                item.expandedContent()
            }
        }
    }
}

// 气泡内子标题：同背景、次级颜色小标签，上下留白以分区
@Composable
internal fun CardGroupHeader(
    content: @Composable () -> Unit,
    isFirst: Boolean,
    isLast: Boolean,
    outerCorner: Dp = LocalMioStyleKit.current.shapes.groupOuterCorner,
) {
    val innerCorner = LocalMioStyleKit.current.shapes.groupInnerCorner
    val topCorner = if (isFirst) outerCorner else innerCorner
    val bottomCorner = if (isLast) outerCorner else innerCorner

    CompositionLocalProvider(
        LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        ProvideTextStyle(MaterialTheme.typography.labelLarge) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(
                        RoundedCornerShape(
                            topStart = topCorner,
                            topEnd = topCorner,
                            bottomStart = bottomCorner,
                            bottomEnd = bottomCorner,
                        )
                    )
                    .surface(solidStyle(SchemeColorSlot.SurfaceBright), RectangleShape)
                    .padding(
                        start = Dimens.cardGroupHeaderStart,
                        top = Dimens.cardGroupHeaderTop,
                        bottom = Dimens.cardGroupHeaderBottom,
                    ),
            ) {
                content()
            }
        }
    }
}
