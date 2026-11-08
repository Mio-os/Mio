package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.ModelInfo

// 模型选择弹层的分区件（自主件拆出）：分组列表 DSL + 搜索框 + 空结果提示 + 组头 + 底部展栏

// 模型选择弹层私有尺寸（集中声明）
private val ModelSelectHeaderBrandSize = 20.dp
private val ModelSelectSearchIconSize = 20.dp
private val ModelSelectRailIconSize = 16.dp

// 分组列表项：每组 = 一个组头 + 该组模型行卡；分组键 = providerId。
// onDeselect 非空时仅当前选中卡挂长按（取消选择）
internal fun LazyListScope.modelGroups(
    grouped: Map<String, List<ModelInfo>>,
    currentModelId: String,
    onSelect: (String) -> Unit,
    onDeselect: (() -> Unit)?,
) {
    grouped.forEach { (providerId, providerModels) ->
        item(key = "header_$providerId") {
            ModelSelectProviderHeader(providerName = providerModels.first().providerName)
        }
        items(providerModels, key = { it.id }) { model ->
            val isCurrent = model.id == currentModelId
            ModelCard(
                model = model,
                selected = isCurrent,
                onClick = { onSelect(model.id) },
                onLongClick = if (isCurrent) onDeselect else null,
            )
        }
    }
}

// 顶部搜索框：胶囊形状，无边框，leading 放大镜 / 非空时 trailing 清除
@Composable
internal fun ModelSelectSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
) {
    // 底盒填充归 surface 收口（surfaceContainerHigh 纯色槽）
    Surface(
        shape = CircleShape,
        color = Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.pageSideInset, vertical = Dimens.spacingS)
            .surface(solidStyle(SchemeColorSlot.SurfaceContainerHigh), CircleShape),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            shape = CircleShape,
            placeholder = {
                Text(
                    text = stringResource(R.string.model_picker_search_hint),
                    style = MaterialTheme.typography.bodyLarge,
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = AppIcons.Search,
                    contentDescription = null,
                    modifier = Modifier.size(ModelSelectSearchIconSize),
                )
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    Icon(
                        imageVector = AppIcons.Close,
                        contentDescription = null,
                        modifier = Modifier
                            .size(ModelSelectSearchIconSize)
                            .clip(CircleShape)
                            .clickable { onQueryChange("") },
                    )
                }
            },
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Color.Transparent,
                unfocusedBorderColor = Color.Transparent,
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

// 无匹配模型提示（搜索空结果）
@Composable
internal fun ModelSelectNoMatch() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(vertical = Dimens.spacingXl),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.model_select_no_match),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.textColors.secondary,
        )
    }
}

// 提供商组头：品牌 logo + 提供商名
@Composable
internal fun ModelSelectProviderHeader(providerName: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        modifier = Modifier
            .fillMaxWidth()
            .surface(solidStyle(SchemeColorSlot.SurfaceContainerLow), RectangleShape)
            .padding(
                top = Dimens.spacingM,
                bottom = Dimens.spacingXs,
            ),
    ) {
        EntityIcon(
            name = providerName,
            type = BrandIconType.Provider,
            style = EntityIconStyle(
                size = ModelSelectHeaderBrandSize,
                contentSize = ModelSelectHeaderBrandSize,
            ),
        )
        Text(
            text = providerName,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.textColors.secondary,
        )
    }
}

// 底部提供商横向展栏：胶囊 chips 与模型列表双向联动（点击滚动列表 / 列表滚动跟随）；
// providers = 分组键（providerId），chip 文案 = names 的 join 显示名
@OptIn(FlowPreview::class)
@Composable
internal fun ModelSelectProviderRail(
    providers: List<String>,
    names: Map<String, String>,
    positions: Map<String, Int>,
    listState: LazyListState,
) {
    val badgeListState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    // 列表滚动 → 展栏跟随：当前可见分组对应的 chip 滚进视野（防抖 100ms）
    LaunchedEffect(listState, providers, positions) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .debounce(100)
            .collect { index ->
                val current = positions.entries.filter { it.value <= index }.maxByOrNull { it.value }?.key
                val idx = providers.indexOfFirst { it == current }
                if (idx >= 0) {
                    badgeListState.animateScrollToItem(idx)
                } else {
                    badgeListState.requestScrollToItem(0)
                }
            }
    }

    LazyRow(
        state = badgeListState,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        contentPadding = PaddingValues(horizontal = Dimens.pageSideInset),
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(bottom = Dimens.spacingM),
    ) {
        items(providers, key = { it }) { providerId ->
            val displayName = names[providerId].orEmpty()
            AssistChip(
                onClick = { scope.launch { listState.animateScrollToItem(positions[providerId] ?: 0) } },
                label = { Text(displayName) },
                leadingIcon = {
                    EntityIcon(
                        name = displayName,
                        type = BrandIconType.Provider,
                        style = EntityIconStyle(
                            size = ModelSelectRailIconSize,
                            contentSize = ModelSelectRailIconSize,
                        ),
                    )
                },
            )
        }
    }
}