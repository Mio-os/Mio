package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.model.TodoItem
import com.mine.minechat.core.model.TodoPriority
import com.mine.minechat.core.model.TodoStatus

private val rowPadding = 4.dp
private val statusWidth = 20.dp

@Composable
internal fun TodoDetails(items: List<TodoItem>) {
    items.forEach { item -> TodoDetailRow(item) }
}

@Composable
private fun TodoDetailRow(item: TodoItem) {
    val colors = MaterialTheme.colorScheme
    val completed = item.status == TodoStatus.COMPLETED
    val (mark, markColor) = when (item.status) {
        TodoStatus.COMPLETED -> "✓" to colors.outline
        TodoStatus.IN_PROGRESS -> "▶" to colors.primary
        TodoStatus.PENDING -> "○" to colors.onSurfaceVariant
    }
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = rowPadding)) {
        Text(mark, Modifier.width(statusWidth), color = markColor, style = MaterialTheme.typography.labelMedium)
        Text(
            if (item.priority == TodoPriority.HIGH && !completed) "❗ ${item.text}" else item.text,
            color = if (completed) colors.outline else colors.onSurface,
            textDecoration = if (completed) TextDecoration.LineThrough else null,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
