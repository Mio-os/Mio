package com.mine.minechat.feature.tools.component.pluginpage

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlinx.serialization.json.JsonObject

// text 组件：静态文本（value 缺省渲染空串）。
@Composable
internal fun PluginTextNode(node: JsonObject, modifier: Modifier = Modifier) {
    Text(text = node.str("value").orEmpty(), modifier = modifier)
}
