package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.background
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.ModelInfo

/**
 * 模型选择弹层的**分区件**（自 [ModelSelectSheet.kt] 拆出——加「长按取消选择」后该文件 313 行，
 * 本就破了「单 .kt 300 行」硬闸；拆法与该页那次拆包同例：主件只留布局骨架与状态，分区件下沉）。
 *
 * 内容：分组列表 DSL（[modelGroups]）+ 顶部搜索框（[ModelSelectSearchBar]）+ 空结果提示（[ModelSelectNoMatch]）
 * + 组头（[ModelSelectProviderHeader]）+ 底部提供商展栏（[ModelSelectProviderRail]）+ 本文件私有尺寸。
 */

// 模型选择弹层私有尺寸（集中声明，见 design/claude/ui-rules.md §3.7）
private val ModelSelectHeaderBrandSize = 20.dp
private val ModelSelectSearchIconSize = 20.dp
private val ModelSelectRailIconSize = 16.dp

/**
 * 分组列表项：每组 = 一个组头 + 该组模型行卡（LazyListScope 私有扩展 → 跨文件故 internal）。
 * [grouped] 的键 = **providerId**；组头显示名 = 组内首个模型的 join 名（同组恒同值）。
 *
 * [onDeselect] 非空时，**仅当前选中那张卡**挂长按（长按 = 取消选择，先例 = 助手设定页背景图行长按移除）：
 * 没选中就没有可取消的东西，故非选中卡不挂动作（`ModelCard` 的 `onLongClick == null` ⇒ 长按无响应）。
 */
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

/** 顶部搜索框：胶囊形状，无边框，leading 放大镜 / 非空时 trailing 清除（叉号）。 */
@Composable
internal fun ModelSelectSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.pageSideInset, vertical = Dimens.spacingS),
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

/** 无匹配模型提示（搜索空结果）。 */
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
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 提供商组头：品牌 logo + 提供商名。 */
@Composable
internal fun ModelSelectProviderHeader(providerName: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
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
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 底部提供商横向展栏：胶囊 chips 与模型列表双向联动（点击滚动列表 / 列表滚动跟随），对齐 MR ModelList 底部 LazyRow。
 * [providers] = 分组键（providerId）；chip 文案 / 品牌 logo = [names] 的 join 显示名（重名 = 两枚同名 chip，各滚各的组）。 */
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