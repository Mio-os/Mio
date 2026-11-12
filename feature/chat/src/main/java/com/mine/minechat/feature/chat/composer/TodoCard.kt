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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.TodoItem
import com.mine.minechat.core.model.TodoPriority
import com.mine.minechat.core.model.TodoStatus
import com.mine.minechat.feature.chat.R
import org.koin.androidx.compose.koinViewModel

// 任务清单进度卡（输入条上方，清单非空才出现）：收起 = 一行标题 + 进行中条目 + 完成数/总数，展开 = 全条目列表。
// 高度变化过动画且动画住在圆角 Surface 内侧：容器 animateContentSize，外层出现/消失走 expand/shrink。
@Composable
internal fun TodoCard(viewModel: TodoViewModel = koinViewModel()) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    var expanded by rememberSaveable { mutableStateOf(false) }

    AnimatedVisibility(
        visible = items.isNotEmpty(),
        enter = expandVertically(animationSpec = tween(180)) + fadeIn(animationSpec = tween(180)),
        exit = shrinkVertically(animationSpec = tween(150)) + fadeOut(animationSpec = tween(150)),
    ) {
        // 输入框同槽表面：玻璃开+采样在位 = 毛玻璃+发丝描边；关 = 颗粒+发丝描边（配置经 LocalComposerGlass 广播）
        val glass = LocalComposerGlass.current
        val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, glass.hazeState)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = ComposerDimens.barMargin)
                .padding(bottom = ComposerDimens.cardBottomGap)
                .surface(surfaceStyle, RoundedCornerShape(ComposerDimens.cardCorner), glass.hazeState),
            shape = RoundedCornerShape(ComposerDimens.cardCorner),
            // 填充/描边全由 Modifier.surface 收口，Surface 只做壳
            color = Color.Transparent,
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
            color = MaterialTheme.textColors.link,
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
            color = MaterialTheme.textColors.tertiary,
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
            // 高优先级条目带「❗」前缀（完成后不再标，与划线语义一致）
            text = if (item.priority == TodoPriority.HIGH && item.status != TodoStatus.COMPLETED) {
                "❗ ${item.text}"
            } else {
                item.text
            },
            style = MaterialTheme.typography.bodySmall,
            color = textColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textDecoration = if (item.status == TodoStatus.COMPLETED) TextDecoration.LineThrough else null,
        )
    }
}
