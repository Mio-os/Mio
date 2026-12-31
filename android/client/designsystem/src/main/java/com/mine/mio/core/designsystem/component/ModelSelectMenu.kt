package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.mioIcons
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ModelInfo
import dev.chrisbanes.haze.HazeState

private const val LazyListThreshold = 20

private sealed interface ModelMenuItem {
    val key: String

    data class Header(
        val providerId: String,
        val providerName: String,
        val isFirst: Boolean,
    ) : ModelMenuItem {
        override val key: String get() = "header:$providerId"
    }

    data class Row(
        val model: ModelInfo,
        override val key: String,
    ) : ModelMenuItem
}

// 模型选择锚定菜单（B 类纯业务模板）：所有弹窗宿主、视口宽收敛、外阴影与 Surface 底盘均托管至
// A 类槽位 `AnchoredMenuPanel`，本件仅负责按提供商分组、大列表切 LazyColumn 与点选/长按解绑语义。
@Composable
fun ModelSelectMenu(
    models: List<ModelInfo>,
    currentModelId: String,
    onSelect: (String) -> Unit,
    onDismissRequest: () -> Unit,
    expanded: Boolean = true,
    onDeselect: (() -> Unit)? = null,
    hazeState: HazeState? = null,
) {
    val menuItems = remember(models) {
        buildList {
            val seenKeys = HashSet<String>(models.size)
            var rowIndex = 0
            models.groupBy { it.providerId }.entries.forEachIndexed { groupIndex, entry ->
                val groupModels = entry.value
                add(
                    ModelMenuItem.Header(
                        providerId = entry.key,
                        providerName = groupModels.first().providerName,
                        isFirst = groupIndex == 0,
                    ),
                )
                groupModels.forEach { model ->
                    val baseKey = if (model.id.isNotBlank()) {
                        "model:${model.id}"
                    } else {
                        "model:${model.providerId}:${model.wireId}"
                    }
                    val uniqueKey = if (seenKeys.add(baseKey)) baseKey else "$baseKey#$rowIndex"
                    rowIndex++
                    add(ModelMenuItem.Row(model = model, key = uniqueKey))
                }
            }
        }
    }
    val useLazyList = menuItems.size > LazyListThreshold

    AnchoredMenuPanel(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        hazeState = hazeState,
        fixedHeight = useLazyList,
    ) {
        if (useLazyList) {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(
                    items = menuItems,
                    key = { it.key },
                    contentType = { item ->
                        when (item) {
                            is ModelMenuItem.Header -> "header"
                            is ModelMenuItem.Row -> "row"
                        }
                    },
                ) { item ->
                    ModelMenuItemContent(
                        item = item,
                        currentModelId = currentModelId,
                        onSelect = onSelect,
                        onDeselect = onDeselect,
                    )
                }
            }
        } else if (menuItems.isEmpty()) {
            EmptyStateHint(
                text = stringResource(R.string.common_empty),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = MaterialTheme.mioSpacing.l),
                scrollable = false,
            )
        } else {
            menuItems.forEach { item ->
                ModelMenuItemContent(
                    item = item,
                    currentModelId = currentModelId,
                    onSelect = onSelect,
                    onDeselect = onDeselect,
                )
            }
        }
    }
}

@Composable
private fun ModelMenuItemContent(
    item: ModelMenuItem,
    currentModelId: String,
    onSelect: (String) -> Unit,
    onDeselect: (() -> Unit)?,
) {
    when (item) {
        is ModelMenuItem.Header -> ProviderSectionHeader(
            providerName = item.providerName,
            isFirst = item.isFirst,
        )
        is ModelMenuItem.Row -> {
            val model = item.model
            ModelMenuRow(
                model = model,
                selected = model.id == currentModelId,
                onClick = { onSelect(model.id) },
                onLongClick = if (model.id == currentModelId) onDeselect else null,
            )
        }
    }
}

@Composable
private fun ProviderSectionHeader(providerName: String, isFirst: Boolean) {
    val spacing = MaterialTheme.mioSpacing
    val iconSize = MaterialTheme.mioIcons.sm
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = spacing.m,
                end = spacing.m,
                top = if (isFirst) spacing.s else spacing.m,
                bottom = spacing.xs,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EntityIcon(
            name = providerName,
            type = BrandIconType.Provider,
            style = EntityIconStyle(size = iconSize, contentSize = iconSize),
        )
        Spacer(Modifier.width(spacing.s))
        Text(
            text = providerName,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.textColors.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ModelMenuRow(
    model: ModelInfo,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    val spacing = MaterialTheme.mioSpacing
    val rowModifier = Modifier
        .fillMaxWidth()
        .then(
            if (onLongClick != null) {
                Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
            } else {
                Modifier.clickable(onClick = onClick)
            },
        )
        .padding(
            start = spacing.xxl,
            end = spacing.m,
            top = spacing.sm,
            bottom = spacing.sm,
        )
    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EntityIcon(name = model.wireId, type = BrandIconType.Model)
        Spacer(Modifier.width(spacing.m))
        ScrollableSingleLineText(
            text = model.name,
            style = MaterialTheme.typography.bodyLarge,
            color = if (selected) MaterialTheme.textColors.link else MaterialTheme.textColors.primary,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.Check),
                contentDescription = stringResource(R.string.model_select_current),
                tint = MaterialTheme.styleColors.colorScheme.primary,
                modifier = Modifier.size(MaterialTheme.mioIcons.sm),
            )
        }
    }
}
