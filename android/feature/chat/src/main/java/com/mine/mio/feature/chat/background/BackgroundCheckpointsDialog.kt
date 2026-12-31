package com.mine.mio.feature.chat.background

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.mine.mio.core.designsystem.component.AppDialogInsetSurface
import com.mine.mio.core.designsystem.component.MioTextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.R as DesignR
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.model.RestoreCheckpointResult
import com.mine.mio.core.model.WorkspaceCheckpoint
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.launch
import com.mine.mio.core.designsystem.component.MioAlertDialog
import com.mine.mio.core.designsystem.theme.mioSpacing

private val CheckpointRowCorner = 12.dp
private val CheckpointRowPadH = 12.dp
private val CheckpointRowPadV = 10.dp

// 后台中心二级弹窗：回合代码快照列表 + 二次确认回滚（后端回滚前自动拍 pre_restore 安全备份）。
@Composable
internal fun BackgroundCheckpointsDialog(
    checkpoints: List<WorkspaceCheckpoint>,
    onRestore: suspend (WorkspaceCheckpoint) -> Result<RestoreCheckpointResult>,
    onDismiss: () -> Unit,
) {
    var confirmTarget by remember { mutableStateOf<WorkspaceCheckpoint?>(null) }
    var restoring by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    val scope = rememberCoroutineScope()

    BackgroundDialogScaffold(title = "回合代码快照", onDismiss = onDismiss) {
        feedback?.let { (ok, msg) ->
            Text(
                text = msg,
                style = MaterialTheme.typography.bodySmall,
                color = if (ok) MaterialTheme.textColors.success else MaterialTheme.textColors.danger,
                modifier = Modifier.padding(bottom = MaterialTheme.mioSpacing.s),
            )
        }
        if (checkpoints.isEmpty()) {
            EmptyLine(stringResource(DesignR.string.common_empty))
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s)) {
                checkpoints.forEach { cp ->
                    CheckpointRow(
                        checkpoint = cp,
                        enabled = !restoring,
                        onRestoreClick = { confirmTarget = cp },
                    )
                }
            }
        }
    }

    confirmTarget?.let { target ->
        MioAlertDialog(
            onDismissRequest = { if (!restoring) confirmTarget = null },
            title = { Text("回滚工作区到此代码快照？") },
            text = {
                Text(
                    text = "确定将工作区恢复到「${target.label.ifBlank { target.triggerTool }}」（#${target.step} · ${target.commitHash.take(7)}）？系统会在回滚前自动备份当前状态的安全快照。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                MioTextButton(
                    enabled = !restoring,
                    onClick = {
                        scope.launch {
                            restoring = true
                            try {
                                val res = runSuspendCatching { onRestore(target) }
                                    .fold(onSuccess = { it }, onFailure = { Result.failure(it) })
                                confirmTarget = null
                                res.onSuccess { r ->
                                    feedback = true to "已回滚 ${r.restoredFiles} 个文件（清理 ${r.removedFiles} 个新增文件），已自动备份回滚前快照"
                                }.onFailure { err ->
                                    MineLog.w("CheckpointsDialog", "回滚快照失败", err)
                                    feedback = false to (err.message ?: "回滚失败")
                                }
                            } finally {
                                restoring = false
                            }
                        }
                    },
                ) {
                    Text(
                        text = if (restoring) "回滚中…" else "确认回滚",
                        color = MaterialTheme.textColors.danger,
                    )
                }
            },
            dismissButton = {
                MioTextButton(enabled = !restoring, onClick = { confirmTarget = null }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun CheckpointRow(
    checkpoint: WorkspaceCheckpoint,
    enabled: Boolean,
    onRestoreClick: () -> Unit,
) {
    AppDialogInsetSurface(
        shape = com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit.current.shapes.shapeFor(CheckpointRowCorner),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CheckpointRowPadH, vertical = CheckpointRowPadV),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
            ) {
                Text(
                    text = "#${checkpoint.step} · ${checkpoint.label.ifBlank { checkpoint.triggerTool }}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.textColors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = buildString {
                    append("${checkpoint.fileCount} 个文件")
                    if (checkpoint.commitHash.isNotBlank()) append(" · ${checkpoint.commitHash.take(7)}")
                    if (checkpoint.createdAt > 0L) append(" · ${formatTime(checkpoint.createdAt)}")
                }
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = MaterialTheme.mioCodeFontFamily,
                    color = MaterialTheme.textColors.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            MioTextButton(onClick = onRestoreClick, enabled = enabled) {
                Text("回滚")
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun BackgroundCheckpointsDialogPreview() {
    MioTheme {
        CheckpointRow(
            checkpoint = WorkspaceCheckpoint(
                id = "cp-1",
                sessionId = "s-1",
                workspaceId = "ws-1",
                workspaceRoot = "/repo",
                step = 3,
                triggerTool = "write_file",
                label = "写入 Main.kt 前快照",
                commitHash = "abc123456",
                fileCount = 8,
                createdAt = 1_765_000_000_000L,
            ),
            enabled = true,
            onRestoreClick = {},
        )
    }
}
