package com.mine.minechat.feature.assistant

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CursorFollowTextField
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.koin.androidx.compose.koinViewModel

/**
 * 备用开场白子页（对齐 MR AssistantAlternateGreetingsPage）：
 * 每条一张卡片（标题「备用开场白 N」+ 多行输入 + 删除），FAB 添加新条目，删除走确认对话框。
 * 空列表也保留一条空卡片兜底；即时 upsert。
 * 2026-09-26 ④ B批拆包：底栏 FAB 与删除确认框各自内聚为私有子件（主件有效 66 → ~37）。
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
        bottomBar = { AltGreetingsBottomBar(onAdd = { viewModel.onAddAlternateGreeting() }) },
    ) {
        if (a != null) {
            // 空列表保留一条空卡片（对齐 MR：避免整页空白）
            val greetings = if (a.alternateGreetings.isEmpty()) listOf("") else a.alternateGreetings
            greetings.forEachIndexed { index, text ->
                GreetingCard(
                    index = index,
                    text = text,
                    canDelete = a.alternateGreetings.isNotEmpty(),
                    onTextChange = { viewModel.onAlternateGreetingChange(index, it) },
                    onDelete = { deleteIndex = index },
                )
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

/** 底部添加按钮（SettingsPage 统一骨架无 FAB 槽位，放 bottomBar 层右对齐；2026-09-26 ④ B批拆包自主件）。 */
@Composable
private fun AltGreetingsBottomBar(onAdd: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(Dimens.spacingL),
        horizontalArrangement = Arrangement.End,
    ) {
        FloatingActionButton(
            onClick = onAdd,
            containerColor = MaterialTheme.colorScheme.primaryContainer,
        ) {
            Icon(
                imageVector = AppIcons.Add,
                contentDescription = stringResource(R.string.card_greetings_add),
            )
        }
    }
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

/** 单条备用开场白卡片：标题「备用开场白 N」+ 多行输入 + 删除按钮。 */
@Composable
private fun GreetingCard(
    index: Int,
    text: String,
    canDelete: Boolean,
    onTextChange: (String) -> Unit,
    onDelete: () -> Unit,
) {
    androidx.compose.material3.Card {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.card_greetings_item_label, index + 1),
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.weight(1f))
                if (canDelete) {
                    Icon(
                        imageVector = AppIcons.Settings_Delete,
                        contentDescription = stringResource(R.string.card_greetings_delete),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .size(Dimens.iconMedium)
                            .clickable(onClick = onDelete),
                    )
                }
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
            canDelete = true,
            onTextChange = {},
            onDelete = {},
        )
    }
}
