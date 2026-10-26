package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.SubagentLiveBus
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.feature.chat.R
import org.koin.compose.koinInject

/**
 * 子代理详情页（配置弹窗「子代理」块**单击**进入；2026-10-26 收编）：
 * 与「参数 / 工具」页同一套——从主格栅左滑进来，高度随内容自适应。
 *
 * 内容 = 当前会话名下的**子代理真会话**列表（`SubagentViewModel.children`，真会话化 2026-10-22）：
 * 行首图标 + 标题 + 运行态（运行中…/已结束）+ 短 id；点行 = **收弹窗 → 进子代理会话页**（真路由）。
 * 空态一行文案，不画空卡。
 *
 * 原先独立 `SubagentSheet`（再叠一层 ModalBottomSheet）已删除：会话级配置统一住在配置弹窗的详情页里。
 */
@Composable
internal fun SubagentsDetailPage(
    viewModel: SubagentViewModel,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val children by viewModel.children.collectAsStateWithLifecycle()
    val liveBus: SubagentLiveBus = koinInject()
    val runningIds by liveBus.runningIds.collectAsStateWithLifecycle()

    ConfigDetailPage(title = stringResource(R.string.chat_subagent_title), onBack = onBack) {
        if (children.isEmpty()) {
            // 空态：整幅居中（左右 + 上下都由页面内容区居中提供，文本自身也居中排）
            Text(
                text = stringResource(R.string.chat_subagent_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            SubagentRows(children = children, runningIds = runningIds, onOpen = onOpen)
        }
    }
}

/** 子代理会话行列表（无状态，可 @Preview）：一行一条子会话。 */
@Composable
private fun SubagentRows(
    children: List<ChatSession>,
    runningIds: Set<String>,
    onOpen: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
        CardGroup {
            children.forEach { session ->
                item(
                    onClick = { onOpen(session.id) },
                    leadingContent = { EntityIcon(name = "子") },
                    headlineContent = {
                        Text(session.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    supportingContent = {
                        Text(
                            text = if (session.id in runningIds) {
                                stringResource(R.string.chat_subagent_running)
                            } else {
                                stringResource(R.string.chat_subagent_finished)
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    trailingContent = {
                        Text(
                            // 仅列表短显示；完整 UUID 在库与事件字段里
                            text = session.id.take(8),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    },
                )
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun SubagentsDetailPagePreview() {
    MineChatTheme {
        Column(modifier = Modifier.fillMaxWidth()) {
            SubagentRows(
                children = listOf(
                    ChatSession(id = "d1b2c3d4-0000-0000-0000-000000000000", title = "资料检索", assistantId = "a1"),
                    ChatSession(id = "e5f6a7b8-0000-0000-0000-000000000000", title = "长文摘要", assistantId = "a1"),
                ),
                runningIds = setOf("d1b2c3d4-0000-0000-0000-000000000000"),
                onOpen = {},
            )
        }
    }
}
