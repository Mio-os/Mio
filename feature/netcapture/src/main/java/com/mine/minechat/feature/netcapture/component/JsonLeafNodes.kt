package com.mine.minechat.feature.netcapture.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.extendColors
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.netcapture.NetcaptureDimens
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

// JSON 树叶子节点与着色文本（供 JsonTree 容器节点递归调用）；色值走主题不硬编码

// 原始值叶子行：key + 类型着色值；字符串值带下划线、点击弹全文
@Composable
internal fun JsonPrimitiveNode(
    primitive: JsonPrimitive,
    key: String?,
    depth: Int,
    onStringClick: (String) -> Unit,
) {
    Row(
        modifier = Modifier.padding(
            start = NetcaptureDimens.jsonDepthIndent * depth + NetcaptureDimens.jsonArrowSize,
            top = NetcaptureDimens.jsonNodeVerticalPadding,
            bottom = NetcaptureDimens.jsonNodeVerticalPadding,
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (key != null) {
            JsonKeyText(key)
            JsonPunctuation(": ")
        }
        JsonValueText(
            primitive = primitive,
            onClick = if (primitive.isString) {
                { onStringClick(primitive.contentOrNull ?: "") }
            } else {
                null
            },
        )
    }
}

// null 叶子行：outline 灰
@Composable
internal fun JsonNullNode(key: String?, depth: Int) {
    Row(
        modifier = Modifier.padding(
            start = NetcaptureDimens.jsonDepthIndent * depth + NetcaptureDimens.jsonArrowSize,
            top = NetcaptureDimens.jsonNodeVerticalPadding,
            bottom = NetcaptureDimens.jsonNodeVerticalPadding,
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (key != null) {
            JsonKeyText(key)
            JsonPunctuation(": ")
        }
        Text(
            text = "null",
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.textColors.secondary,
        )
    }
}

// 字段名：带引号 + primary 色
@Composable
internal fun JsonKeyText(key: String) {
    Text(
        text = "\"$key\"",
        fontFamily = FontFamily.Monospace,
        color = MaterialTheme.textColors.link,
    )
}

// 骨架标点（括号/冒号与收起摘要）：次级色
@Composable
internal fun JsonPunctuation(text: String) {
    Text(
        text = text,
        fontFamily = FontFamily.Monospace,
        color = MaterialTheme.textColors.secondary,
    )
}

// 值按类型着色（字符串绿/布尔橙/数字蓝）；行内只显示前 JsonInlineValueMaxChars 字符，完整内容归全文弹层
@Composable
internal fun JsonValueText(primitive: JsonPrimitive, onClick: (() -> Unit)? = null) {
    val extend = MaterialTheme.extendColors
    val (text, color) = when {
        primitive.isString -> {
            val shown = inlineValueText(primitive.contentOrNull ?: "")
                .replace("\\", "\\\\")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t")
            "\"$shown\"" to extend.green7
        }
        primitive.booleanOrNull != null -> primitive.content to extend.orange7
        primitive.longOrNull != null || primitive.doubleOrNull != null ->
            primitive.content to extend.blue7
        else -> inlineValueText(primitive.content) to MaterialTheme.colorScheme.onSurface
    }
    Text(
        text = text,
        fontFamily = FontFamily.Monospace,
        color = color,
        textDecoration = if (onClick != null) TextDecoration.Underline else null,
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
    )
}

@Preview(showBackground = true)
@Composable
private fun JsonLeafNodesPreview() {
    MineChatTheme {
        val sample = Json.parseToJsonElement(
            """{"content":"你好\n世界","stream":true,"temperature":0.8,"tools":null}""",
        ) as JsonObject
        Column(modifier = Modifier.padding(16.dp)) {
            sample.forEach { (key, value) ->
                when (value) {
                    is JsonPrimitive -> JsonPrimitiveNode(value, key, depth = 0, onStringClick = {})
                    is JsonNull -> JsonNullNode(key, depth = 0)
                    else -> Unit
                }
            }
        }
    }
}
