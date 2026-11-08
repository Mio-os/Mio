package com.mine.minechat.feature.tools.component.pluginpage

import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.mine.minechat.feature.tools.PluginPageUiState
import kotlinx.serialization.json.JsonObject

// button 组件：动作触发器（action = main.js 函数名；执行中转圈防连点）。
@Composable
internal fun PluginButtonNode(
    node: JsonObject,
    state: PluginPageUiState,
    onAction: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val action = node.str("action").orEmpty()
    Button(onClick = { if (action.isNotBlank()) onAction(action) }, modifier = modifier, enabled = !state.busy) {
        if (state.busy) {
            CircularProgressIndicator(modifier = Modifier)
        } else {
            Text(node.str("label").orEmpty())
        }
    }
}
