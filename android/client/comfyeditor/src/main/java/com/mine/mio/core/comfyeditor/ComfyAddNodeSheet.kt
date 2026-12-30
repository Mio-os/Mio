package com.mine.mio.core.comfyeditor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.MioChip
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.colorSwatchSurface
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import kotlinx.serialization.json.JsonObject

private val CatalogCardCorner = 12.dp
private val CatalogListMaxHeight = 420.dp
private val CatalogDotSize = 7.dp
private val CatalogDotSpacing = 4.dp

@Composable
internal fun ComfyAddNodeSheet(
    definitions: JsonObject,
    onAdd: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val allItems = remember(definitions) { ComfyCatalogMeta.catalogItems(definitions) }
    val hasInstanceNodes = remember(allItems) { allItems.any { it.category == ComfyNodeCategory.INSTANCE } }
    val categories = remember(hasInstanceNodes) {
        ComfyNodeCategory.entries.filter { hasInstanceNodes || it != ComfyNodeCategory.INSTANCE }
    }
    var selectedCategory by remember { mutableStateOf(ComfyNodeCategory.ALL) }
    var query by remember { mutableStateOf("") }
    val shown = remember(allItems, selectedCategory, query) {
        val q = query.trim()
        allItems.filter { item ->
            val categoryMatch = selectedCategory == ComfyNodeCategory.ALL || item.category == selectedCategory
            val queryMatch = q.isEmpty() ||
                item.title.contains(q, ignoreCase = true) ||
                item.type.contains(q, ignoreCase = true)
            categoryMatch && queryMatch
        }
    }

    MioModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.pageSideInset)
                .padding(bottom = Dimens.pageBottomInset),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            Text(
                text = "添加节点",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            EditorTextField(
                label = null,
                value = query,
                onValueChange = { query = it },
                placeholder = "搜索节点中文名或类型",
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
            ) {
                for (category in categories) {
                    MioChip(
                        selected = selectedCategory == category,
                        onClick = { selectedCategory = category },
                        label = { Text(category.label) },
                    )
                }
            }
            if (shown.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(vertical = Dimens.spacingL), contentAlignment = Alignment.Center) {
                    EmptyStateHint(text = "暂无")
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = CatalogListMaxHeight),
                    contentPadding = PaddingValues(vertical = Dimens.spacingXs),
                    verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                ) {
                    items(shown, key = { it.type }) { item ->
                        AddNodeCard(item = item, onClick = { onAdd(item.type) })
                    }
                }
            }
        }
    }
}

@Composable
private fun AddNodeCard(item: ComfyCatalogItem, onClick: () -> Unit) {
    val colors = MaterialTheme.styleColors.colorScheme
    val ext = MaterialTheme.extendColors
    val shape = MaterialTheme.mioShapes.shapeFor(CatalogCardCorner)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card), shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = MaterialTheme.mioSpacing.m, vertical = MaterialTheme.mioSpacing.compact),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xxs)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = item.type,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = MaterialTheme.mioCodeFontFamily,
                    color = MaterialTheme.textColors.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            PortTypeSummaryDots(
                inputTypes = item.inputTypes,
                outputTypes = item.outputTypes,
                colorOf = { socketColor(it, ext) },
            )
        }
    }
}

@Composable
private fun PortTypeSummaryDots(
    inputTypes: List<String>,
    outputTypes: List<String>,
    colorOf: (String) -> androidx.compose.ui.graphics.Color,
) {
    if (inputTypes.isEmpty() && outputTypes.isEmpty()) return
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CatalogDotSpacing),
    ) {
        inputTypes.take(4).forEach { type ->
            Box(
                Modifier
                    .size(CatalogDotSize)
                    .surface(colorSwatchSurface(colorOf(type)), CircleShape), // geometric-primitive: ComfyUI node input port type dot
            )
        }
        if (inputTypes.isNotEmpty() && outputTypes.isNotEmpty()) {
            Text("→", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.textColors.tertiary)
        }
        outputTypes.take(3).forEach { type ->
            Box(
                Modifier
                    .size(CatalogDotSize)
                    .surface(colorSwatchSurface(colorOf(type)), CircleShape), // geometric-primitive: ComfyUI node output port type dot
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AddNodeCardPreview() {
    MioTheme {
        Column(Modifier.padding(Dimens.pageSideInset), verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            AddNodeCard(
                item = ComfyCatalogItem(
                    type = "KSampler",
                    title = "K采样器",
                    category = ComfyNodeCategory.SAMPLING,
                    inputTypes = listOf("MODEL", "CONDITIONING", "CONDITIONING", "LATENT"),
                    outputTypes = listOf("LATENT"),
                ),
                onClick = {},
            )
        }
    }
}
