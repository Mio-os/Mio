package com.mine.mio.core.designsystem.theme.style.packs.debug.eink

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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevEinkControlRenderer
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors

private val EinkGroupTitleStart = 4.dp
private val EinkGroupTitleVertical = 8.dp
private const val EinkStateExpanded = "已展开"
private const val EinkStateCollapsed = "已收起"

private data class DevEinkGroupItem(
    val onClick: (() -> Unit)?,
    val onLongClick: (() -> Unit)?,
    val modifier: Modifier,
    val headlineContent: @Composable () -> Unit,
    val supportingContent: (@Composable () -> Unit)?,
    val leadingContent: (@Composable () -> Unit)?,
    val trailingContent: (@Composable () -> Unit)?,
)

private data class DevEinkGroupExpandable(
    val expanded: Boolean,
    val onExpandedChange: (Boolean) -> Unit,
    val modifier: Modifier,
    val headlineContent: @Composable () -> Unit,
    val supportingContent: (@Composable () -> Unit)?,
    val leadingContent: (@Composable () -> Unit)?,
    val trailingContent: (@Composable () -> Unit)?,
    val expandedContent: @Composable () -> Unit,
)

private sealed interface DevEinkGroupEntry {
    data class Row(val item: DevEinkGroupItem) : DevEinkGroupEntry
    data class Header(val content: @Composable () -> Unit) : DevEinkGroupEntry
    data class Expandable(val item: DevEinkGroupExpandable) : DevEinkGroupEntry
}

private class DevEinkCardGroupScopeImpl : CardGroupScope {
    val entries = mutableListOf<DevEinkGroupEntry>()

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
            DevEinkGroupEntry.Row(
                DevEinkGroupItem(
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
        entries.add(DevEinkGroupEntry.Header(content))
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
            DevEinkGroupEntry.Expandable(
                DevEinkGroupExpandable(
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
 * 电子墨水独立 0dp 扁平发丝线整壳分组容器：严格 `RectangleShape`、1dp 墨线边框、零阴影零动画（零默认回落）。
 */
@Composable
internal fun DevEinkCardGroupImpl(
    modifier: Modifier,
    title: (@Composable () -> Unit)?,
    titleAction: (@Composable () -> Unit)?,
    @Suppress("UNUSED_PARAMETER") outerCorner: Dp?,
    content: CardGroupScope.() -> Unit,
) {
    val scope = DevEinkCardGroupScopeImpl().apply(content)
    Column(modifier = modifier) {
        if (title != null || titleAction != null) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.styleColors.colorScheme.onSurface) {
                ProvideTextStyle(MaterialTheme.typography.titleSmall) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = EinkGroupTitleStart,
                                top = EinkGroupTitleVertical,
                                bottom = EinkGroupTitleVertical,
                            ),
                    ) {
                        Box(modifier = Modifier.weight(1f)) { title?.invoke() }
                        titleAction?.invoke()
                    }
                }
            }
        }
        if (scope.entries.isEmpty()) return@Column

        val shellStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Card, hazeState = null)
        val segments = mutableListOf<Pair<(@Composable () -> Unit)?, List<DevEinkGroupEntry>>>()
        var currentHeader: (@Composable () -> Unit)? = null
        var currentRows = mutableListOf<DevEinkGroupEntry>()
        for (entry in scope.entries) {
            if (entry is DevEinkGroupEntry.Header) {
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
                                    start = EinkGroupTitleStart,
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
                Box(modifier = Modifier.fillMaxWidth().surface(shellStyle, RectangleShape, hazeState = null)) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        rows.forEachIndexed { rowIdx, rowEntry ->
                            when (rowEntry) {
                                is DevEinkGroupEntry.Row -> DevEinkShellListItem(rowEntry.item)
                                is DevEinkGroupEntry.Expandable -> DevEinkShellExpandableItem(rowEntry.item)
                                is DevEinkGroupEntry.Header -> Unit
                            }
                            if (rowIdx != rows.lastIndex) {
                                DevEinkControlRenderer.Divider()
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
private fun DevEinkShellListItem(item: DevEinkGroupItem) {
    val interactionSource = remember { MutableInteractionSource() }
    DevEinkControlRenderer.ListItem(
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
                        indication = null,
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
private fun DevEinkShellExpandableItem(item: DevEinkGroupExpandable) {
    val interactionSource = remember { MutableInteractionSource() }
    Column(modifier = item.modifier.fillMaxWidth()) {
        DevEinkControlRenderer.ListItem(
            headlineContent = item.headlineContent,
            supportingContent = item.supportingContent,
            leadingContent = item.leadingContent,
            trailingContent = item.trailingContent,
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    stateDescription = if (item.expanded) EinkStateExpanded else EinkStateCollapsed
                    if (item.expanded) {
                        collapse { item.onExpandedChange(false); true }
                    } else {
                        expand { item.onExpandedChange(true); true }
                    }
                }
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = { item.onExpandedChange(!item.expanded) },
                ),
        )
        if (item.expanded) {
            Box(modifier = Modifier.fillMaxWidth()) { item.expandedContent() }
        }
    }
}
