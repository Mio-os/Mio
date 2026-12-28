package com.mine.mio.feature.netcapture.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.codeHighlightColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.netcapture.NetcaptureDimens

private val JsonRowHorizontalPad = 12.dp
private val JsonArrowGap = 4.dp

// 单行 JSON 树节点：绝不折行（随容器共享水平滚动）、Atom One 语法着色、容器可折叠/展开、无多余下划线。
@Composable
internal fun JsonTreeRow(
    row: JsonBodyRow,
    expanded: Boolean,
    hScroll: HorizontalCodeScrollState,
    onToggle: () -> Unit,
    onOpen: (Boolean) -> Unit,
    extraDepth: Int = 0,
) {
    val colors = MaterialTheme.codeHighlightColors
    val secondaryColor = MaterialTheme.textColors.secondary
    val lineText = remember(row, expanded, colors, secondaryColor) {
        buildJsonRowText(row, expanded, colors, secondaryColor)
    }
    val canOpenValue = !row.container &&
        (row.kind == JsonRowKind.StringValue || row.value.length > SingleLineRenderMaxChars)
    val rowClick = when {
        row.container -> Modifier.clickable(onClick = onToggle)
        canOpenValue -> Modifier.clickable { onOpen(false) }
        else -> Modifier
    }
    val indent = NetcaptureDimens.jsonDepthIndent * (row.depth + extraDepth)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(rowClick)
            .virtualHorizontalSlide(hScroll)
            .padding(
                start = JsonRowHorizontalPad + indent,
                end = JsonRowHorizontalPad,
                top = NetcaptureDimens.jsonNodeVerticalPadding,
                bottom = NetcaptureDimens.jsonNodeVerticalPadding,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (row.container) {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.ChevronRight),
                contentDescription = null,
                tint = secondaryColor,
                modifier = Modifier
                    .size(NetcaptureDimens.jsonArrowSize)
                    .rotate(if (expanded) 90f else 0f),
            )
            Spacer(Modifier.width(JsonArrowGap))
        } else {
            Box(Modifier.width(NetcaptureDimens.jsonArrowSize + JsonArrowGap))
        }
        Text(
            text = lineText,
            style = VirtualCodeTextStyle,
            softWrap = false,
            maxLines = 1,
        )
    }
}

private fun buildJsonRowText(
    row: JsonBodyRow,
    expanded: Boolean,
    colors: CodeHighlightColors,
    muted: androidx.compose.ui.graphics.Color,
): AnnotatedString = buildAnnotatedString {
    row.label?.let { key ->
        withStyle(SpanStyle(color = colors.property)) {
            append('"')
            append(escapeSingleLine(key))
            append('"')
        }
        withStyle(SpanStyle(color = colors.punctuation)) { append(": ") }
    }
    when (row.kind) {
        JsonRowKind.Object -> {
            if (expanded) {
                withStyle(SpanStyle(color = colors.punctuation)) { append('{') }
            } else {
                withStyle(SpanStyle(color = colors.punctuation)) { append("{…}") }
                withStyle(SpanStyle(color = muted)) { append(" (${row.children})") }
                if (row.trailingComma) withStyle(SpanStyle(color = colors.punctuation)) { append(',') }
            }
        }
        JsonRowKind.Array -> {
            if (expanded) {
                withStyle(SpanStyle(color = colors.punctuation)) { append('[') }
            } else {
                withStyle(SpanStyle(color = colors.punctuation)) { append("[…]") }
                withStyle(SpanStyle(color = muted)) { append(" (${row.children})") }
                if (row.trailingComma) withStyle(SpanStyle(color = colors.punctuation)) { append(',') }
            }
        }
        JsonRowKind.EndObject -> {
            withStyle(SpanStyle(color = colors.punctuation)) {
                append('}')
                if (row.trailingComma) append(',')
            }
        }
        JsonRowKind.EndArray -> {
            withStyle(SpanStyle(color = colors.punctuation)) {
                append(']')
                if (row.trailingComma) append(',')
            }
        }
        JsonRowKind.StringValue -> {
            withStyle(SpanStyle(color = colors.string)) {
                append('"')
                append(escapeSingleLine(row.value))
                append('"')
            }
            if (row.trailingComma) withStyle(SpanStyle(color = colors.punctuation)) { append(',') }
        }
        JsonRowKind.Number -> {
            withStyle(SpanStyle(color = colors.number)) { append(row.value) }
            if (row.trailingComma) withStyle(SpanStyle(color = colors.punctuation)) { append(',') }
        }
        JsonRowKind.BooleanValue -> {
            withStyle(SpanStyle(color = colors.boolean)) { append(row.value) }
            if (row.trailingComma) withStyle(SpanStyle(color = colors.punctuation)) { append(',') }
        }
        JsonRowKind.Null -> {
            withStyle(SpanStyle(color = colors.keyword)) { append("null") }
            if (row.trailingComma) withStyle(SpanStyle(color = colors.punctuation)) { append(',') }
        }
    }
}

internal fun escapeSingleLine(text: String): String {
    val limit = minOf(text.length, SingleLineRenderMaxChars)
    val sb = StringBuilder(limit + 16)
    var i = 0
    while (i < limit) {
        when (val ch = text[i]) {
            '\\' -> sb.append("\\\\")
            '"' -> sb.append("\\\"")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            else -> sb.append(ch)
        }
        i++
    }
    if (text.length > SingleLineRenderMaxChars) sb.append('…')
    return sb.toString()
}
