package com.mine.minechat.feature.tools.component.pluginpage

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.mine.minechat.feature.tools.PluginPageUiState
import kotlinx.serialization.json.JsonObject

// input 组件：带 label 的单行输入（id = 取值键；动作执行时收集进实参 JSON）。
@Composable
internal fun PluginInputNode(
    node: JsonObject,
    state: PluginPageUiState,
    onInput: (String, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val id = node.str("id").orEmpty()
    OutlinedTextField(
        value = state.inputs[id].orEmpty(),
        onValueChange = { onInput(id, it) },
        label = { androidx.compose.material3.Text(node.str("label").orEmpty()) },
        singleLine = true,
        modifier = modifier.fillMaxWidth(),
    )
}
