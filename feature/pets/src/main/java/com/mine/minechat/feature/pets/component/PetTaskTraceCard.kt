package com.mine.minechat.feature.pets.component

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.feature.pets.PetTraceRow
import com.mine.minechat.feature.pets.PetTaskTrace

@Composable
internal fun PetTaskTraceCard(
    trace: PetTaskTrace?,
    status: String,
    running: Boolean,
    fallbackFailure: String?,
    back: () -> Unit,
    close: () -> Unit,
    openSession: () -> Unit,
) {
    PetCard("任务记录", close, Modifier.height(TraceHeight), scrollable = false, onBack = back) {
        Text(status, style = MaterialTheme.typography.labelMedium)
        if (trace == null) {
            Text("读取中", style = MaterialTheme.typography.bodySmall)
        } else {
            LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
                if (trace.rows.isEmpty()) {
                    item { Text(trace.error ?: "暂无", style = MaterialTheme.typography.bodySmall) }
                }
                items(trace.rows, key = PetTraceRow::key) { row ->
                    when (row) {
                        is PetTraceRow.Message -> PetTraceMessage(row)
                        is PetTraceRow.Tool -> PetTraceTool(row, running)
                    }
                }
                val failure = trace.failure ?: fallbackFailure
                if (failure != null) item { Text(failure, style = MaterialTheme.typography.bodySmall) }
            }
        }
        TextButton(onClick = openSession) { Text(if (status == "待确认") "去会话确认" else "查看完整会话") }
    }
}

private val TraceHeight = 362.dp

@Composable
private fun PetTraceMessage(row: PetTraceRow.Message) {
    val user = row.role == ChatRole.User
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = if (user) colors.secondaryContainer else colors.surfaceContainer,
        contentColor = if (user) colors.onSecondaryContainer else colors.onSurface,
    ) {
        Column(Modifier.padding(Dimens.spacingS), verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
            Text(if (user) "你" else "助手", style = MaterialTheme.typography.labelMedium)
            Text(row.text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun PetTraceTool(row: PetTraceRow.Tool, running: Boolean) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val result = row.result
    val state = when {
        result?.failed == true -> "失败"
        result != null -> "已返回"
        running -> "调用中"
        else -> "无结果"
    }
    val resultText = result?.text.orEmpty()
    val canExpand = resultText.isNotBlank()
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.animateContentSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().then(if (canExpand) Modifier.clickable { expanded = !expanded } else Modifier)
                    .padding(Dimens.spacingS),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
            ) {
                Text("工具 · ${row.name.ifBlank { "未命名" }}", Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(state, style = MaterialTheme.typography.labelSmall)
                if (canExpand) Icon(AppIcons.Chevron_Right, if (expanded) "收起结果" else "展开结果",
                    Modifier.size(TraceChevronSize).rotate(if (expanded) 90f else 0f))
            }
            if (expanded && canExpand) {
                Text(resultText, Modifier.padding(Dimens.spacingS), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private val TraceChevronSize = 16.dp

@Preview
@Composable
private fun PetTaskTracePreview() {
    MineChatTheme {
        PetTaskTraceCard(PetTaskTrace(listOf(PetTraceRow.Message("1", ChatRole.User, "看看这次任务"))),
            "已完成", false, null, {}, {}, {})
    }
}
