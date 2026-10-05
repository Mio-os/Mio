package com.mine.minechat.feature.logcat.component

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.logcat.CrashExportKind
import com.mine.minechat.feature.logcat.CrashReport
import com.mine.minechat.feature.logcat.R
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * 崩溃记录列表：分组气泡，每条可展开（展开面板放导出按钮组）、尾部删除。
 * 展开状态组件内部持有（纯 UI 态，不上 VM）。
 */
@Composable
internal fun CrashReportList(
    reports: List<CrashReport>,
    onDelete: (String) -> Unit,
    onExportFile: (String, CrashExportKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expandedId by remember { mutableStateOf<String?>(null) }

    CardGroup(
        modifier = modifier,
        title = { Text(stringResource(R.string.crash_history_title)) },
    ) {
        if (reports.isEmpty()) {
            item(headlineContent = { Text(stringResource(R.string.crash_empty)) })
        } else {
            reports.forEach { report ->
                expandableItem(
                    expanded = expandedId == report.id,
                    onExpandedChange = { open -> expandedId = if (open) report.id else null },
                    headlineContent = { Text(formatCrashStamp(report.id)) },
                    supportingContent = { Text(crashFileBadges(report)) },
                    trailingContent = {
                        IconButton(onClick = { onDelete(report.id) }) {
                            Icon(
                                imageVector = AppIcons.Settings_Delete,
                                contentDescription = stringResource(R.string.crash_report_delete),
                            )
                        }
                    },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = Dimens.spacingS, end = Dimens.spacingS, bottom = Dimens.spacingS),
                    ) {
                        TextButton(onClick = { onExportFile(report.id, CrashExportKind.Stack) }) {
                            Text(stringResource(R.string.crash_export_stack))
                        }
                        if (report.hasSessionLog) {
                            TextButton(onClick = { onExportFile(report.id, CrashExportKind.SessionLog) }) {
                                Text(stringResource(R.string.crash_export_session))
                            }
                        }
                        if (report.hasDumpLog) {
                            TextButton(onClick = { onExportFile(report.id, CrashExportKind.DumpLog) }) {
                                Text(stringResource(R.string.crash_export_dump))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** id（yyyyMMdd-HHmmss）→ 可读时间；解析失败回退显示原 id。 */
private fun formatCrashStamp(id: String): String = runCatching {
    val parsed = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).parse(id) ?: return id
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(parsed)
}.getOrDefault(id)

/** 文件徽标：这条留档有哪些材料（堆栈必有，会话日志/系统转储看崩溃时条件）。 */
@Composable
private fun crashFileBadges(report: CrashReport): String = buildList {
    add(stringResource(R.string.crash_badge_stack))
    if (report.hasSessionLog) add(stringResource(R.string.crash_badge_session))
    if (report.hasDumpLog) add(stringResource(R.string.crash_badge_dump))
}.joinToString(" · ")

@Preview(showBackground = true)
@Composable
private fun CrashReportListPreview() {
    MineChatTheme {
        CrashReportList(
            reports = listOf(
                CrashReport(id = "20260910-001530", hasSessionLog = true, hasDumpLog = true),
                CrashReport(id = "20260909-235959", hasSessionLog = false, hasDumpLog = true),
            ),
            onDelete = {},
            onExportFile = { _, _ -> },
            modifier = Modifier.padding(Dimens.spacingL),
        )
    }
}
