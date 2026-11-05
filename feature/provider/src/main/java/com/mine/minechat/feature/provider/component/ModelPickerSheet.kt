package com.mine.minechat.feature.provider.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.ModelCard
import com.mine.minechat.core.designsystem.component.editorFieldColors
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.feature.provider.R

// 模型挑选列表行距
private val ModelPickerListSpacing = 8.dp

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
) {
    var query by rememberSaveable { mutableStateOf("") }
    // available 未持久化（id=""），勾选态一律走 wire 名
    val allSelected = available.isNotEmpty() && available.all { it.wireId in selectedIds }
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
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
                onToggleAll = {
                    available.forEach { onToggle(it, !allSelected) }
                },
            )
            ModelPickerList(
                loading = loading,
                available = available,
                query = query,
                selectedIds = selectedIds,
                onToggle = onToggle,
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
    // 无 label 只有 placeholder，保留裸框、穿公共皮肤
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(stringResource(R.string.model_picker_search_hint)) },
        singleLine = true,
        shape = RoundedCornerShape(Dimens.editorFieldCorner),
        colors = editorFieldColors(),
    )
}

// 全选/取消全选行：作用于全量 available（非过滤结果）。
@Composable
private fun ModelPickerSelectAllRow(
    allSelected: Boolean,
    onToggleAll: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        TextButton(onClick = onToggleAll) {
            Text(
                stringResource(
                    if (allSelected) R.string.model_picker_deselect_all else R.string.model_picker_select_all,
                ),
            )
        }
    }
}

// 结果区：加载转圈，否则按查询词过滤后的模型行卡列表。
@Composable
private fun ModelPickerList(
    loading: Boolean,
    available: List<ModelInfo>,
    query: String,
    selectedIds: Set<String>,
    onToggle: (ModelInfo, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val filtered = remember(available, query) {
        val q = query.trim()
        if (q.isEmpty()) {
            available
        } else {
            available.filter {
                it.name.contains(q, ignoreCase = true) || it.wireId.contains(q, ignoreCase = true)
            }
        }
    }
    // 最近一次被接受的点击：同一行在窗口内的第二击并入上一次意图
    var lastAccepted by remember { mutableStateOf<Pair<String, Long>?>(null) }
    if (loading) {
        Box(
            modifier = modifier,
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }
    } else {
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(ModelPickerListSpacing),
            contentPadding = PaddingValues(bottom = Dimens.spacingL),
            modifier = modifier,
        ) {
            items(filtered, key = { it.wireId }) { model ->
                ModelCard(
                    model = model,
                    selected = model.wireId in selectedIds,
                    onClick = {
                        val nowNanos = System.nanoTime()
                        val last = lastAccepted
                        val isRepeat = last != null && last.first == model.wireId &&
                            nowNanos - last.second < ModelPickerRepeatGuardMs * NanosPerMilli
                        if (!isRepeat) {
                            lastAccepted = model.wireId to nowNanos
                            // 目标态在点击时刻取定，重复意图收敛到同一末态
                            onToggle(model, model.wireId !in selectedIds)
                        }
                    },
                )
            }
        }
    }
}
