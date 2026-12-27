package com.mine.mio.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import com.mine.mio.core.designsystem.theme.style.GroupCardVariant
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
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
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MioMotionMode

private val EtchedDividerHalfHeight = 1.dp
private val HairlineDividerHeight = 0.5.dp
private val DefaultCornerSpring: AnimationSpec<Dp> = spring(visibilityThreshold = Dp.VisibilityThreshold)

@Composable
internal fun rememberCardCornerAnimationSpec(): AnimationSpec<Dp> =
    if (LocalMioStyleKit.current.motionMode == MioMotionMode.Expressive) {
        MaterialTheme.motionScheme.fastSpatialSpec()
    } else {
        DefaultCornerSpring
    }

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
    val shapes = LocalMioStyleKit.current.shapes
    val innerCorner = shapes.groupInnerCorner
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    // 首条/末条（或跨子标题的边界）用外圆角、中间 item 用骨相内圆角；按下时整条浮起为全圆角
    val cornerSpec = rememberCardCornerAnimationSpec()
    val topCorner by animateDpAsState(
        targetValue = if (isPressed || isFirst) outerCorner else innerCorner,
        animationSpec = cornerSpec,
        label = "CardGroupTopCorner",
    )
    val bottomCorner by animateDpAsState(
        targetValue = if (isPressed || isLast) outerCorner else innerCorner,
        animationSpec = cornerSpec,
        label = "CardGroupBottomCorner",
    )
    val shape = shapes.shapeFor(
        topStart = topCorner,
        topEnd = topCorner,
        bottomEnd = bottomCorner,
        bottomStart = bottomCorner,
    )
    val cardStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null)

    // 外层 Box 挂 Modifier.surface（外阴影零裁切），内层 ListItem clip(shape) 仅裁切点击涟漪
    Box(
        modifier = item.modifier
            .fillMaxWidth()
            .surface(cardStyle, shape),
    ) {
        ListItem(
            supportingContent = item.supportingContent,
            leadingContent = item.leadingContent,
            trailingContent = item.trailingContent,
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .then(
                    // 点击/长按任一非空即可点：combinedClickable 统一承载（涟漪按压效果与旧 clickable 一致）
                    if (item.onClick != null || item.onLongClick != null) {
                        Modifier.combinedClickable(
                            interactionSource = interactionSource,
                            indication = LocalIndication.current,
                            onClick = { item.onClick?.invoke() },
                            onLongClick = item.onLongClick,
                        )
                    } else {
                        Modifier
                    },
                ),
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        ) {
            item.headlineContent()
        }
    }
}

// 可展开条目：头部行与普通 item 同视觉，整段共用一个表面与 clip 轮廓，
// 展开面板与头部无缝同气泡
@Composable
internal fun CardGroupExpandableListItem(
    item: CardGroupExpandableItem,
    isFirst: Boolean,
    isLast: Boolean,
    outerCorner: Dp = LocalMioStyleKit.current.shapes.groupOuterCorner,
) {
    val shapes = LocalMioStyleKit.current.shapes
    val innerCorner = shapes.groupInnerCorner
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val cornerSpec = rememberCardCornerAnimationSpec()
    val topCorner by animateDpAsState(
        targetValue = if (isPressed || isFirst) outerCorner else innerCorner,
        animationSpec = cornerSpec,
        label = "CardGroupExpandableTopCorner",
    )
    val bottomCorner by animateDpAsState(
        targetValue = if (isPressed || isLast) outerCorner else innerCorner,
        animationSpec = cornerSpec,
        label = "CardGroupExpandableBottomCorner",
    )
    val shape = shapes.shapeFor(
        topStart = topCorner,
        topEnd = topCorner,
        bottomEnd = bottomCorner,
        bottomStart = bottomCorner,
    )
    val cardStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null)

    // 外层 Box 挂 Modifier.surface（外阴影零裁切），内层 Column clip(shape) 承载头部与展开区
    Box(
        modifier = item.modifier
            .fillMaxWidth()
            .surface(cardStyle, shape),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape),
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
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            ) {
                item.headlineContent()
            }
            AnimatedVisibility(visible = item.expanded) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    item.expandedContent()
                }
            }
        }
    }
}

// 气泡内子标题：同表面、次级颜色小标签，上下留白以分区
@Composable
internal fun CardGroupHeader(
    content: @Composable () -> Unit,
    isFirst: Boolean,
    isLast: Boolean,
    outerCorner: Dp = LocalMioStyleKit.current.shapes.groupOuterCorner,
) {
    val shapes = LocalMioStyleKit.current.shapes
    val innerCorner = shapes.groupInnerCorner
    val topCorner = if (isFirst) outerCorner else innerCorner
    val bottomCorner = if (isLast) outerCorner else innerCorner
    val shape = shapes.shapeFor(
        topStart = topCorner,
        topEnd = topCorner,
        bottomEnd = bottomCorner,
        bottomStart = bottomCorner,
    )
    val cardStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null)

    CompositionLocalProvider(
        LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        ProvideTextStyle(MaterialTheme.typography.labelLarge) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .surface(cardStyle, shape),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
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
}

/**
 * 整壳分组卡片容器（供纯新拟态 SingleEtched 与液态玻璃 SingleHairlineInset 共用）：
 * - SingleEtched：整组包进单个 `Modifier.surface(SurfaceSlot.Card)` 外凸母板大卡，内部条目透明底 + 2dp 双线蚀刻凹缝；
 * - SingleHairlineInset：整组包进超椭圆清爽实底卡，内部条目透明底 + 16dp 左缩进 0.5dp 发丝线。
 */
@Composable
internal fun UnifiedShellCardGroupBody(
    entries: List<CardGroupEntry>,
    variant: GroupCardVariant,
    outerCorner: Dp,
) {
    if (entries.isEmpty()) return
    val shapes = LocalMioStyleKit.current.shapes
    val shellShape = remember(shapes.cornerCurve, outerCorner) { shapes.shapeFor(outerCorner) }
    val engine = LocalSurfaceEngine.current
    val shellStyle = when (variant) {
        GroupCardVariant.SingleEtched, GroupCardVariant.SingleHairlineInset ->
            engine.surface(SurfaceSlot.Card, hazeState = null)
        GroupCardVariant.Split -> engine.surface(SurfaceSlot.Card, hazeState = null)
    }

    // 若组内含子标题，按子标题切分为若干独立整壳段（子标题本身作柔和段标签）
    val segments = mutableListOf<Pair<(@Composable () -> Unit)?, List<CardGroupEntry>>>()
    var currentHeader: (@Composable () -> Unit)? = null
    var currentRows = mutableListOf<CardGroupEntry>()
    for (entry in entries) {
        if (entry is CardGroupEntry.Header) {
            if (currentRows.isNotEmpty() || currentHeader != null) {
                segments.add(currentHeader to currentRows)
                currentRows = mutableListOf()
            }
            currentHeader = entry.content
        } else {
            currentRows.add(entry)
        }
    }
    if (currentRows.isNotEmpty() || currentHeader != null) {
        segments.add(currentHeader to currentRows)
    }

    segments.forEachIndexed { segIdx, (headerContent, rows) ->
        if (headerContent != null) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
                ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = Dimens.cardGroupTitleStart,
                                top = if (segIdx == 0) Dimens.spacingXs else Dimens.spacingM,
                                bottom = Dimens.spacingS,
                            ),
                    ) {
                        headerContent()
                    }
                }
            }
        }
        if (rows.isNotEmpty()) {
            // 外层挂 Modifier.surface（外阴影零裁切），内层 Column clip(shellShape) 仅裁切条目涟漪
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .surface(shellStyle, shellShape),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shellShape),
                ) {
                    rows.forEachIndexed { rowIdx, rowEntry ->
                        when (rowEntry) {
                            is CardGroupEntry.Row -> UnifiedShellListItem(rowEntry.item)
                            is CardGroupEntry.Expandable -> UnifiedShellExpandableItem(rowEntry.item)
                            is CardGroupEntry.Header -> Unit
                        }
                        if (rowIdx != rows.lastIndex) {
                            UnifiedShellDivider(variant)
                        }
                    }
                }
            }
            if (segIdx != segments.lastIndex) {
                Spacer(modifier = Modifier.height(Dimens.spacingM))
            }
        }
    }
}

@Composable
private fun UnifiedShellListItem(item: CardGroupItem) {
    val interactionSource = remember { MutableInteractionSource() }
    ListItem(
        supportingContent = item.supportingContent,
        leadingContent = item.leadingContent,
        trailingContent = item.trailingContent,
        modifier = item.modifier
            .fillMaxWidth()
            .then(
                if (item.onClick != null || item.onLongClick != null) {
                    Modifier.combinedClickable(
                        interactionSource = interactionSource,
                        indication = LocalIndication.current,
                        onClick = { item.onClick?.invoke() },
                        onLongClick = item.onLongClick,
                    )
                } else {
                    Modifier
                },
            ),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    ) {
        item.headlineContent()
    }
}

@Composable
private fun UnifiedShellExpandableItem(item: CardGroupExpandableItem) {
    val interactionSource = remember { MutableInteractionSource() }
    Column(modifier = item.modifier.fillMaxWidth()) {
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
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        ) {
            item.headlineContent()
        }
        AnimatedVisibility(visible = item.expanded) {
            Box(modifier = Modifier.fillMaxWidth()) {
                item.expandedContent()
            }
        }
    }
}

@Composable
private fun UnifiedShellDivider(variant: GroupCardVariant) {
    val engine = LocalSurfaceEngine.current
    when (variant) {
        GroupCardVariant.SingleEtched -> {
            val (etchDark, etchLight) = engine.etchedDividerColors()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.spacingL),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(EtchedDividerHalfHeight)
                        .background(etchDark),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(EtchedDividerHalfHeight)
                        .background(etchLight),
                )
            }
        }
        GroupCardVariant.SingleHairlineInset -> {
            val hairlineColor = engine.dividerColor(
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = Dimens.spacingL)
                    .height(HairlineDividerHeight)
                    .background(hairlineColor),
            )
        }
        GroupCardVariant.Split -> Unit
    }
}
