package com.mine.mio.feature.datadetails

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.MioCircularProgressIndicator
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.model.AssistantUsage
import com.mine.mio.core.model.StorageStats
import com.mine.mio.feature.datadetails.component.OrphanCleanConfirmDialog
import com.mine.mio.feature.datadetails.component.PieSegment
import com.mine.mio.feature.datadetails.component.StorageDonutChart
import com.mine.mio.feature.datadetails.component.orphanCleanupItem
import com.mine.mio.feature.datadetails.component.storageDocumentColor
import com.mine.mio.feature.datadetails.component.storageImageColor
import com.mine.mio.feature.datadetails.component.storageTextColor
import org.koin.androidx.compose.koinViewModel

// 圆环图直径与加载态垂直留白（仅本文件使用，私有集中）
private val DataPieSize = 200.dp
private val DataLoadingPaddingV = 48.dp

@Composable
fun DataDetailsScreen(
    viewModel: DataDetailsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onAssistantUsageClick: () -> Unit = {},
    onImagesClick: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    DataDetailsScreenContent(
        uiState = uiState,
        onBack = onBack,
        onAssistantUsageClick = onAssistantUsageClick,
        onImagesClick = onImagesClick,
        onScanOrphans = viewModel::scanOrphans,
        onCleanOrphans = viewModel::cleanOrphans,
    )
}

// 主件：SettingsPage 骨架 + loading 闸，内容拆给各子件
@Composable
private fun DataDetailsScreenContent(
    uiState: DataDetailsUiState,
    onBack: () -> Unit,
    onAssistantUsageClick: () -> Unit,
    onImagesClick: () -> Unit,
    onScanOrphans: () -> Unit,
    onCleanOrphans: () -> Unit,
) {
    var confirmClean by remember { mutableStateOf(false) }
    SettingsPage(title = stringResource(R.string.datadetails_title), onBack = onBack) {
        com.mine.mio.core.designsystem.component.LoadableContent(
            loaded = !uiState.loading,
            placeholder = { DataLoadingIndicator() },
        ) {
            DataDonutSection(stats = uiState.stats)
            DataStatsGroup(
                uiState = uiState,
                onAssistantUsageClick = onAssistantUsageClick,
                onImagesClick = onImagesClick,
                onScanOrphans = onScanOrphans,
                onRequestClean = { confirmClean = true },
            )
        }
    }
    val report = uiState.scanReport
    if (confirmClean && report != null && !report.isEmpty) {
        OrphanCleanConfirmDialog(
            report = report,
            onDismiss = { confirmClean = false },
            onConfirm = {
                confirmClean = false
                onCleanOrphans()
            },
        )
    }
}

// 加载态：垂直留白居中的转圈
@Composable
private fun DataLoadingIndicator() {
    Box(Modifier.fillMaxWidth().padding(vertical = DataLoadingPaddingV), contentAlignment = Alignment.Center) {
        MioCircularProgressIndicator()
    }
}

// 圆环图：总占用挪进环心，图下不放文字
@Composable
private fun DataDonutSection(stats: StorageStats) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        StorageDonutChart(
            segments = listOf(
                PieSegment(stats.textBytes, storageTextColor()),
                PieSegment(stats.imageBytes, storageImageColor()),
                PieSegment(stats.documentBytes, storageDocumentColor()),
            ),
            centerTitle = formatBytes(stats.totalBytes),
            centerLabel = stringResource(R.string.datadetails_total_label),
            modifier = Modifier.size(DataPieSize),
        )
    }
}

// 五行统计组：文本 / 图片 / 文件 / 助手占用 / 残留文件（并入同一气泡，不另开分组）
@Composable
private fun DataStatsGroup(
    uiState: DataDetailsUiState,
    onAssistantUsageClick: () -> Unit,
    onImagesClick: () -> Unit,
    onScanOrphans: () -> Unit,
    onRequestClean: () -> Unit,
) {
    val iconPack = LocalMioIconPack.current
    val stats = uiState.stats
    val textColor = storageTextColor()
    val imageColor = storageImageColor()
    val documentColor = storageDocumentColor()
    CardGroup {
        item(
            leadingContent = { CategoryIcon(iconPack.resolve(MioIconKey.ChatText), textColor) },
            headlineContent = { Text(stringResource(R.string.datadetails_text)) },
            supportingContent = { Text(stringResource(R.string.datadetails_text_count, stats.textCharCount)) },
            trailingContent = { Text(formatBytes(stats.textBytes)) },
        )
        item(
            leadingContent = { CategoryIcon(iconPack.resolve(MioIconKey.AttachImage), imageColor) },
            onClick = onImagesClick,
            headlineContent = { Text(stringResource(R.string.datadetails_image)) },
            supportingContent = { Text(stringResource(R.string.datadetails_image_count, stats.imageCount)) },
            trailingContent = { Text(formatBytes(stats.imageBytes)) },
        )
        item(
            leadingContent = { CategoryIcon(iconPack.resolve(MioIconKey.AttachFile), documentColor) },
            headlineContent = { Text(stringResource(R.string.datadetails_document)) },
            supportingContent = { Text(stringResource(R.string.datadetails_document_count, stats.documentCount)) },
            trailingContent = { Text(formatBytes(stats.documentBytes)) },
        )
        item(
            onClick = onAssistantUsageClick,
            leadingContent = { CategoryIcon(iconPack.resolve(MioIconKey.SettingsAssistant), MaterialTheme.styleColors.colorScheme.primary) },
            headlineContent = { Text(stringResource(R.string.datadetails_assistant_usage)) },
            supportingContent = {
                Text(stringResource(R.string.datadetails_assistant_count, stats.assistantUsages.size))
            },
        )
        orphanCleanupItem(
            scanning = uiState.scanning,
            cleaning = uiState.cleaning,
            report = uiState.scanReport,
            lastResult = uiState.lastCleanResult,
            cleanupError = uiState.cleanupError,
            onScan = onScanOrphans,
            onRequestClean = onRequestClean,
        )
    }
}

@Composable
private fun CategoryIcon(image: ImageVector, tint: Color) {
    Icon(image, contentDescription = null, modifier = Modifier.size(Dimens.iconMedium), tint = tint)
}

@Preview(showBackground = true)
@Composable
private fun DataDetailsScreenPreview() {
    MioTheme {
        val sampleStats = StorageStats(
            textBytes = 3_500_000, textCharCount = 5_200,
            imageBytes = 1_200_000, imageCount = 18,
            documentBytes = 800_000, documentCount = 7,
            assistantUsages = listOf(
                AssistantUsage("a1", "默认助手", "", 2_000_000, 700_000, 300_000),
                AssistantUsage("a2", "翻译官", "", 1_500_000, 500_000, 500_000),
            ),
        )
        DataDetailsScreenContent(DataDetailsUiState(loading = false, stats = sampleStats), {}, {}, {}, {}, {})
    }
}
