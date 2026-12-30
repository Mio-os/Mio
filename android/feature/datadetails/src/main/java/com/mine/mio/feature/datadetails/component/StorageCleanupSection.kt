package com.mine.mio.feature.datadetails.component

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.MioCircularProgressIndicator
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.repository.OrphanCategory
import com.mine.mio.core.domain.repository.OrphanCategoryReport
import com.mine.mio.core.domain.repository.OrphanCleanResult
import com.mine.mio.core.domain.repository.OrphanScanReport
import com.mine.mio.feature.datadetails.OrphanCleanupFailure
import com.mine.mio.feature.datadetails.R
import com.mine.mio.feature.datadetails.formatBytes

private val CleanupProgressSize = 20.dp
private val CleanupProgressStroke = 2.dp

// 合并进数据详情主 CardGroup 的孤儿残留行：右侧「扫描」→ 扫出残留后副标题展示数量且按钮切「删除」。
internal fun CardGroupScope.orphanCleanupItem(
    scanning: Boolean,
    cleaning: Boolean,
    report: OrphanScanReport?,
    lastResult: OrphanCleanResult?,
    cleanupError: OrphanCleanupFailure? = null,
    onScan: () -> Unit,
    onRequestClean: () -> Unit,
) {
    val busy = scanning || cleaning
    val hasOrphans = report != null && !report.isEmpty
    item(
        leadingContent = {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.Clean),
                contentDescription = null,
                modifier = Modifier.size(Dimens.iconMedium),
                tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
            )
        },
        headlineContent = { Text(stringResource(R.string.datadetails_cleanup_title)) },
        supportingContent = {
            val showError = !busy && cleanupError != null
            Text(
                text = cleanupRowSubtitle(scanning, cleaning, report, lastResult, cleanupError),
                color = if (showError) MaterialTheme.textColors.danger else MaterialTheme.textColors.secondary,
            )
        },
        trailingContent = {
            CleanupTrailingAction(
                busy = busy,
                hasOrphans = hasOrphans,
                onScan = onScan,
                onRequestClean = onRequestClean,
            )
        },
    )
}

@Composable
internal fun OrphanCleanConfirmDialog(
    report: OrphanScanReport,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    ConfirmDeleteDialog(
        title = stringResource(R.string.datadetails_cleanup_confirm_title),
        message = stringResource(
            R.string.datadetails_cleanup_confirm_message,
            report.totalCount,
            formatBytes(report.totalBytes),
        ),
        onDismiss = onDismiss,
        onConfirm = onConfirm,
    )
}

@Composable
private fun CleanupTrailingAction(
    busy: Boolean,
    hasOrphans: Boolean,
    onScan: () -> Unit,
    onRequestClean: () -> Unit,
) {
    when {
        busy -> MioCircularProgressIndicator(
            modifier = Modifier.size(CleanupProgressSize),
            strokeWidth = CleanupProgressStroke,
        )
        hasOrphans -> MioTextButton(onClick = onRequestClean) {
            Text(
                text = stringResource(R.string.datadetails_cleanup_delete_button),
                color = MaterialTheme.styleColors.colorScheme.error,
            )
        }
        else -> MioTextButton(onClick = onScan) {
            Text(stringResource(R.string.datadetails_cleanup_scan_button))
        }
    }
}

@Composable
private fun cleanupRowSubtitle(
    scanning: Boolean,
    cleaning: Boolean,
    report: OrphanScanReport?,
    lastResult: OrphanCleanResult?,
    cleanupError: OrphanCleanupFailure?,
): String = when {
    scanning -> stringResource(R.string.datadetails_cleanup_scanning)
    cleaning -> stringResource(R.string.datadetails_cleanup_cleaning)
    cleanupError != null -> {
        val base = stringResource(
            if (cleanupError.isClean) R.string.datadetails_cleanup_clean_failed else R.string.datadetails_cleanup_scan_failed,
        )
        cleanupError.detail?.let { detail ->
            stringResource(R.string.datadetails_cleanup_error_detail, base, detail)
        } ?: base
    }
    report != null && !report.isEmpty -> stringResource(
        R.string.datadetails_cleanup_found,
        report.totalCount,
        formatBytes(report.totalBytes),
    )
    lastResult != null -> stringResource(
        R.string.datadetails_cleanup_done,
        lastResult.deletedItems,
        formatBytes(lastResult.freedBytes),
    )
    report != null -> stringResource(R.string.datadetails_cleanup_empty)
    else -> stringResource(R.string.datadetails_cleanup_unscanned)
}

@Preview(showBackground = true)
@Composable
private fun OrphanCleanupItemPreview() {
    MioTheme {
        CardGroup {
            orphanCleanupItem(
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
                onRequestClean = {},
            )
        }
    }
}
