package com.mine.mio.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CompactTextField
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.StyleShapeTokens
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.feature.tools.McpHeaderEntry
import com.mine.mio.feature.tools.R

private val HeaderDeleteButtonSize = 32.dp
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
                color = MaterialTheme.styleColors.colorScheme.primary,
            )
            MioTextButton(onClick = onAddHeader) {
                Text(stringResource(R.string.tools_mcp_header_add))
            }
        }
        if (headers.isEmpty()) {
            EmptyHeadersCard()
        } else {
            val shapes = MaterialTheme.mioShapes
            Column(verticalArrangement = Arrangement.spacedBy(shapes.groupItemSpacing)) {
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
    val shapes = MaterialTheme.mioShapes
    val shape = shapes.shapeFor(shapes.groupOuterCorner)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null), shape),
    ) {
        EmptyStateHint(
            text = stringResource(R.string.tools_mcp_headers_empty),
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .padding(vertical = HeaderEmptyPaddingV),
        )
    }
}

@Composable
private fun HeaderEntryRow(
    entry: McpHeaderEntry,
    shape: Shape,
    onKeyChange: (String) -> Unit,
    onValueChange: (String) -> Unit,
    onRemove: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null), shape),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .padding(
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
            MioIconButton(onClick = onRemove, modifier = Modifier.size(HeaderDeleteButtonSize)) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Close),
                    contentDescription = stringResource(R.string.tools_mcp_header_delete),
                    modifier = Modifier.size(HeaderDeleteIconSize),
                    tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun headerRowShape(shapes: StyleShapeTokens, index: Int, count: Int): Shape {
    val outer = shapes.groupOuterCorner
    val inner = shapes.groupInnerCorner
    return when {
        count <= 1 -> shapes.shapeFor(outer)
        index == 0 -> shapes.shapeFor(topStart = outer, topEnd = outer, bottomEnd = inner, bottomStart = inner)
        index == count - 1 -> shapes.shapeFor(topStart = inner, topEnd = inner, bottomEnd = outer, bottomStart = outer)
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
