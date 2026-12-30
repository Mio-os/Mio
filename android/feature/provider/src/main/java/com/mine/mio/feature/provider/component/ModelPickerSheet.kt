package com.mine.mio.feature.provider.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import com.mine.mio.core.designsystem.R as DesignR
import com.mine.mio.core.designsystem.component.CenteredLoadingIndicator
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.LoadableContent
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.MioTonalButton
import com.mine.mio.core.designsystem.component.ModelCard
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.feature.provider.R

// 行卡连点窗口：同一行在此窗口内的第二击并入上一次意图（系统双击超时 300ms）。
private const val ModelPickerRepeatGuardMs = 300L
private const val NanosPerMilli = 1_000_000L


// 「自动获取模型」挑选器：搜索框 + 全选行 + 可选模型行卡列表；点行即切换挂载，弹层不关闭。
@Composable
fun ModelPickerSheet(
    available: List<ModelInfo>,
    selectedIds: Set<String>,
    onToggle: (ModelInfo, Boolean) -> Unit,
    onDismiss: () -> Unit,
    loading: Boolean = false,
    error: String? = null,
    onRetry: () -> Unit = {},
) {
    var query by rememberSaveable { mutableStateOf("") }
    // available 未持久化（id=""），勾选态一律走 wire 名
    val allSelected = available.isNotEmpty() && available.all { it.wireId in selectedIds }
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )

    MioModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.95f)
                .navigationBarsPadding()
                .padding(horizontal = Dimens.pageSideInset),
        ) {
            Text(
                text = stringResource(R.string.model_picker_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(bottom = Dimens.spacingL),
            )
            ModelPickerSearchField(query = query, onQueryChange = { query = it })
            ModelPickerSelectAllRow(
                allSelected = allSelected,
                enabled = available.isNotEmpty(),
                onToggleAll = {
                    available.forEach { onToggle(it, !allSelected) }
                },
            )
            ModelPickerList(
                loading = loading,
                error = error,
                available = available,
                query = query,
                selectedIds = selectedIds,
                onToggle = onToggle,
                onRetry = onRetry,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            )
        }
    }
}

// 搜索框。
@Composable
private fun ModelPickerSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
) {
    // 无 label 只有 placeholder
    EditorTextField(
        label = null,
        value = query,
        onValueChange = onQueryChange,
        placeholder = stringResource(R.string.model_picker_search_hint),
    )
}

// 全选/取消全选行：作用于全量 available（非过滤结果）。
@Composable
private fun ModelPickerSelectAllRow(
    allSelected: Boolean,
    enabled: Boolean,
    onToggleAll: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        MioTextButton(
            onClick = onToggleAll,
            enabled = enabled,
        ) {
            Text(
                stringResource(
                    if (allSelected) R.string.model_picker_deselect_all else R.string.model_picker_select_all,
                ),
            )
        }
    }
}

// 结果区：加载转圈；失败展示可读错误 + 重试按钮（绝不伪装为「暂无」）；否则按查询词过滤后的模型行卡列表。
@Composable
private fun ModelPickerList(
    loading: Boolean,
    error: String?,
    available: List<ModelInfo>,
    query: String,
    selectedIds: Set<String>,
    onToggle: (ModelInfo, Boolean) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val keyedFiltered = remember(available, query) {
        val q = query.trim()
        val raw = if (q.isEmpty()) {
            available
        } else {
            available.filter {
                it.name.contains(q, ignoreCase = true) || it.wireId.contains(q, ignoreCase = true)
            }
        }
        val seen = HashMap<String, Int>(raw.size)
        raw.map { model ->
            val count = (seen[model.wireId] ?: 0) + 1
            seen[model.wireId] = count
            (if (count == 1) model.wireId else "${model.wireId}#$count") to model
        }
    }
    // 最近一次被接受的点击：同一行在窗口内的第二击并入上一次意图
    var lastAccepted by remember { mutableStateOf<Pair<String, Long>?>(null) }
    LoadableContent(
        loaded = !loading || available.isNotEmpty(),
        modifier = modifier,
        placeholder = { CenteredLoadingIndicator(modifier = modifier) },
    ) {
        when {
            error != null && available.isEmpty() -> {
                ModelPickerErrorState(
                    message = error,
                    onRetry = onRetry,
                    modifier = modifier,
                )
            }
            keyedFiltered.isEmpty() -> {
                EmptyStateHint(
                    text = stringResource(DesignR.string.common_empty),
                    modifier = modifier,
                )
            }
            else -> {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioShapes.groupItemSpacing),
                    contentPadding = PaddingValues(bottom = Dimens.spacingL),
                    modifier = modifier,
                ) {
                    itemsIndexed(keyedFiltered, key = { _, pair -> pair.first }, contentType = { _, _ -> "model" }) { index, (_, model) ->
                        val added = model.wireId in selectedIds
                        ModelCard(
                            model = model,
                            isFirst = index == 0,
                            isLast = index == keyedFiltered.lastIndex,
                            trailing = { ModelPickerActionIcon(added = added) },
                            onClick = {
                                val nowNanos = System.nanoTime()
                                val last = lastAccepted
                                val isRepeat = last != null && last.first == model.wireId &&
                                    nowNanos - last.second < ModelPickerRepeatGuardMs * NanosPerMilli
                                if (!isRepeat) {
                                    lastAccepted = model.wireId to nowNanos
                                    // 目标态在点击时刻取定，重复意图收敛到同一末态
                                    onToggle(model, !added)
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

// 远端模型拉取失败态：展示错误文案与重试入口，绝不伪装成空列表「暂无」。
@Composable
private fun ModelPickerErrorState(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.padding(horizontal = Dimens.spacingL),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.textColors.danger,
                textAlign = TextAlign.Center,
            )
            MioTonalButton(onClick = onRetry) {
                Text(text = stringResource(R.string.model_picker_retry))
            }
        }
    }
}

// 行尾状态图标：未添加显示 +，已添加显示 ✓（点击整行或图标即可切换）。
@Composable
private fun ModelPickerActionIcon(added: Boolean) {
    Icon(
        imageVector = LocalMioIconPack.current.resolve(if (added) MioIconKey.Check else MioIconKey.Add),
        contentDescription = stringResource(if (added) R.string.model_picker_added else R.string.model_picker_add),
        tint = if (added) MaterialTheme.styleColors.colorScheme.primary else MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(Dimens.iconMedium),
    )
}
