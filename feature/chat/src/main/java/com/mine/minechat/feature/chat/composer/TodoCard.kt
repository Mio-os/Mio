package com.mine.minechat.feature.chat.composer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.model.TodoItem
import com.mine.minechat.core.model.TodoStatus
import com.mine.minechat.feature.chat.R
import org.koin.androidx.compose.koinViewModel

/**
 * 任务清单进度卡（T2，聊天页输入条上方；清单非空才出现）：
 * 收起 = 一行「任务清单 · 进行中条目 · 完成数/总数」（点行展开），展开 = 全条目列表。
 * **高度动画纪律（ui-rules §3.9）**：高度变化过动画且动画住在圆角 Surface 内侧——
 * 容器 animateContentSize（展开/收起原地长出/缓收），外层出现/消失走 expand/shrink 挤出，
 * 不遮挡、不幕布；行高恒定（单行 2 行封顶），每帧增量小。
 */
@Composable
internal fun TodoCard(viewModel: TodoViewModel = koinViewModel()) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    var expanded by rememberSaveable { mutableStateOf(false) }

    AnimatedVisibility(
        visible = items.isNotEmpty(),
        enter = expandVertically(animationSpec = tween(180)) + fadeIn(animationSpec = tween(180)),
        exit = shrinkVertically(animationSpec = tween(150)) + fadeOut(animationSpec = tween(150)),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .padding(bottom = 6.dp),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            tonalElevation = 1.dp,
        ) {
            Column(Modifier.animateContentSize()) {
                TodoHeader(items = items, expanded = expanded, onToggle = { expanded = !expanded })
                AnimatedVisibility(visible = expanded) {
                    Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp)) {
                        items.forEach { item -> TodoRow(item) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TodoHeader(items: List<TodoItem>, expanded: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.chat_todo_title),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(8.dp))
        val doing = items.firstOrNull { it.status == TodoStatus.IN_PROGRESS }
        if (doing != null) {
            Text(
                text = doing.text,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        val done = items.count { it.status == TodoStatus.COMPLETED }
        Text(
            text = "$done/${items.size}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline,
        )
        Icon(
            imageVector = AppIcons.Chevron_Right,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.rotate(if (expanded) 90f else 0f),
        )
    }
}

@Composable
private fun TodoRow(item: TodoItem) {
    val mark: String
    val markColor = when (item.status) {
        TodoStatus.COMPLETED -> { mark = "✓"; MaterialTheme.colorScheme.outline }
        TodoStatus.IN_PROGRESS -> { mark = "▶"; MaterialTheme.colorScheme.primary }
        TodoStatus.PENDING -> { mark = "○"; MaterialTheme.colorScheme.onSurfaceVariant }
    }
    val textColor = if (item.status == TodoStatus.COMPLETED) {
        MaterialTheme.colorScheme.outline
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
        Text(
            text = mark,
            style = MaterialTheme.typography.labelMedium,
            color = markColor,
            modifier = Modifier.width(18.dp),
        )
        Text(
            text = item.text,
            style = MaterialTheme.typography.bodySmall,
            color = textColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textDecoration = if (item.status == TodoStatus.COMPLETED) TextDecoration.LineThrough else null,
        )
    }
}
