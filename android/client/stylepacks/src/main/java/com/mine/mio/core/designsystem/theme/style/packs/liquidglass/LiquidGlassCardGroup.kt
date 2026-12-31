package com.mine.mio.core.designsystem.theme.style.packs.liquidglass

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

private val LiquidGlassCardGroupTitleStart = 12.dp
private val LiquidGlassCardGroupTitleVertical = 8.dp
private val LiquidGlassHairlineDividerHeight = 0.5.dp
private const val LiquidGlassCardExpandMotionMillis = 200

private data class LiquidGlassCardItem(
    val onClick: (() -> Unit)?,
    val onLongClick: (() -> Unit)?,
    val modifier: Modifier,
    val headlineContent: @Composable () -> Unit,
    val supportingContent: (@Composable () -> Unit)?,
    val leadingContent: (@Composable () -> Unit)?,
    val trailingContent: (@Composable () -> Unit)?,
)

private data class LiquidGlassCardExpandableItem(
    val expanded: Boolean,
    val onExpandedChange: (Boolean) -> Unit,
    val modifier: Modifier,
    val headlineContent: @Composable () -> Unit,
    val supportingContent: (@Composable () -> Unit)?,
    val leadingContent: (@Composable () -> Unit)?,
    val trailingContent: (@Composable () -> Unit)?,
    val expandedContent: @Composable () -> Unit,
)

private sealed interface LiquidGlassCardEntry {
    data class Row(val item: LiquidGlassCardItem) : LiquidGlassCardEntry
    data class Header(val content: @Composable () -> Unit) : LiquidGlassCardEntry
    data class Expandable(val item: LiquidGlassCardExpandableItem) : LiquidGlassCardEntry
}

private class LiquidGlassCardGroupScopeImpl : CardGroupScope {
    val entries = mutableListOf<LiquidGlassCardEntry>()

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
            LiquidGlassCardEntry.Row(
                LiquidGlassCardItem(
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
        entries.add(LiquidGlassCardEntry.Header(content))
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
            LiquidGlassCardEntry.Expandable(
                LiquidGlassCardExpandableItem(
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
 * 液态玻璃整壳超椭圆卡片组（单壳 `SurfaceSlot.Card` + 0.5dp 发丝内缩分隔线）：
 * 完全自持 `CardGroupScope` 渲染，零默认回落。
 */
@Composable
internal fun LiquidGlassCardGroupImpl(
    modifier: Modifier,
    title: (@Composable () -> Unit)?,
    titleAction: (@Composable () -> Unit)?,
    outerCorner: Dp?,
    content: CardGroupScope.() -> Unit,
) {
    val scope = LiquidGlassCardGroupScopeImpl().apply(content)
    Column(modifier = modifier) {
        if (title != null || titleAction != null) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.styleColors.colorScheme.primary) {
                ProvideTextStyle(MaterialTheme.typography.titleSmall) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = LiquidGlassCardGroupTitleStart,
                                top = LiquidGlassCardGroupTitleVertical,
                                bottom = LiquidGlassCardGroupTitleVertical,
                            ),
                    ) {
                        Box(modifier = Modifier.weight(1f)) { title?.invoke() }
                        titleAction?.invoke()
                    }
                }
            }
        }
        LiquidGlassUnifiedShellBody(
            entries = scope.entries,
            outerCorner = outerCorner,
        )
    }
}

@Composable
private fun LiquidGlassUnifiedShellBody(
    entries: List<LiquidGlassCardEntry>,
    outerCorner: Dp?,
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

    val segments = mutableListOf<Pair<(@Composable () -> Unit)?, List<LiquidGlassCardEntry>>>()
    var currentHeader: (@Composable () -> Unit)? = null
    var currentRows = mutableListOf<LiquidGlassCardEntry>()
    for (entry in entries) {
        if (entry is LiquidGlassCardEntry.Header) {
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
                                start = LiquidGlassCardGroupTitleStart,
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
                            is LiquidGlassCardEntry.Row -> LiquidGlassShellListItem(rowEntry.item)
                            is LiquidGlassCardEntry.Expandable -> LiquidGlassShellExpandableItem(rowEntry.item)
                            is LiquidGlassCardEntry.Header -> Unit
                        }
                        if (rowIdx != rows.lastIndex) LiquidGlassHairlineInsetDivider()
                    }
                }
            }
            if (segIdx != segments.lastIndex) {
                Spacer(modifier = Modifier.height(MaterialTheme.mioSpacing.m))
            }
        }
    }
}

@Composable
internal fun LiquidGlassHairlineInsetDivider() {
    val hairlineColor = LocalSurfaceEngine.current.dividerColor()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = MaterialTheme.mioSpacing.l)
            .height(LiquidGlassHairlineDividerHeight)
            .drawBehind { drawRect(hairlineColor) },
    )
}

@Composable
private fun LiquidGlassShellListItem(item: LiquidGlassCardItem) {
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
private fun LiquidGlassShellExpandableItem(item: LiquidGlassCardExpandableItem) {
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
            enter = fadeIn(mioTween(LiquidGlassCardExpandMotionMillis)) + expandVertically(mioTween(LiquidGlassCardExpandMotionMillis)),
            exit = fadeOut(mioTween(LiquidGlassCardExpandMotionMillis)) + shrinkVertically(mioTween(LiquidGlassCardExpandMotionMillis)),
        ) {
            Box(modifier = Modifier.fillMaxWidth()) { item.expandedContent() }
        }
    }
}
