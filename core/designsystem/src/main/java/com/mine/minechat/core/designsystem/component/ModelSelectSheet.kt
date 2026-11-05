package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ModelAbility
import com.mine.minechat.core.model.ModelInfo

// 单列行卡间距（对齐「已添加模型」列表）
private val ModelSelectRowSpacing = 8.dp

// 模型选择弹层（聊天页）：顶部搜索 + 按提供商分组（providerId，重名不合并）的单列模型行卡列表，
// 底部提供商展栏双向联动；onDeselect 非空时当前选中卡长按 =「取消选择」（确认弹窗由调用方托管）
@Composable
fun ModelSelectSheet(
    models: List<ModelInfo>,
    currentModelId: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    onDeselect: (() -> Unit)? = null,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val grouped = remember(models, query) {
        models
            .filter {
                query.isBlank() ||
                    it.name.contains(query, ignoreCase = true) ||
                    it.wireId.contains(query, ignoreCase = true)
            }
            .groupBy { it.providerId }
    }

    // 提供商 id（分组键，按分组顺序）、组头显示名（组内 join 名，同组恒同值）、各分组头所在 item 下标（组头占一个 item，故每组 +1）
    val providers = remember(grouped) { grouped.keys.toList() }
    val providerNames = remember(grouped) { grouped.mapValues { (_, ms) -> ms.first().providerName } }
    val providerPositions = remember(grouped) {
        val positions = mutableMapOf<String, Int>()
        var index = 0
        grouped.forEach { (id, modelsInGroup) ->
            positions[id] = index
            index += 1 + modelsInGroup.size
        }
        positions
    }
    val listState = rememberLazyListState()

    ModalBottomSheet(onDismissRequest = onDismiss) {
        ModelSelectSearchBar(query = query, onQueryChange = { query = it })
        if (grouped.isEmpty()) {
            ModelSelectNoMatch()
        } else {
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(ModelSelectRowSpacing),
                contentPadding = PaddingValues(
                    start = Dimens.pageSideInset,
                    end = Dimens.pageSideInset,
                    bottom = Dimens.spacingL,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                modelGroups(
                    grouped = grouped,
                    currentModelId = currentModelId,
                    onSelect = onSelect,
                    onDeselect = onDeselect,
                )
            }
            ModelSelectProviderRail(
                providers = providers,
                names = providerNames,
                positions = providerPositions,
                listState = listState,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ModelSelectSheetPreview() {
    MineChatTheme {
        // 重名提供商场景：p1/p2 同名「OpenAI」⇒ 两个独立组、各自 2 模型
        ModelSelectSheet(
            models = listOf(
                ModelInfo(id = "m1", wireId = "gpt-4o", name = "GPT-4o", providerId = "p1", providerName = "OpenAI"),
                ModelInfo(id = "m2", wireId = "o1", name = "o1", providerId = "p1", providerName = "OpenAI", abilities = setOf(ModelAbility.REASONING)),
                ModelInfo(id = "m3", wireId = "gpt-4o", name = "GPT-4o（中转）", providerId = "p2", providerName = "OpenAI"),
                ModelInfo(id = "m4", wireId = "o1", name = "o1（中转）", providerId = "p2", providerName = "OpenAI", abilities = setOf(ModelAbility.REASONING)),
            ),
            currentModelId = "m1",
            onSelect = {},
            onDismiss = {},
        )
    }
}