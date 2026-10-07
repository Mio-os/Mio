package com.mine.minechat.feature.assistant

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CursorFollowTextField
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.koin.androidx.compose.koinViewModel

/**
 * 备用开场白子页（对齐 MR AssistantAlternateGreetingsPage）：
 * 每条一张卡片（标题「备用开场白 N」+ 多行输入 + 删除，删除走确认对话框）；即时 upsert。
 * **2026-10-07 语义修正（用户拍板）**：添加入口上移顶栏右上「+」（同提供商/MCP 列表页模式，
 * 底部 FAB 退役）；空列表 = EmptyStateHint 双轴居中「暂无备用开场白，点击右上角 + 添加」——
 * 原「空列表塞一张隐形占位卡（对齐 MR 缺陷）」退役：占位卡实为隐形添加入口（打字即写真实
 * 条目），「看着像占位、实际是编辑」的混淆语义就此清除；空就是空，添加即加真条目。
 */
@Composable
fun AssistantAltGreetingsScreen(
    assistantId: String,
    viewModel: AssistantEditViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val assistant by viewModel.assistant.collectAsStateWithLifecycle()
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }

    var deleteIndex by remember { mutableStateOf<Int?>(null) }
    val a = assistant
    SettingsPage(
        title = stringResource(R.string.card_alternate_greetings),
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = { viewModel.onAddAlternateGreeting() }) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = stringResource(R.string.card_greetings_add),
                )
            }
        },
        // 空态双轴居中（ui-rules §3.8）：空 = 骨架高度有界让 EmptyStateHint 撑满，非空 = 整页滚动
        contentScrollable = a?.alternateGreetings?.isNotEmpty() == true,
    ) {
        if (a != null) {
            if (a.alternateGreetings.isEmpty()) {
                EmptyStateHint(
                    text = stringResource(R.string.card_greetings_empty),
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                a.alternateGreetings.forEachIndexed { index, text ->
                    GreetingCard(
                        index = index,
                        text = text,
                        onTextChange = { viewModel.onAlternateGreetingChange(index, it) },
                        onDelete = { deleteIndex = index },
                    )
                }
            }
        }
    }

    // 删除确认
    GreetingDeleteDialog(
        index = deleteIndex,
        onDelete = { viewModel.onDeleteAlternateGreeting(it) },
        onDismiss = { deleteIndex = null },
    )
}

/** 删除确认对话框（2026-09-26 ④ B批拆包自主件）：[index] 为 null 不渲染；确认即删除该条并关闭。 */
@Composable
private fun GreetingDeleteDialog(
    index: Int?,
    onDelete: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    index?.let { i ->
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.card_greetings_delete_title)) },
            text = { Text(stringResource(R.string.card_greetings_delete_confirm, i + 1)) },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(i)
                    onDismiss()
                }) {
                    Text(stringResource(R.string.card_greetings_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.assistant_cancel))
                }
            },
        )
    }
}

/** 单条备用开场白卡片：标题「备用开场白 N」+ 多行输入 + 删除按钮（列表非空时恒可删）。 */
@Composable
private fun GreetingCard(
    index: Int,
    text: String,
    onTextChange: (String) -> Unit,
    onDelete: () -> Unit,
) {
    Card {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.card_greetings_item_label, index + 1),
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.weight(1f))
                Icon(
                    imageVector = AppIcons.Settings_Delete,
                    contentDescription = stringResource(R.string.card_greetings_delete),
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .size(Dimens.iconMedium)
                        .clickable(onClick = onDelete),
                )
            }
            CursorFollowTextField(
                value = text,
                onValueChange = onTextChange,
                minLines = 3,
                maxLines = 8,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun GreetingCardPreview() {
    MineChatTheme {
        GreetingCard(
            index = 0,
            text = "「你终于来了。」她抬起头，放下手中的书。",
            onTextChange = {},
            onDelete = {},
        )
    }
}
