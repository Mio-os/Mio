package com.mine.mio.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioMotionMode
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.springSpec
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors

private val EtchedDividerHalfHeight = 1.dp
private val HairlineDividerHeight = 0.5.dp
private const val HairlineFallbackAlpha = 0.45f
private const val CardExpandMotionMillis = 200

@Composable
internal fun rememberCardCornerAnimationSpec(): AnimationSpec<Dp> {
    val kit = LocalMioStyleKit.current
    val reduced = LocalReducedMotion.current
    val motion = kit.tokens.motion
    return when {
        reduced || motion.paradigm == MotionParadigm.Instant ->
            motion.springSpec(visibilityThreshold = Dp.VisibilityThreshold, reducedMotion = reduced)
        kit.motionMode == MioMotionMode.Expressive -> MaterialTheme.motionScheme.fastSpatialSpec()
        else -> motion.springSpec(visibilityThreshold = Dp.VisibilityThreshold, reducedMotion = reduced)
    }
}

internal data class CardGroupItem(
    val onClick: (() -> Unit)?,
    val onLongClick: (() -> Unit)?,
    val modifier: Modifier,
    val headlineContent: @Composable () -> Unit,
    val supportingContent: (@Composable () -> Unit)?,
    val leadingContent: (@Composable () -> Unit)?,
    val trailingContent: (@Composable () -> Unit)?,
)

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
                CardGroupItem(onClick, onLongClick, modifier, headlineContent, supportingContent, leadingContent, trailingContent),
            ),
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
                    expanded, onExpandedChange, modifier, headlineContent, supportingContent, leadingContent, trailingContent, expandedContent,
                ),
            ),
        )
    }
}

@Composable
internal fun CardGroupTitleRow(
    title: (@Composable () -> Unit)?,
    titleAction: (@Composable () -> Unit)?,
) {
    if (title == null && titleAction == null) return
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.styleColors.colorScheme.primary) {
        ProvideTextStyle(MaterialTheme.typography.titleSmall) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = Dimens.cardGroupTitleStart,
                        top = Dimens.cardGroupTitleVertical,
                        bottom = Dimens.cardGroupTitleVertical,
                    ),
            ) {
                Box(modifier = Modifier.weight(1f)) { title?.invoke() }
                titleAction?.invoke()
            }
        }
    }
}

/** 分离拼合卡片分组容器（Mio 原风、Material 3 Expressive 与默认风格包消费）。 */
@Composable
fun SplitCardGroup(
    modifier: Modifier,
    title: (@Composable () -> Unit)?,
    titleAction: (@Composable () -> Unit)?,
    outerCorner: Dp?,
    content: CardGroupScope.() -> Unit,
) {
    val kit = LocalMioStyleKit.current
    val shapes = kit.shapes
    val scope = CardGroupScopeImpl().apply(content)
    val resolvedOuter = outerCorner ?: shapes.groupOuterCorner
    val fixedContainerShape = if (outerCorner == null && kit.tokens.shapes.container !is CornerBasedShape) {
        kit.tokens.shapes.container
    } else {
        null
    }

    Column(modifier = modifier) {
        CardGroupTitleRow(title, titleAction)
        scope.entries.forEachIndexed { index, entry ->
            val prevIsHeader = index > 0 && scope.entries[index - 1] is CardGroupEntry.Header
            val nextIsHeader = index < scope.entries.lastIndex && scope.entries[index + 1] is CardGroupEntry.Header
            val isFirst = index == 0 || prevIsHeader
            val isLast = index == scope.entries.lastIndex || nextIsHeader

            when (entry) {
                is CardGroupEntry.Header ->
                    CardGroupHeader(entry.content, isFirst, isLast, resolvedOuter, fixedContainerShape)
                is CardGroupEntry.Row ->
                    CardGroupListItem(entry.item, isFirst, isLast, outerCorner, fixedContainerShape)
                is CardGroupEntry.Expandable ->
                    CardGroupExpandableListItem(entry.item, isFirst, isLast, outerCorner, fixedContainerShape)
            }
            if (index != scope.entries.lastIndex && entry !is CardGroupEntry.Header) {
                Spacer(modifier = Modifier.height(shapes.groupItemSpacing))
            }
        }
    }
}

/** 整壳分组卡片容器（供纯新拟态 2dp 蚀刻缝与液态玻璃 0.5dp 发丝线分别由各自 controlRenderer 注入分隔线）。 */
@Composable
fun UnifiedShellCardGroup(
    modifier: Modifier,
    title: (@Composable () -> Unit)?,
    titleAction: (@Composable () -> Unit)?,
    outerCorner: Dp?,
    divider: @Composable () -> Unit,
    content: CardGroupScope.() -> Unit,
) {
    val scope = CardGroupScopeImpl().apply(content)
    Column(modifier = modifier) {
        CardGroupTitleRow(title, titleAction)
        UnifiedShellCardGroupBody(
            entries = scope.entries,
            outerCorner = outerCorner,
            divider = divider,
        )
    }
}

@Composable
fun EtchedCardGroupDivider() {
    val (etchDark, etchLight) = LocalSurfaceEngine.current.etchedDividerColors()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.spacingL),
    ) {
        Box(modifier = Modifier.fillMaxWidth().height(EtchedDividerHalfHeight).drawBehind { drawRect(etchDark) })
        Box(modifier = Modifier.fillMaxWidth().height(EtchedDividerHalfHeight).drawBehind { drawRect(etchLight) })
    }
}

@Composable
fun HairlineInsetCardGroupDivider() {
    val hairlineColor = LocalSurfaceEngine.current.dividerColor()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Dimens.spacingL)
            .height(HairlineDividerHeight)
            .drawBehind { drawRect(hairlineColor) },
    )
}

@Composable
private fun rememberSplitItemShape(
    isFirst: Boolean,
    isLast: Boolean,
    isPressed: Boolean,
    outerCorner: Dp,
    fixedShape: Shape?,
): Shape {
    if (fixedShape != null) return fixedShape
    val shapes = LocalMioStyleKit.current.shapes
    val innerCorner = shapes.groupInnerCorner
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
    return shapes.shapeFor(topCorner, topCorner, bottomCorner, bottomCorner)
}

@Composable
internal fun CardGroupListItem(
    item: CardGroupItem,
    isFirst: Boolean,
    isLast: Boolean,
    outerCorner: Dp? = null,
    fixedShape: Shape? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val shape = when {
        fixedShape != null -> fixedShape
        outerCorner != null -> rememberSplitItemShape(isFirst, isLast, isPressed, outerCorner, null)
        else -> LocalMioStyleKit.current.controlRenderer.groupedCardShape(
            grouped = true,
            isFirst = isFirst,
            isLast = isLast,
            isPressed = isPressed,
        )
    }
    val cardStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null)

    Box(modifier = item.modifier.fillMaxWidth().surface(cardStyle, shape)) {
        LocalMioStyleKit.current.controlRenderer.ListItem(
            headlineContent = item.headlineContent,
            supportingContent = item.supportingContent,
            leadingContent = item.leadingContent,
            trailingContent = item.trailingContent,
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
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
        )
    }
}

@Composable
internal fun CardGroupExpandableListItem(
    item: CardGroupExpandableItem,
    isFirst: Boolean,
    isLast: Boolean,
    outerCorner: Dp? = null,
    fixedShape: Shape? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val shape = when {
        fixedShape != null -> fixedShape
        outerCorner != null -> rememberSplitItemShape(isFirst, isLast, isPressed, outerCorner, null)
        else -> LocalMioStyleKit.current.controlRenderer.groupedCardShape(
            grouped = true,
            isFirst = isFirst,
            isLast = isLast,
            isPressed = isPressed,
        )
    }
    val cardStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null)

    Box(modifier = item.modifier.fillMaxWidth().surface(cardStyle, shape)) {
        Column(modifier = Modifier.fillMaxWidth().clip(shape)) {
            LocalMioStyleKit.current.controlRenderer.ListItem(
                headlineContent = item.headlineContent,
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
            )
            AnimatedVisibility(
                visible = item.expanded,
                enter = fadeIn(mioTween(CardExpandMotionMillis)) + expandVertically(mioTween(CardExpandMotionMillis)),
                exit = fadeOut(mioTween(CardExpandMotionMillis)) + shrinkVertically(mioTween(CardExpandMotionMillis)),
            ) {
                Box(modifier = Modifier.fillMaxWidth()) { item.expandedContent() }
            }
        }
    }
}

@Composable
internal fun CardGroupHeader(
    content: @Composable () -> Unit,
    isFirst: Boolean,
    isLast: Boolean,
    outerCorner: Dp = LocalMioStyleKit.current.shapes.groupOuterCorner,
    fixedShape: Shape? = null,
) {
    val shapes = LocalMioStyleKit.current.shapes
    val shape = fixedShape ?: run {
        val inner = shapes.groupInnerCorner
        val top = if (isFirst) outerCorner else inner
        val bottom = if (isLast) outerCorner else inner
        shapes.shapeFor(top, top, bottom, bottom)
    }
    val cardStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null)

    CompositionLocalProvider(LocalContentColor provides MaterialTheme.styleColors.colorScheme.onSurfaceVariant) {
        ProvideTextStyle(MaterialTheme.typography.labelLarge) {
            Box(modifier = Modifier.fillMaxWidth().surface(cardStyle, shape)) {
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

@Composable
private fun UnifiedShellCardGroupBody(
    entries: List<CardGroupEntry>,
    outerCorner: Dp?,
    divider: @Composable () -> Unit,
) {
    if (entries.isEmpty()) return
    val kit = LocalMioStyleKit.current
    val shapes = kit.shapes
    val shellShape = if (outerCorner != null) {
        remember(shapes, outerCorner) { shapes.shapeFor(outerCorner) }
    } else {
        kit.tokens.shapes.container
    }
    val shellStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Card, hazeState = null)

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
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.styleColors.colorScheme.onSurfaceVariant) {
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
            Box(modifier = Modifier.fillMaxWidth().surface(shellStyle, shellShape)) {
                Column(modifier = Modifier.fillMaxWidth().clip(shellShape)) {
                    rows.forEachIndexed { rowIdx, rowEntry ->
                        when (rowEntry) {
                            is CardGroupEntry.Row -> UnifiedShellListItem(rowEntry.item)
                            is CardGroupEntry.Expandable -> UnifiedShellExpandableItem(rowEntry.item)
                            is CardGroupEntry.Header -> Unit
                        }
                        if (rowIdx != rows.lastIndex) divider()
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
    LocalMioStyleKit.current.controlRenderer.ListItem(
        headlineContent = item.headlineContent,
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
    )
}

@Composable
private fun UnifiedShellExpandableItem(item: CardGroupExpandableItem) {
    val interactionSource = remember { MutableInteractionSource() }
    Column(modifier = item.modifier.fillMaxWidth()) {
        LocalMioStyleKit.current.controlRenderer.ListItem(
            headlineContent = item.headlineContent,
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
        )
        AnimatedVisibility(
            visible = item.expanded,
            enter = fadeIn(mioTween(CardExpandMotionMillis)) + expandVertically(mioTween(CardExpandMotionMillis)),
            exit = fadeOut(mioTween(CardExpandMotionMillis)) + shrinkVertically(mioTween(CardExpandMotionMillis)),
        ) {
            Box(modifier = Modifier.fillMaxWidth()) { item.expandedContent() }
        }
    }
}
