package com.mine.minechat.feature.netcapture.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.extendColors
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.netcapture.NetcaptureDimens

@Composable
internal fun JsonTreeRow(row: JsonBodyRow, expanded: Boolean, onToggle: () -> Unit, onOpen: (Boolean) -> Unit) {
    val clickable = if (row.container) Modifier.clickable(onClick = onToggle) else Modifier
    FlowRow(
        modifier = clickable.padding(
            start = NetcaptureDimens.jsonDepthIndent * row.depth.coerceAtMost(8),
            top = NetcaptureDimens.jsonNodeVerticalPadding,
            bottom = NetcaptureDimens.jsonNodeVerticalPadding,
        ),
    ) {
        if (row.container) {
            Icon(AppIcons.Chevron_Right, null, Modifier.size(NetcaptureDimens.jsonArrowSize).rotate(if (expanded) 90f else 0f))
        }
        row.label?.let { key ->
            Text(
                text = "\"" + preview(key) + "\": ",
                modifier = if (key.length > InlineChars) Modifier.clickable { onOpen(true) } else Modifier,
                color = MaterialTheme.textColors.link,
                fontFamily = FontFamily.Monospace,
            )
        }
        JsonRowValue(row, expanded) { onOpen(false) }
    }
}

@Composable
private fun JsonRowValue(row: JsonBodyRow, expanded: Boolean, open: () -> Unit) {
    val kind = row.kind
    val text = when (kind) {
        JsonRowKind.Object -> if (expanded) "{" else "{…} (${row.children})"
        JsonRowKind.Array -> if (expanded) "[" else "[…] (${row.children})"
        JsonRowKind.EndObject -> "}"
        JsonRowKind.EndArray -> "]"
        JsonRowKind.StringValue -> "\"" + preview(row.value) + "\""
        else -> preview(row.value)
    }
    val canOpen = kind == JsonRowKind.StringValue || row.value.length > InlineChars
    val color = when (kind) {
        JsonRowKind.StringValue -> MaterialTheme.extendColors.green7
        JsonRowKind.Number -> MaterialTheme.extendColors.blue7
        JsonRowKind.BooleanValue -> MaterialTheme.extendColors.orange7
        else -> MaterialTheme.textColors.secondary
    }
    Text(
        text = text, color = color, fontFamily = FontFamily.Monospace,
        textDecoration = if (canOpen) TextDecoration.Underline else null,
        modifier = if (canOpen) Modifier.clickable(onClick = open) else Modifier,
    )
}

private fun preview(text: String): String {
    val slice = text.take(InlineChars).replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
    return if (text.length > InlineChars) "$slice…" else slice
}
