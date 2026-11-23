package com.mine.mio.feature.datadetails.component

import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.repository.OrphanCategory
import com.mine.mio.core.domain.repository.OrphanCategoryReport
import com.mine.mio.core.domain.repository.OrphanCleanResult
import com.mine.mio.core.domain.repository.OrphanScanReport
import com.mine.mio.feature.datadetails.R
import com.mine.mio.feature.datadetails.formatBytes

// 数据详情页「存储清理」分区：手动扫描无关联硬连接残留，列出分类与体积，用户二次确认后一键清理。
@Composable
internal fun StorageCleanupSection(
    scanning: Boolean,
    cleaning: Boolean,
    report: OrphanScanReport?,
    lastResult: OrphanCleanResult?,
    onScan: () -> Unit,
    onClean: () -> Unit,
) {
    var confirmClean by remember { mutableStateOf(false) }

    CardGroup(title = { Text(stringResource(R.string.datadetails_cleanup_section)) }) {
        item(
            onClick = if (scanning || cleaning) null else onScan,
            headlineContent = {
                Text(
                    stringResource(
                        when {
                            scanning -> R.string.datadetails_cleanup_scanning
                            cleaning -> R.string.datadetails_cleanup_cleaning
                            report == null -> R.string.datadetails_cleanup_scan_action
                            else -> R.string.datadetails_cleanup_rescan_action
                        },
                    ),
                )
            },
            supportingContent = {
                Text(cleanupSummaryText(report, lastResult))
            },
            trailingContent = if (scanning || cleaning) {
                { CircularProgressIndicator(modifier = Modifier.size(Dimens.iconMedium)) }
            } else null,
        )
        if (report != null && !report.isEmpty && !scanning && !cleaning) {
            report.categories.forEach { cat ->
                item(
                    headlineContent = { Text(cat.category.title) },
                    supportingContent = { Text(stringResource(R.string.datadetails_cleanup_item_count, cat.itemCount)) },
                    trailingContent = { Text(formatBytes(cat.bytes)) },
                )
            }
            item(
                onClick = { confirmClean = true },
                headlineContent = {
                    Text(
                        text = stringResource(
                            R.string.datadetails_cleanup_clean_action,
                            report.totalCount,
                            formatBytes(report.totalBytes),
                        ),
                        color = MaterialTheme.colorScheme.error,
                    )
                },
            )
        }
    }

    if (confirmClean && report != null) {
        ConfirmDeleteDialog(
            title = stringResource(R.string.datadetails_cleanup_confirm_title),
            message = stringResource(
                R.string.datadetails_cleanup_confirm_message,
                report.totalCount,
                formatBytes(report.totalBytes),
            ),
            onDismiss = { confirmClean = false },
            onConfirm = {
                confirmClean = false
                onClean()
            },
        )
    }
}

@Composable
private fun cleanupSummaryText(report: OrphanScanReport?, lastResult: OrphanCleanResult?): String = when {
    lastResult != null -> stringResource(
        R.string.datadetails_cleanup_done,
        lastResult.deletedItems,
        formatBytes(lastResult.freedBytes),
    )
    report == null -> stringResource(R.string.datadetails_cleanup_scan_hint)
    report.isEmpty -> stringResource(R.string.datadetails_cleanup_clean_state)
    else -> stringResource(R.string.datadetails_cleanup_found, report.totalCount, formatBytes(report.totalBytes))
}

@Preview(showBackground = true)
@Composable
private fun StorageCleanupSectionPreview() {
    MioTheme {
        StorageCleanupSection(
            scanning = false,
            cleaning = false,
            report = OrphanScanReport(
                categories = listOf(
                    OrphanCategoryReport(OrphanCategory.SESSION_LOGS, 4, 240_000L),
                    OrphanCategoryReport(OrphanCategory.MEDIA_HARD_LINKS, 2, 1_500_000L),
                ),
            ),
            lastResult = null,
            onScan = {},
            onClean = {},
        )
    }
}
