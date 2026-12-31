package com.mine.mio.feature.chat.background

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.AppDialogSurface
import com.mine.mio.core.designsystem.component.FocuslessScrimDialog
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.theme.mioControls
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.tool.BackgroundJobSnapshot
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.RestoreCheckpointResult
import com.mine.mio.core.model.WorkspaceCheckpoint
import com.mine.mio.feature.chat.R
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

// 二级弹窗高度帽：列表超长在弹窗内滚动，不铺满全屏
private val dialogMaxHeight = 420.dp
private val dialogContentPadding = 20.dp

// 弹窗路由：一分区一弹窗（与顶栏共享当前会话隔离后的同一份快照，避免重复订阅或口径漂移）
@Composable
internal fun BackgroundCenterDialogHost(
    dialog: BackgroundDialog,
    children: List<ChatSession>,
    runningSubagentIds: Set<String>,
    jobs: List<BackgroundJobSnapshot>,
    checkpoints: List<WorkspaceCheckpoint> = emptyList(),
    onOpenSubagent: (String) -> Unit,
    onDeleteSubagent: (String) -> Unit,
    onCancelJob: (String) -> Unit,
    readJobOutput: suspend (String) -> String,
    onRestoreCheckpoint: suspend (WorkspaceCheckpoint) -> Result<RestoreCheckpointResult> = {
        Result.failure(UnsupportedOperationException())
    },
    onDismiss: () -> Unit,
) {
    when (dialog) {
        BackgroundDialog.Subagents -> BackgroundSubagentsDialog(
            children = children,
            runningIds = runningSubagentIds,
            onOpen = onOpenSubagent,
            onDelete = onDeleteSubagent,
            onDismiss = onDismiss,
        )
        BackgroundDialog.Jobs -> BackgroundJobsDialog(
            jobs = jobs,
            onCancel = onCancelJob,
            readOutput = readJobOutput,
            onDismiss = onDismiss,
        )
        BackgroundDialog.Checkpoints -> BackgroundCheckpointsDialog(
            checkpoints = checkpoints,
            onRestore = onRestoreCheckpoint,
            onDismiss = onDismiss,
        )
    }
}

// 弹窗壳：圆角面 + 标题行（关闭钮）+ 高度帽内容区；宽度 = 侧边栏同口径（屏宽 80%）。
// 壳 = FocuslessScrimDialog（不抢窗口焦点：键盘在场不收）；返回键由宿主 BackHandler 兜（后台中心持有弹窗态）。
@Composable
internal fun BackgroundDialogScaffold(
    title: String,
    onDismiss: () -> Unit,
    contentScrollsItself: Boolean = false,
    content: @Composable () -> Unit,
) {
    FocuslessScrimDialog(onDismiss = onDismiss) {
        AppDialogSurface(
            modifier = Modifier
                .padding(horizontal = MaterialTheme.mioBaselines.pageSideInset)
                .widthIn(min = MaterialTheme.mioBaselines.dialogMinWidth, max = MaterialTheme.mioControls.dialogMaxWidthMd)
                .fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(dialogContentPadding)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(bottom = MaterialTheme.mioSpacing.m),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    MioTextButton(onClick = onDismiss) {
                        Text(stringResource(com.mine.mio.core.contentui.R.string.chat_subagent_close))
                    }
                }
                Column(
                    modifier = Modifier
                        .heightIn(max = dialogMaxHeight)
                        .then(if (contentScrollsItself) Modifier else Modifier.verticalScroll(rememberScrollState())),
                ) {
                    content()
                }
            }
        }
    }
}

// 子代理列表已拆 BackgroundSubagentsDialog.kt（守 300 行硬门）。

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
