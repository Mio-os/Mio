package com.mine.mio.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CompactTextField
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.feature.tools.McpHeaderEntry
import com.mine.mio.feature.tools.R
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot

private val HeaderDeleteButtonSize = Dimens.touchTargetMin
private val HeaderDeleteIconSize = 18.dp
private val HeaderEmptyPaddingV = 12.dp

// MCP 请求头键值分组：标题 + 添加按钮 + 紧凑键值对卡片行（对标 ModelThinkingLevels）。
@Composable
internal fun McpHeadersSection(
    headers: List<McpHeaderEntry>,
    onAddHeader: () -> Unit,
    onHeaderKeyChange: (Long, String) -> Unit,
    onHeaderValueChange: (Long, String) -> Unit,
    onRemoveHeader: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = Dimens.cardGroupTitleStart),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.tools_mcp_headers),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            TextButton(onClick = onAddHeader) {
                Text(stringResource(R.string.tools_mcp_header_add))
            }
        }
        if (headers.isEmpty()) {
            EmptyHeadersCard()
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioShapes.groupItemSpacing)) {
                val shapes = MaterialTheme.mioShapes
                headers.forEachIndexed { index, entry ->
                    key(entry.id) {
                        HeaderEntryRow(
                            entry = entry,
                            shape = headerRowShape(shapes, index, headers.size),
                            onKeyChange = { onHeaderKeyChange(entry.id, it) },
                            onValueChange = { onHeaderValueChange(entry.id, it) },
                            onRemove = { onRemoveHeader(entry.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyHeadersCard() {
    val shape = MaterialTheme.mioShapes.shapeFor(MaterialTheme.mioShapes.groupOuterCorner)
    Surface(
        shape = shape,
        color = Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null), shape),
    ) {
        EmptyStateHint(
            text = stringResource(R.string.tools_mcp_headers_empty),
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = HeaderEmptyPaddingV),
        )
    }
}

@Composable
private fun HeaderEntryRow(
    entry: McpHeaderEntry,
    shape: CornerBasedShape,
    onKeyChange: (String) -> Unit,
    onValueChange: (String) -> Unit,
    onRemove: () -> Unit,
) {
    Surface(
        shape = shape,
        color = Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null), shape),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            modifier = Modifier.padding(
                start = Dimens.spacingM,
                end = Dimens.spacingXs,
                top = Dimens.spacingS,
                bottom = Dimens.spacingS,
            ),
        ) {
            CompactTextField(
                value = entry.key,
                onValueChange = onKeyChange,
                placeholder = stringResource(R.string.tools_mcp_header_key_hint),
                modifier = Modifier.weight(1f),
            )
            CompactTextField(
                value = entry.value,
                onValueChange = onValueChange,
                placeholder = stringResource(R.string.tools_mcp_header_value_hint),
                monospace = true,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onRemove, modifier = Modifier.size(HeaderDeleteButtonSize)) {
                Icon(
                    imageVector = AppIcons.Close,
                    contentDescription = stringResource(R.string.tools_mcp_header_delete),
                    modifier = Modifier.size(HeaderDeleteIconSize),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun headerRowShape(
    shapes: com.mine.mio.core.designsystem.theme.style.MioStyleShapes,
    index: Int,
    count: Int,
): CornerBasedShape {
    val outer = shapes.groupOuterCorner
    val inner = shapes.groupInnerCorner
    return when {
        count <= 1 -> shapes.shapeFor(outer)
        index == 0 -> shapes.shapeFor(topStart = outer, topEnd = outer, bottomStart = inner, bottomEnd = inner)
        index == count - 1 -> shapes.shapeFor(topStart = inner, topEnd = inner, bottomStart = outer, bottomEnd = outer)
        else -> shapes.shapeFor(inner)
    }
}

@Preview(showBackground = true)
@Composable
private fun McpHeadersSectionPreview() {
    MioTheme {
        McpHeadersSection(
            headers = listOf(
                McpHeaderEntry(1L, "Authorization", "Bearer token"),
                McpHeaderEntry(2L, "X-Tenant", "demo"),
            ),
            onAddHeader = {},
            onHeaderKeyChange = { _, _ -> },
            onHeaderValueChange = { _, _ -> },
            onRemoveHeader = {},
            modifier = Modifier.padding(Dimens.spacingL),
        )
    }
}
