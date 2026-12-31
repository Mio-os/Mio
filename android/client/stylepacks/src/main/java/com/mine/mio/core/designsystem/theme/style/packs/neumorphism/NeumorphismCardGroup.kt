package com.mine.mio.core.designsystem.theme.style.packs.neumorphism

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
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors

private val MonolithGroupTitleStart = 12.dp
private val MonolithGroupTitleVertical = 8.dp
private val MonolithEtchHalfHeight = 1.dp
private const val MonolithExpandMotionMs = 200
private const val MonolithStateExpanded = "已展开"
private const val MonolithStateCollapsed = "已收起"

private data class NeumorphismGroupItem(
    val onClick: (() -> Unit)?,
    val onLongClick: (() -> Unit)?,
    val modifier: Modifier,
    val headlineContent: @Composable () -> Unit,
    val supportingContent: (@Composable () -> Unit)?,
    val leadingContent: (@Composable () -> Unit)?,
    val trailingContent: (@Composable () -> Unit)?,
)

private data class NeumorphismGroupExpandable(
    val expanded: Boolean,
    val onExpandedChange: (Boolean) -> Unit,
    val modifier: Modifier,
    val headlineContent: @Composable () -> Unit,
    val supportingContent: (@Composable () -> Unit)?,
    val leadingContent: (@Composable () -> Unit)?,
    val trailingContent: (@Composable () -> Unit)?,
    val expandedContent: @Composable () -> Unit,
)

private sealed interface NeumorphismGroupEntry {
    data class Row(val item: NeumorphismGroupItem) : NeumorphismGroupEntry
    data class Header(val content: @Composable () -> Unit) : NeumorphismGroupEntry
    data class Expandable(val item: NeumorphismGroupExpandable) : NeumorphismGroupEntry
}

private class NeumorphismCardGroupScopeImpl : CardGroupScope {
    val entries = mutableListOf<NeumorphismGroupEntry>()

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
            NeumorphismGroupEntry.Row(
                NeumorphismGroupItem(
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
        entries.add(NeumorphismGroupEntry.Header(content))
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
            NeumorphismGroupEntry.Expandable(
                NeumorphismGroupExpandable(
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
 * 纯新拟态独立整壳蚀刻卡片分组：单块浮雕母板（`SurfaceSlot.Card`）配合 2dp 双线蚀刻槽分隔条目，
 * 支持动态圆角↔直角热切（零默认回落）。
 */
@Composable
internal fun NeumorphismCardGroupImpl(
    modifier: Modifier,
    title: (@Composable () -> Unit)?,
    titleAction: (@Composable () -> Unit)?,
    outerCorner: Dp?,
    content: CardGroupScope.() -> Unit,
) {
    val scope = NeumorphismCardGroupScopeImpl().apply(content)
    Column(modifier = modifier) {
        if (title != null || titleAction != null) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.styleColors.colorScheme.primary) {
                ProvideTextStyle(MaterialTheme.typography.titleSmall) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = MonolithGroupTitleStart,
                                top = MonolithGroupTitleVertical,
                                bottom = MonolithGroupTitleVertical,
                            ),
                    ) {
                        Box(modifier = Modifier.weight(1f)) { title?.invoke() }
                        titleAction?.invoke()
                    }
                }
            }
        }
        if (scope.entries.isEmpty()) return@Column

        val kit = LocalMioStyleKit.current
        val shapes = kit.shapes
        val shellShape = if (outerCorner != null) {
            remember(shapes, outerCorner) { shapes.shapeFor(outerCorner) }
        } else {
            kit.tokens.shapes.container
        }
        val shellStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Card, hazeState = null)

        val segments = mutableListOf<Pair<(@Composable () -> Unit)?, List<NeumorphismGroupEntry>>>()
        var currentHeader: (@Composable () -> Unit)? = null
        var currentRows = mutableListOf<NeumorphismGroupEntry>()
        for (entry in scope.entries) {
            if (entry is NeumorphismGroupEntry.Header) {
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
                                    start = MonolithGroupTitleStart,
                                    top = if (segIdx == 0) MaterialTheme.mioSpacing.xs else MaterialTheme.mioSpacing.m,
                                    bottom = MaterialTheme.mioSpacing.s,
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
                                is NeumorphismGroupEntry.Row -> NeumorphismShellListItem(rowEntry.item)
                                is NeumorphismGroupEntry.Expandable -> NeumorphismShellExpandableItem(rowEntry.item)
                                is NeumorphismGroupEntry.Header -> Unit
                            }
                            if (rowIdx != rows.lastIndex) {
                                NeumorphismEtchedSeam()
                            }
                        }
                    }
                }
                if (segIdx != segments.lastIndex) {
                    Spacer(modifier = Modifier.height(MaterialTheme.mioSpacing.m))
                }
            }
        }
    }
}

@Composable
internal fun NeumorphismEtchedSeam(modifier: Modifier = Modifier) {
    val (etchDark, etchLight) = LocalSurfaceEngine.current.etchedDividerColors()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.mioSpacing.l),
    ) {
        Box(modifier = Modifier.fillMaxWidth().height(MonolithEtchHalfHeight).drawBehind { drawRect(etchDark) })
        Box(modifier = Modifier.fillMaxWidth().height(MonolithEtchHalfHeight).drawBehind { drawRect(etchLight) })
    }
}

@Composable
private fun NeumorphismShellListItem(item: NeumorphismGroupItem) {
    val interactionSource = remember { MutableInteractionSource() }
    NeumorphismControlRenderer.ListItem(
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
private fun NeumorphismShellExpandableItem(item: NeumorphismGroupExpandable) {
    val interactionSource = remember { MutableInteractionSource() }
    Column(modifier = item.modifier.fillMaxWidth()) {
        NeumorphismControlRenderer.ListItem(
            headlineContent = item.headlineContent,
            supportingContent = item.supportingContent,
            leadingContent = item.leadingContent,
            trailingContent = item.trailingContent,
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    stateDescription = if (item.expanded) MonolithStateExpanded else MonolithStateCollapsed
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
            enter = fadeIn(mioTween(MonolithExpandMotionMs)) + expandVertically(mioTween(MonolithExpandMotionMs)),
            exit = fadeOut(mioTween(MonolithExpandMotionMs)) + shrinkVertically(mioTween(MonolithExpandMotionMs)),
        ) {
            Box(modifier = Modifier.fillMaxWidth()) { item.expandedContent() }
        }
    }
}
