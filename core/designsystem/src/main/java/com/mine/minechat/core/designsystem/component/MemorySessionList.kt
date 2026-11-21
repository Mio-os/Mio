package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.ChatSession
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// 沉淀会话平铺列表（2026-11-09 面板分家：记忆页历史弹窗 + 聊天页后台中心沉淀弹窗共用）：
// 行 = 「会话名（左） + 时间（右）」侧边栏行式，点行进子会话页；同标题行靠时间区分；
// 空列表不渲染任何占位，空态文案归调用方（emptyText）。
@Composable
fun MemorySessionList(
    sessions: List<ChatSession>,
    onOpen: (String) -> Unit,
    emptyText: String,
    modifier: Modifier = Modifier,
) {
    if (sessions.isEmpty()) {
        Text(
            text = emptyText,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.textColors.secondary,
            modifier = modifier.fillMaxWidth(),
        )
        return
    }
    Column(modifier) {
        sessions.forEachIndexed { index, session ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            MemorySessionRow(session, onOpen)
        }
    }
}

@Composable
private fun MemorySessionRow(session: ChatSession, onOpen: (String) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpen(session.id) }
            .padding(vertical = Dimens.spacingM),
    ) {
        Text(
            text = session.title.ifBlank { "记忆沉淀" },
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(Dimens.spacingS))
        Text(
            text = session.updatedAt.toDateTimeString(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.tertiary,
        )
    }
}

private val memorySessionTimeFormat = DateTimeFormatter.ofPattern("MM-dd HH:mm")

private fun Long.toDateTimeString(): String =
    Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDateTime().format(memorySessionTimeFormat)

@Preview(showBackground = true, widthDp = 320)
@Composable
private fun MemorySessionListPreview() {
    MineChatTheme {
        MemorySessionList(
            sessions = listOf(
                ChatSession(id = "m1", title = "记忆沉淀", updatedAt = System.currentTimeMillis() - 5 * 60_000),
                ChatSession(id = "m2", title = "全局记忆沉淀", updatedAt = System.currentTimeMillis() - 3600_000),
            ),
            onOpen = {},
            emptyText = "暂无沉淀会话",
        )
    }
}
