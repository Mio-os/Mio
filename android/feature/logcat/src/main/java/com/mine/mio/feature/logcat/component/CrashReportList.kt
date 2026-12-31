package com.mine.mio.feature.logcat.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.logcat.CrashExportKind
import com.mine.mio.feature.logcat.CrashReport
import com.mine.mio.feature.logcat.R
import java.text.SimpleDateFormat
import java.util.Locale
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

// 崩溃记录列表：分组气泡，每条可展开（展开面板放导出按钮组）、尾部删除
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
                        MioIconButton(onClick = { onDelete(report.id) }) {
                            Icon(
                                imageVector = LocalMioIconPack.current.resolve(MioIconKey.Delete),
                                contentDescription = stringResource(R.string.crash_report_delete),
                            )
                        }
                    },
                ) {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = MaterialTheme.mioSpacing.s, end = MaterialTheme.mioSpacing.s, bottom = MaterialTheme.mioSpacing.s),
                        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
                    ) {
                        MioTextButton(onClick = { onExportFile(report.id, CrashExportKind.Stack) }) {
                            Text(stringResource(R.string.crash_export_stack))
                        }
                        if (report.hasSessionLog) {
                            MioTextButton(onClick = { onExportFile(report.id, CrashExportKind.SessionLog) }) {
                                Text(stringResource(R.string.crash_export_session))
                            }
                        }
                        if (report.hasDumpLog) {
                            MioTextButton(onClick = { onExportFile(report.id, CrashExportKind.DumpLog) }) {
                                Text(stringResource(R.string.crash_export_dump))
                            }
                        }
                    }
                }
            }
        }
    }
}

// id（yyyyMMdd-HHmmss）→ 可读时间；解析失败回退原 id
private fun formatCrashStamp(id: String): String = runCatching {
    val parsed = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).parse(id) ?: return id
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(parsed)
}.getOrDefault(id)

// 徽标：这条留档有哪些材料（堆栈必有，其余看崩溃时条件）
@Composable
private fun crashFileBadges(report: CrashReport): String = buildList {
    add(stringResource(R.string.crash_badge_stack))
    if (report.hasSessionLog) add(stringResource(R.string.crash_badge_session))
    if (report.hasDumpLog) add(stringResource(R.string.crash_badge_dump))
}.joinToString(" · ")

@Preview(showBackground = true)
@Composable
private fun CrashReportListPreview() {
    MioTheme {
        CrashReportList(
            reports = listOf(
                CrashReport(id = "20260910-001530", hasSessionLog = true, hasDumpLog = true),
                CrashReport(id = "20260909-235959", hasSessionLog = false, hasDumpLog = true),
            ),
            onDelete = {},
            onExportFile = { _, _ -> },
            modifier = Modifier.padding(MaterialTheme.mioSpacing.l),
        )
    }
}
