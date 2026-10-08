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

// 模型挑选列表行距（对齐「已添加模型」单列行卡）
private val ModelPickerListSpacing = 8.dp

// 行卡连点窗口（2026-10-08）：同一行在此窗口内的第二击并入上一次意图（取值 = 系统双击超时 300ms）。
// 语义 = 旧「双击手势层」想保的那条（快速连点只算一次挂载/卸载），但**只吞第二击**：
// 第一击在抬手帧就生效并给涟漪——旧实现延迟的恰恰是第一击（见 ShortDoubleTapGestureLayer KDoc 红线）。
private const val ModelPickerRepeatGuardMs = 300L
private const val NanosPerMilli = 1_000_000L


/**
 * 「自动获取模型」挑选器：标题 + 搜索框 + 全选/取消全选 + 单列可选模型行卡列表。
 * 点行卡即切换挂载（已选 = primaryContainer 高亮），弹层不关闭（对齐 MR 多选挂载）。
 * 获取失败静默（不展示报错，列表留空），重新进模型页会自动重拉。
 *
 * 2026-09-26 ④ A批拆包：本函数只留查询态 + 全选判定 + 弹层骨架，
 * 搜索框 / 全选行 / 结果列表（含过滤）各自内聚为私有子件。
 *
 * 交互（2026-10-08 用户报「点一下不立即勾选/上色」整改）：行卡单击**抬手即生效**并同帧出涟漪
 * （原先把行卡包在双击手势层里，单击被压满 200ms 窗口且零反馈）；同一行的快速连点由
 * [ModelPickerList] 的行内连点窗口并成一次意图，第一击不受影响。
 * 已知尾延迟（知情项）：高亮仍以库内真值为准 ⇒ 变色落在「写库 → 回读 → uiState 更新」之后
 * （几十毫秒级）；乐观勾选（点即变色、失败回滚）尚未做。
 */
@Composable
fun ModelPickerSheet(
    available: List<ModelInfo>,
    selectedIds: Set<String>,
    onToggle: (ModelInfo, Boolean) -> Unit,
    onDismiss: () -> Unit,
    loading: Boolean = false,
) {
    var query by rememberSaveable { mutableStateOf("") }
    // available 是未持久化形态（id=""），勾选态/唯一键一律走 wire 名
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

/** 搜索框（2026-09-26 ④ A批拆包自 ModelPickerSheet 内聚拆出）。 */
@Composable
private fun ModelPickerSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
) {
    // 搜索框无 label 只有 placeholder，EditorTextField 的 label 必填套不上——
    // 按 PresetParamFields 先例保留裸框、穿公共皮肤（editorFieldColors + 12dp 圆角）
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

/** 全选/取消全选行：右对齐文字按钮，作用于全量 available（非过滤结果）。 */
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

/** 结果区：加载转圈，否则按查询词过滤后的单列模型行卡列表。 */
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
    // 最近一次被接受的点击（wire 名 + 时刻）：同一行在 [ModelPickerRepeatGuardMs] 内的第二击并入上一次意图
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
                            // 目标态在**点击时刻**取定：checked ⇒ 挂载 / unchecked ⇒ 卸载。
                            // 消费方按「设为该态」执行（upsert 按 (providerId, wireId) 幂等复用主键、卸载按主键删）
                            // ⇒ 即便重复意图漏进来也只收敛到同一末态，不会来回翻。
                            onToggle(model, model.wireId !in selectedIds)
                        }
                    },
                )
            }
        }
    }
}
