package com.mine.mio.core.designsystem.theme.style.packs.original

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors

private val OriginalCardGroupTitleStart = 12.dp
private val OriginalCardGroupTitleVertical = 8.dp
private val OriginalCardGroupHeaderStart = 16.dp
private val OriginalCardGroupHeaderTop = 12.dp
private val OriginalCardGroupHeaderBottom = 8.dp
private const val OriginalCardExpandMotionMillis = 200

private data class OriginalCardGroupItem(
    val onClick: (() -> Unit)?,
    val onLongClick: (() -> Unit)?,
    val modifier: Modifier,
    val headlineContent: @Composable () -> Unit,
    val supportingContent: (@Composable () -> Unit)?,
    val leadingContent: (@Composable () -> Unit)?,
    val trailingContent: (@Composable () -> Unit)?,
)

private data class OriginalCardGroupExpandableItem(
    val expanded: Boolean,
    val onExpandedChange: (Boolean) -> Unit,
    val modifier: Modifier,
    val headlineContent: @Composable () -> Unit,
    val supportingContent: (@Composable () -> Unit)?,
    val leadingContent: (@Composable () -> Unit)?,
    val trailingContent: (@Composable () -> Unit)?,
    val expandedContent: @Composable () -> Unit,
)

private sealed interface OriginalCardGroupEntry {
    data class Row(val item: OriginalCardGroupItem) : OriginalCardGroupEntry
    data class Header(val content: @Composable () -> Unit) : OriginalCardGroupEntry
    data class Expandable(val item: OriginalCardGroupExpandableItem) : OriginalCardGroupEntry
}

private class OriginalCardGroupScopeImpl : CardGroupScope {
    val entries = mutableListOf<OriginalCardGroupEntry>()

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
            OriginalCardGroupEntry.Row(
                OriginalCardGroupItem(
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
        entries.add(OriginalCardGroupEntry.Header(content))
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
            OriginalCardGroupEntry.Expandable(
                OriginalCardGroupExpandableItem(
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
 * Mio 原风分离拼合卡片圆角（外圆角 20dp / 内圆角 4dp / 项间距 2dp），无按压变形。
 */
@Composable
internal fun rememberOriginalGroupedCardShape(
    grouped: Boolean,
    isFirst: Boolean,
    isLast: Boolean,
    outerCornerOverride: Dp? = null,
): Shape = LocalMioStyleKit.current.shapes.groupedItemShape(
    grouped = grouped,
    isFirst = isFirst,
    isLast = isLast,
    isPressed = false,
    outerCornerOverride = outerCornerOverride,
)

@Composable
internal fun OriginalCardGroupImpl(
    modifier: Modifier,
    title: (@Composable () -> Unit)?,
    titleAction: (@Composable () -> Unit)?,
    outerCorner: Dp?,
    content: CardGroupScope.() -> Unit,
) {
    val kit = LocalMioStyleKit.current
    val shapes = kit.shapes
    val scope = OriginalCardGroupScopeImpl().apply(content)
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
                                start = OriginalCardGroupTitleStart,
                                top = OriginalCardGroupTitleVertical,
                                bottom = OriginalCardGroupTitleVertical,
                            ),
                    ) {
                        Box(modifier = Modifier.weight(1f)) { title?.invoke() }
                        titleAction?.invoke()
                    }
                }
            }
        }
        scope.entries.forEachIndexed { index, entry ->
            val prevIsHeader = index > 0 && scope.entries[index - 1] is OriginalCardGroupEntry.Header
            val nextIsHeader = index < scope.entries.lastIndex && scope.entries[index + 1] is OriginalCardGroupEntry.Header
            val isFirst = index == 0 || prevIsHeader
            val isLast = index == scope.entries.lastIndex || nextIsHeader
            when (entry) {
                is OriginalCardGroupEntry.Header ->
                    OriginalCardGroupHeaderRow(entry.content, isFirst, isLast, resolvedOuter, fixedShape)
                is OriginalCardGroupEntry.Row ->
                    OriginalCardGroupRowItem(entry.item, isFirst, isLast, outerCorner, fixedShape)
                is OriginalCardGroupEntry.Expandable ->
                    OriginalCardGroupExpandableRowItem(entry.item, isFirst, isLast, outerCorner, fixedShape)
            }
            if (index != scope.entries.lastIndex && entry !is OriginalCardGroupEntry.Header) {
                Spacer(modifier = Modifier.height(shapes.groupItemSpacing))
            }
        }
    }
}

@Composable
private fun OriginalCardGroupHeaderRow(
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
                            start = OriginalCardGroupHeaderStart,
                            top = OriginalCardGroupHeaderTop,
                            bottom = OriginalCardGroupHeaderBottom,
                        ),
                ) {
                    content()
                }
            }
        }
    }
}

@Composable
private fun OriginalCardGroupRowItem(
    item: OriginalCardGroupItem,
    isFirst: Boolean,
    isLast: Boolean,
    outerCorner: Dp?,
    fixedShape: Shape?,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val shape = fixedShape ?: rememberOriginalGroupedCardShape(
        grouped = true,
        isFirst = isFirst,
        isLast = isLast,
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
private fun OriginalCardGroupExpandableRowItem(
    item: OriginalCardGroupExpandableItem,
    isFirst: Boolean,
    isLast: Boolean,
    outerCorner: Dp?,
    fixedShape: Shape?,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val shape = fixedShape ?: rememberOriginalGroupedCardShape(
        grouped = true,
        isFirst = isFirst,
        isLast = isLast,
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
                enter = fadeIn(mioTween(OriginalCardExpandMotionMillis)) + expandVertically(mioTween(OriginalCardExpandMotionMillis)),
                exit = fadeOut(mioTween(OriginalCardExpandMotionMillis)) + shrinkVertically(mioTween(OriginalCardExpandMotionMillis)),
            ) {
                Box(modifier = Modifier.fillMaxWidth()) { item.expandedContent() }
            }
        }
    }
}
