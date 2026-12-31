package com.mine.mio.core.designsystem.theme.style.packs.m3e

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors

private val M3eCardGroupTitleStart = 12.dp
private val M3eCardGroupTitleVertical = 8.dp
private val M3eCardGroupHeaderStart = 16.dp
private val M3eCardGroupHeaderTop = 12.dp
private val M3eCardGroupHeaderBottom = 8.dp
private val M3eCardDefaultPressedCorner = 8.dp
private const val M3eCardExpandMotionMillis = 200

private data class M3eCardGroupItem(
    val onClick: (() -> Unit)?,
    val onLongClick: (() -> Unit)?,
    val modifier: Modifier,
    val headlineContent: @Composable () -> Unit,
    val supportingContent: (@Composable () -> Unit)?,
    val leadingContent: (@Composable () -> Unit)?,
    val trailingContent: (@Composable () -> Unit)?,
)

private data class M3eCardGroupExpandableItem(
    val expanded: Boolean,
    val onExpandedChange: (Boolean) -> Unit,
    val modifier: Modifier,
    val headlineContent: @Composable () -> Unit,
    val supportingContent: (@Composable () -> Unit)?,
    val leadingContent: (@Composable () -> Unit)?,
    val trailingContent: (@Composable () -> Unit)?,
    val expandedContent: @Composable () -> Unit,
)

private sealed interface M3eCardGroupEntry {
    data class Row(val item: M3eCardGroupItem) : M3eCardGroupEntry
    data class Header(val content: @Composable () -> Unit) : M3eCardGroupEntry
    data class Expandable(val item: M3eCardGroupExpandableItem) : M3eCardGroupEntry
}

private class M3eCardGroupScopeImpl : CardGroupScope {
    val entries = mutableListOf<M3eCardGroupEntry>()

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
            M3eCardGroupEntry.Row(
                M3eCardGroupItem(
                    onClick = onClick,
                    onLongClick = onLongClick,
                    modifier = modifier,
                    headlineContent = headlineContent,
                    supportingContent = supportingContent,
                    leadingContent = leadingContent,
                    trailingContent = trailingContent,
                ),
            ),
        )
    }

    override fun header(content: @Composable () -> Unit) {
        entries.add(M3eCardGroupEntry.Header(content))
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
            M3eCardGroupEntry.Expandable(
                M3eCardGroupExpandableItem(
                    expanded = expanded,
                    onExpandedChange = onExpandedChange,
                    modifier = modifier,
                    headlineContent = headlineContent,
                    supportingContent = supportingContent,
                    leadingContent = leadingContent,
                    trailingContent = trailingContent,
                    expandedContent = expandedContent,
                ),
            ),
        )
    }
}

/**
 * M3E 表达性分组卡片动态圆角：外圆角 24dp / 内圆角 4dp / 按压形变 8dp，由 `fastSpatialSpec()` 弹性驱动。
 */
@Composable
internal fun rememberM3eGroupedCardShape(
    grouped: Boolean,
    isFirst: Boolean,
    isLast: Boolean,
    isPressed: Boolean,
    outerCornerOverride: Dp? = null,
): Shape {
    val kit = LocalMioStyleKit.current
    val shapes = kit.shapes
    if (shapes.isSharpGeometry || !grouped || (outerCornerOverride == null && shapes.container !is CornerBasedShape)) {
        return shapes.groupedItemShape(
            grouped = grouped,
            isFirst = isFirst,
            isLast = isLast,
            isPressed = isPressed,
            outerCornerOverride = outerCornerOverride,
        )
    }
    val instant = LocalReducedMotion.current || kit.tokens.motion.paradigm == MotionParadigm.Instant
    val pressedCorner = shapes.groupPressedCorner ?: M3eCardDefaultPressedCorner
    if (instant) {
        return shapes.groupedItemShape(
            grouped = true,
            isFirst = isFirst,
            isLast = isLast,
            isPressed = false,
            outerCornerOverride = outerCornerOverride,
        )
    }
    val outer = outerCornerOverride ?: shapes.groupOuterCorner
    val inner = shapes.groupInnerCorner
    val targetTop = if (isPressed) pressedCorner else if (isFirst) outer else inner
    val targetBottom = if (isPressed) pressedCorner else if (isLast) outer else inner
    val spec = MaterialTheme.motionScheme.fastSpatialSpec<Dp>()
    val topCorner by animateDpAsState(targetValue = targetTop, animationSpec = spec, label = "M3eCardTopCorner")
    val bottomCorner by animateDpAsState(targetValue = targetBottom, animationSpec = spec, label = "M3eCardBottomCorner")
    return shapes.shapeFor(topCorner, topCorner, bottomCorner, bottomCorner)
}

@Composable
internal fun M3eCardGroupImpl(
    modifier: Modifier,
    title: (@Composable () -> Unit)?,
    titleAction: (@Composable () -> Unit)?,
    outerCorner: Dp?,
    content: CardGroupScope.() -> Unit,
) {
    val kit = LocalMioStyleKit.current
    val shapes = kit.shapes
    val scope = M3eCardGroupScopeImpl().apply(content)
    val resolvedOuter = outerCorner ?: shapes.groupOuterCorner
    val fixedShape = if (outerCorner == null && kit.tokens.shapes.container !is CornerBasedShape) {
        kit.tokens.shapes.container
    } else {
        null
    }

    Column(modifier = modifier) {
        if (title != null || titleAction != null) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.styleColors.colorScheme.primary) {
                ProvideTextStyle(MaterialTheme.typography.titleSmall) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = M3eCardGroupTitleStart,
                                top = M3eCardGroupTitleVertical,
                                bottom = M3eCardGroupTitleVertical,
                            ),
                    ) {
                        Box(modifier = Modifier.weight(1f)) { title?.invoke() }
                        titleAction?.invoke()
                    }
                }
            }
        }
        scope.entries.forEachIndexed { index, entry ->
            val prevIsHeader = index > 0 && scope.entries[index - 1] is M3eCardGroupEntry.Header
            val nextIsHeader = index < scope.entries.lastIndex && scope.entries[index + 1] is M3eCardGroupEntry.Header
            val isFirst = index == 0 || prevIsHeader
            val isLast = index == scope.entries.lastIndex || nextIsHeader
            when (entry) {
                is M3eCardGroupEntry.Header ->
                    M3eCardGroupHeaderRow(entry.content, isFirst, isLast, resolvedOuter, fixedShape)
                is M3eCardGroupEntry.Row ->
                    M3eCardGroupRowItem(entry.item, isFirst, isLast, outerCorner, fixedShape)
                is M3eCardGroupEntry.Expandable ->
                    M3eCardGroupExpandableRowItem(entry.item, isFirst, isLast, outerCorner, fixedShape)
            }
            if (index != scope.entries.lastIndex && entry !is M3eCardGroupEntry.Header) {
                Spacer(modifier = Modifier.height(shapes.groupItemSpacing))
            }
        }
    }
}

@Composable
private fun M3eCardGroupHeaderRow(
    content: @Composable () -> Unit,
    isFirst: Boolean,
    isLast: Boolean,
    outerCorner: Dp,
    fixedShape: Shape?,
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
                            start = M3eCardGroupHeaderStart,
                            top = M3eCardGroupHeaderTop,
                            bottom = M3eCardGroupHeaderBottom,
                        ),
                ) {
                    content()
                }
            }
        }
    }
}

@Composable
private fun M3eCardGroupRowItem(
    item: M3eCardGroupItem,
    isFirst: Boolean,
    isLast: Boolean,
    outerCorner: Dp?,
    fixedShape: Shape?,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val shape = fixedShape ?: rememberM3eGroupedCardShape(
        grouped = true,
        isFirst = isFirst,
        isLast = isLast,
        isPressed = isPressed,
        outerCornerOverride = outerCorner,
    )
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
private fun M3eCardGroupExpandableRowItem(
    item: M3eCardGroupExpandableItem,
    isFirst: Boolean,
    isLast: Boolean,
    outerCorner: Dp?,
    fixedShape: Shape?,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val shape = fixedShape ?: rememberM3eGroupedCardShape(
        grouped = true,
        isFirst = isFirst,
        isLast = isLast,
        isPressed = isPressed,
        outerCornerOverride = outerCorner,
    )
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
                enter = fadeIn(mioTween(M3eCardExpandMotionMillis)) + expandVertically(mioTween(M3eCardExpandMotionMillis)),
                exit = fadeOut(mioTween(M3eCardExpandMotionMillis)) + shrinkVertically(mioTween(M3eCardExpandMotionMillis)),
            ) {
                Box(modifier = Modifier.fillMaxWidth()) { item.expandedContent() }
            }
        }
    }
}
