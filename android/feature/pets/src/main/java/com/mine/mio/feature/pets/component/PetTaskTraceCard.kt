package com.mine.mio.feature.pets.component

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
import androidx.compose.material3.Text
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
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.mioSpring
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.pets.PetTraceRow
import com.mine.mio.feature.pets.PetTaskTrace
import com.mine.mio.core.designsystem.theme.mioSpacing

@Composable
internal fun PetTaskTraceCard(
    trace: PetTaskTrace?,
    status: String,
    running: Boolean,
    fallbackFailure: String?,
    back: () -> Unit,
    close: () -> Unit,
) {
    PetCard("任务记录", close, Modifier.height(TraceHeight), scrollable = false, onBack = back) {
        Text(status, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.textColors.secondary)
        if (trace == null) {
            Text("读取中", style = MaterialTheme.typography.bodySmall)
        } else {
            val failure = trace.failure ?: fallbackFailure
            LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s)) {
                if (trace.rows.isEmpty() && failure == null) {
                    item(key = "empty", contentType = "empty") { Text(trace.error ?: "暂无", style = MaterialTheme.typography.bodySmall) }
                }
                items(
                    items = trace.rows,
                    key = PetTraceRow::key,
                    contentType = { row -> if (row is PetTraceRow.Message) "message" else "tool" },
                ) { row ->
                    when (row) {
                        is PetTraceRow.Message -> PetTraceMessage(row)
                        is PetTraceRow.Tool -> PetTraceTool(row, running)
                    }
                }
                if (failure != null) item(key = "failure", contentType = "failure") {
                    Text(failure, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.textColors.danger)
                }
            }
        }
    }
}

private val TraceHeight = 362.dp

@Composable
private fun PetTraceMessage(row: PetTraceRow.Message) {
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs)) {
        Text(if (row.role == ChatRole.User) "你" else "助手", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.secondary)
        Text(row.text, style = MaterialTheme.typography.bodyMedium)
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
    Column(Modifier.fillMaxWidth().animateContentSize(animationSpec = mioSpring())) {
        Row(
            modifier = Modifier.fillMaxWidth().then(if (canExpand) Modifier.clickable { expanded = !expanded } else Modifier)
                .padding(vertical = MaterialTheme.mioSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
        ) {
            Text("工具 · ${row.name.ifBlank { "未命名" }}", Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(state, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.textColors.secondary)
            if (canExpand) Icon(
                LocalMioIconPack.current.resolve(MioIconKey.ChevronRight),
                if (expanded) "收起结果" else "展开结果",
                Modifier.size(TraceChevronSize).rotate(if (expanded) 90f else 0f),
            )
        }
        if (expanded && canExpand) {
            Text(resultText, Modifier.padding(start = MaterialTheme.mioSpacing.s), style = MaterialTheme.typography.bodySmall)
        }
    }
}

private val TraceChevronSize = 16.dp

@Preview
@Composable
private fun PetTaskTracePreview() {
    MioTheme {
        PetTaskTraceCard(PetTaskTrace(listOf(PetTraceRow.Message("1", ChatRole.User, "看看这次任务"))),
            "已完成", false, null, {}, {})
    }
}
