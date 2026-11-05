package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.model.ModelInfo

// 模型锚定菜单私有尺寸（集中声明）
private val ModelMenuWidth = 320.dp
private val ModelMenuListMaxHeight = 420.dp
private val ModelMenuRowSpacing = 8.dp

// 模型选择锚定菜单：搜索 + 按提供商分组的模型行卡，锚在触发元素旁的小盒弹出。
// 调用方把本件放进触发元素的 Box 里；onDeselect 非空时当前选中卡长按 = 解绑；footer 槽放「管理」类尾行。
//
// ⚠ 列表**不得用 LazyColumn**：M3 DropdownMenu 的内容挂 `Modifier.width(IntrinsicSize.Max)`，
// 会向子节点索取固有宽度；LazyColumn 是 SubcomposeLayout、无法回答固有尺寸 ⇒ 开窗即崩
// （IllegalStateException: Asking for intrinsic measurements of SubcomposeLayout layouts）。
// 这里用「普通 Column + verticalScroll」：非 SubcomposeLayout，固有尺寸可答，条目数适中时开销等同。
@Composable
fun ModelSelectMenu(
    models: List<ModelInfo>,
    currentModelId: String,
    onSelect: (String) -> Unit,
    onDismissRequest: () -> Unit,
    expanded: Boolean = true,
    onDeselect: (() -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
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

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        shape = MaterialTheme.shapes.large,
    ) {
        Column(modifier = Modifier.width(ModelMenuWidth)) {
            ModelSelectSearchBar(query = query, onQueryChange = { query = it })
            if (grouped.isEmpty()) {
                ModelSelectNoMatch()
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = ModelMenuListMaxHeight)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(ModelMenuRowSpacing),
                ) {
                    grouped.forEach { (_, groupModels) ->
                        ModelSelectProviderHeader(providerName = groupModels.first().providerName)
                        groupModels.forEach { model ->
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
            }
            footer?.invoke()
        }
    }
}