package com.mine.mio.feature.chat.composer

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.model.Goal
import com.mine.mio.core.model.TodoItem
import com.mine.mio.core.model.TodoPriority
import com.mine.mio.core.model.TodoStatus
import com.mine.mio.feature.chat.R

private val rowPadding = 4.dp
private val statusWidth = 20.dp

@Composable
internal fun TodoDetails(items: List<TodoItem>) {
    items.forEach { item -> TodoDetailRow(item) }
}

@Composable
private fun TodoDetailRow(item: TodoItem) {
    val colors = MaterialTheme.styleColors.colorScheme
    val muted = item.status == TodoStatus.COMPLETED || item.status == TodoStatus.SKIPPED
    val failed = item.status == TodoStatus.FAILED
    val (mark, markColor) = when (item.status) {
        TodoStatus.COMPLETED -> "✓" to colors.outline
        TodoStatus.IN_PROGRESS -> "▶" to colors.primary
        TodoStatus.PENDING -> "○" to colors.onSurfaceVariant
        TodoStatus.SKIPPED -> "–" to colors.outline
        TodoStatus.FAILED -> "✕" to colors.error
    }
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = rowPadding)) {
        Text(mark, Modifier.width(statusWidth), color = markColor, style = MaterialTheme.typography.labelMedium)
        Text(
            if (item.priority == TodoPriority.HIGH && !muted) "❗ ${item.text}" else item.text,
            color = when {
                failed -> colors.error
                muted -> colors.outline
                else -> colors.onSurface
            },
            textDecoration = if (muted) TextDecoration.LineThrough else null,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
internal fun GoalDetails(goal: Goal) {
    val status = when (goal.status) {
        Goal.Status.ACTIVE -> R.string.chat_goal_active
        Goal.Status.COMPLETED -> R.string.chat_goal_completed
        Goal.Status.STOPPED -> R.string.chat_goal_stopped
        Goal.Status.EXHAUSTED -> R.string.chat_goal_exhausted
    }
    Text(goal.text, style = MaterialTheme.typography.bodyMedium)
    val progressText = if (goal.maxTurns > 0) {
        stringResource(R.string.chat_goal_progress, stringResource(status), goal.turnCount.coerceAtMost(goal.maxTurns), goal.maxTurns)
    } else {
        stringResource(R.string.chat_goal_progress_unbounded, stringResource(status), goal.turnCount)
    }
    Text(
        progressText,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
    )
}
