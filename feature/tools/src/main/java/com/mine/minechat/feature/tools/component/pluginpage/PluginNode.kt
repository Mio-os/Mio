package com.mine.minechat.feature.tools.component.pluginpage

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.mine.minechat.feature.tools.PluginPageUiState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// 插件页面渲染器入口（D5 方案 A：DSL 数据驱动，静态渲染器）——按 type 分发到组件件，一类型一文件。
// 未知类型跳过不炸（Schema 校验责任在装包期，运行期宽容渲染）。
@Composable
internal fun PluginNode(
    node: JsonObject,
    state: PluginPageUiState,
    onInput: (String, String) -> Unit,
    onAction: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    when (node.str("type")) {
        "column" -> PluginColumnNode(node, state, onInput, onAction, modifier)
        "text" -> PluginTextNode(node, modifier)
        "input" -> PluginInputNode(node, state, onInput, modifier)
        "button" -> PluginButtonNode(node, state, onAction, modifier)
        "list" -> PluginListNode(node, modifier)
    }
}

// DSL 取值小助手：缺键/类型不符一律 null（宽容渲染，不抛）。
internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.content

internal fun JsonObject.objArray(key: String): List<JsonObject> =
    (this[key] as? JsonArray)?.filterIsInstance<JsonObject>() ?: emptyList()

internal fun JsonObject.strArray(key: String): List<String> =
    ((this[key] as? JsonArray)?.filterIsInstance<JsonPrimitive>())?.map { it.content } ?: emptyList()
