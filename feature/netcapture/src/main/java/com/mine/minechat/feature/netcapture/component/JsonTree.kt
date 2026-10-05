package com.mine.minechat.feature.netcapture.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.netcapture.NetcaptureDimens
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// ── JSON 树单文件私有常量/尺寸（§7.7 文件顶部集中）──
/** 体积防护阈值（字符数）：超过则不解析、直接回退纯文本，防 base64 图片等超大体卡主线程。 */
private const val MaxJsonTreeBodyLength = 200_000
/** 字符串全文弹层内边距。 */
private val JsonFullTextPadding = 16.dp

/**
 * body 字符串 → JsonElement：超体积阈值或解析失败返回 null（调用方回退纯文本）；
 * 按 body 记忆，重组不重复解析。「渲染时才 parse」分层：捕获/存储侧始终存原始串，展示升级不动数据。
 */
@Composable
internal fun rememberJsonElement(body: String): JsonElement? = remember(body) {
    if (body.length > MaxJsonTreeBodyLength) {
        null
    } else {
        runCatching { Json.parseToJsonElement(body) }.getOrNull()
    }
}

/**
 * JSON 折叠树：递归 Composable 渲染（箭头展开收起 + depth 缩进 + 类型着色），零第三方依赖。
 * 机制参考 MR JsonTree，三处工程化改造：
 * - 箭头复用 AppIcons.Chevron_Right rotate(90°)（§7.6 不新增图标，与抽屉助手切换器同款手法）；
 * - 语法色走主题色槽 / extendColors 语义档（键 primary、字符串 green7、布尔 orange7、数字 blue7，
 *   见 JsonLeafNodes.kt），明暗主题自动切换，不硬编码 Darcula 色值；
 * - 对象/数组两类容器节点合并为一个 [JsonContainerNode]（仅括号字符不同）。
 * 收起的子树不参与组合（AnimatedVisibility），配合 initialExpandLevel 控制首帧组合成本。
 */
@Composable
internal fun JsonTree(
    json: JsonElement,
    modifier: Modifier = Modifier,
    initialExpandLevel: Int = 1,
) {
    // 非 null = 弹某条字符串值的全文弹层（聊天请求体的消息文本可达数千字，树上一行放不下）
    var fullText by remember { mutableStateOf<String?>(null) }

    Column(modifier = modifier.horizontalScroll(rememberScrollState())) {
        JsonNode(
            element = json,
            key = null,
            depth = 0,
            initialExpandLevel = initialExpandLevel,
            onStringClick = { fullText = it },
        )
    }

    fullText?.let { content ->
        ModalBottomSheet(
            onDismissRequest = { fullText = null },
            // 与详情弹层同款两档状态：Hidden/Expanded（alpha28 ≙ skipPartiallyExpanded=true）
            sheetState = rememberBottomSheetState(
                initialValue = SheetValue.Hidden,
                enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
            ),
        ) {
            Text(
                text = content,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(JsonFullTextPadding),
            )
        }
    }
}

/** 递归分发：容器节点把子项摊平成 (key/索引 → 元素) 序列共用一个渲染，叶子节点直接渲染。 */
@Composable
private fun JsonNode(
    element: JsonElement,
    key: String?,
    depth: Int,
    initialExpandLevel: Int,
    onStringClick: (String) -> Unit,
) {
    when (element) {
        is JsonObject -> {
            val children = remember(element) { element.entries.map { (k, v) -> k to v } }
            JsonContainerNode(children, "{", "}", key, depth, initialExpandLevel, onStringClick)
        }
        is JsonArray -> {
            val children = remember(element) { element.mapIndexed { i, e -> i.toString() to e } }
            JsonContainerNode(children, "[", "]", key, depth, initialExpandLevel, onStringClick)
        }
        is JsonPrimitive -> JsonPrimitiveNode(element, key, depth, onStringClick)
        is JsonNull -> JsonNullNode(key, depth)
    }
}

/**
 * 容器节点（对象/数组通用）：箭头 + key + 开括号一行（收起时显示 `{ ... } (N)` 计数摘要），
 * 展开时递归渲染子项 + 缩进对齐的闭括号行。
 */
@Composable
private fun JsonContainerNode(
    children: List<Pair<String, JsonElement>>,
    openBracket: String,
    closeBracket: String,
    key: String?,
    depth: Int,
    initialExpandLevel: Int,
    onStringClick: (String) -> Unit,
) {
    // 前 initialExpandLevel 层默认展开、更深层默认收起；saveable 跨配置变化保留手动开合
    var expanded by rememberSaveable { mutableStateOf(depth < initialExpandLevel) }
    val indent = NetcaptureDimens.jsonDepthIndent * depth

    Column {
        Row(
            modifier = Modifier
                .clickable { expanded = !expanded }
                .padding(vertical = NetcaptureDimens.jsonNodeVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = AppIcons.Chevron_Right,
                contentDescription = null,
                modifier = Modifier
                    .padding(start = indent)
                    .size(NetcaptureDimens.jsonArrowSize)
                    .rotate(if (expanded) 90f else 0f),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (key != null) {
                JsonKeyText(key)
                JsonPunctuation(": ")
            }
            JsonPunctuation(if (expanded) openBracket else "$openBracket ... $closeBracket (${children.size})")
        }
        // 收起时子树整体不参与组合——大 body 只铺展开的部分
        AnimatedVisibility(visible = expanded, enter = expandVertically(), exit = shrinkVertically()) {
            Column {
                children.forEach { (childKey, child) ->
                    JsonNode(child, childKey, depth + 1, initialExpandLevel, onStringClick)
                }
                Row(modifier = Modifier.padding(start = indent + NetcaptureDimens.jsonArrowSize)) {
                    JsonPunctuation(closeBracket)
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun JsonTreePreview() {
    MineChatTheme {
        JsonTree(
            json = Json.parseToJsonElement(
                """{"model":"deepseek-chat","stream":true,"temperature":0.8,
                   "messages":[{"role":"system","content":"你是助手"},{"role":"user","content":"你好"}],
                   "tools":null}""",
            ),
            initialExpandLevel = 2,
            modifier = Modifier.padding(16.dp),
        )
    }
}
