package com.mine.minechat.feature.chat.background

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.MemoryRunList
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.chat.R
import org.koin.androidx.compose.koinViewModel

// 二级弹窗高度帽：列表超长在弹窗内滚动，不铺满全屏
private val dialogMaxHeight = 420.dp
private val dialogContentPadding = 20.dp

// 弹窗路由：一分区一弹窗
@Composable
internal fun BackgroundCenterDialogHost(
    dialog: BackgroundDialog,
    onOpenSubagent: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    when (dialog) {
        BackgroundDialog.Subagents -> BackgroundSubagentsDialog(
            onOpen = onOpenSubagent,
            onDismiss = onDismiss,
        )
        BackgroundDialog.Jobs -> BackgroundJobsDialog(onDismiss = onDismiss)
        BackgroundDialog.Consolidation -> BackgroundConsolidationDialog(onDismiss = onDismiss)
    }
}

// 弹窗壳：圆角面 + 标题行（关闭钮）+ 高度帽内容区；宽度 = 侧边栏同口径（屏宽 80%，Dialog 默认宽度关闭）
@Composable
internal fun BackgroundDialogScaffold(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = MaterialTheme.shapes.large,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth(0.8f),
        ) {
            Column(modifier = Modifier.padding(dialogContentPadding)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(bottom = Dimens.spacingM),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.chat_subagent_close))
                    }
                }
                Column(
                    modifier = Modifier
                        .heightIn(max = dialogMaxHeight)
                        .verticalScroll(rememberScrollState()),
                ) {
                    content()
                }
            }
        }
    }
}

// 子代理列表已拆 BackgroundSubagentsDialog.kt（守 300 行硬门）。

// 沉淀弹窗：只列本会话沉淀历史（与「本会话记忆」页历史弹窗同一份 run 列表）；
// 无全局块、无状态行、无重试——重试归记忆页底部沉淀钮。
@Composable
internal fun BackgroundConsolidationDialog(onDismiss: () -> Unit) {
    val viewModel: BackgroundCenterViewModel = koinViewModel()
    val runs by viewModel.sessionRuns.collectAsStateWithLifecycle()

    BackgroundDialogScaffold(
        title = stringResource(R.string.chat_background_consolidation),
        onDismiss = onDismiss,
    ) {
        MemoryRunList(runs)
    }
}

@Composable
internal fun EmptyLine(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.textColors.secondary,
        modifier = Modifier.fillMaxWidth(),
    )
}

// 毫秒时间戳 → 月-日 时:分（状态行用途，不做相对时间）
internal fun formatTime(epochMs: Long): String =
    java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(epochMs))
