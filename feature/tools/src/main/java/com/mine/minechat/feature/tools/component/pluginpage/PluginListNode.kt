package com.mine.minechat.feature.tools.component.pluginpage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.mine.minechat.core.designsystem.theme.Dimens
import kotlinx.serialization.json.JsonObject

// list 组件：静态字符串列表（items 数组；动态数据走 button 动作 → 结果区）。
@Composable
internal fun PluginListNode(node: JsonObject, modifier: Modifier = Modifier) {
    val items = node.strArray("items")
    if (items.isEmpty()) return
    Card(modifier = modifier) {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            items.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}
