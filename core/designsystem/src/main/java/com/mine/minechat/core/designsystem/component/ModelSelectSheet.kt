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

/**
 * 模型选择弹层（聊天页，点输入框下方模型圆弹出）：顶部搜索 + 按提供商分组的单列模型行卡列表。
 *   - **分组键 = providerId**（2026-10-10 修复：重名提供商不再合并——两个同名提供商 = 两个独立组，
 *     组头显示名取组内 join 名；品牌 logo 按名匹配，同名提供商同 logo 属既有设计口径）；
 * 对齐 MR ModelList，但去掉收藏/拖拽/长按跳转等次要能力（保持简洁）：
 *   - 组头（品牌 logo + 提供商名）随列表滚动；
 *   - 每个模型一张单列行卡（选中 = 主色容器高亮，不打勾；未选中 = 表面色），点击回调 [onSelect] 并关闭；
 *   - 底部提供商横向展栏（胶囊 chips），与列表滚动双向联动。
 *
 * [onDeselect] 非空时给**当前选中那张卡**挂长按 = 「取消选择」（2026-09-29 用户拍板：选择题的取消一律长按，
 * 先例 = 助手设定页背景图行长按移除）；确认弹窗由调用方托管（本件只管把长按转成一次回调）——
 * 弹窗文案是 feature 的事，designsystem 不持有业务文案。传 `null` 的调用方（聊天页 / 知识库）不出现长按。
 *
 * 拆包史：2026-09-26 ④ B批拆出分组网格 DSL；2026-09-29 加长按取消选择时本文件 313 行（**本就超 300 硬闸**）
 * ⇒ 按同例把分区件（网格 DSL / 搜索框 / 空结果 / 组头 / 展栏 + 各自尺寸）整体迁 [ModelSelectSheetParts.kt]。
 */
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
        // 重名提供商场景（2026-10-10 修复的回归样张）：p1/p2 同名「OpenAI」⇒ 两个独立组、各自 2 模型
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