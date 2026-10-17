package com.mine.minechat.feature.logcat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.component.SettingsCollapsingTopBar
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.component.rememberSettingsTopAppBarState
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.logcat.component.LogcatEmptyHint
import com.mine.minechat.feature.logcat.component.LogcatLineList
import org.koin.androidx.compose.koinViewModel

// 距底部多少行以内才自动吸底（用户上翻查看时不打扰）
private const val AutoScrollThresholdItems = 20
// 无默认名时的导出兜底文件名
private const val FallbackExportFileName = "logcat.log"

/**
 * 系统日志（LogCat）页：手动录制——右上「开始」捕获本进程 logcat（终端式实时滚动），
 * 复现完问题回来点「停止」，再点「导出」经 SAF 存成本地文件；旁边「清理」把本轮记录整体丢掉。
 * 界面与磁盘同为末尾 3000 行（性能债务 #8），故导出出来的就是屏幕上所见的那一批。
 * 页面骨架自带 verticalScroll 不适用终端列表，故自建 Scaffold + 设置页同款折叠顶栏。
 */
@Composable
fun LogcatScreen(
    viewModel: LogcatViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarState = rememberAppSnackbarState()
    val context = LocalContext.current
    // 导出双回音（2026-10-02 回音统一）：写结果由 Recorder 经 VM onResult 回吐，
    // 成功 Notice / 失败 Error 竖条——原先成与败都静默，页面无感
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        uri?.let {
            viewModel.onExportUriReceived(it) { ok ->
                snackbarState.show(
                    context.getString(
                        if (ok) R.string.logcat_export_success else R.string.logcat_export_failed,
                    ),
                    if (ok) AppSnackbarType.Success else AppSnackbarType.Error,
                )
            }
        }
    }

    LogcatContent(
        uiState = uiState,
        snackbarState = snackbarState,
        onBack = onBack,
        onStartClick = viewModel::onStartClick,
        onStopClick = viewModel::onStopClick,
        onExportClick = { fileName -> exportLauncher.launch(fileName) },
        onClearClick = viewModel::onClearClick,
    )
}

@Composable
private fun LogcatContent(
    uiState: LogcatUiState,
    snackbarState: AppSnackbarState,
    onBack: () -> Unit,
    onStartClick: () -> Unit,
    onStopClick: () -> Unit,
    onExportClick: (String) -> Unit,
    onClearClick: () -> Unit,
) {
    val topAppBarState = rememberSettingsTopAppBarState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(topAppBarState)
    val listState = rememberLazyListState()

    // 贴近底部时新行自动吸底（终端观感）；已上翻则不打扰
    LaunchedEffect(uiState.lineCount) {
        val lastIndex = uiState.lines.lastIndex
        if (lastIndex < 0) return@LaunchedEffect
        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        if (lastVisible == -1 || lastVisible >= lastIndex - AutoScrollThresholdItems) {
            listState.animateScrollToItem(lastIndex)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        snackbarHost = { AppSnackbarHost(snackbarState) },
        topBar = {
            SettingsCollapsingTopBar(
                title = stringResource(R.string.logcat_title),
                onBack = onBack,
                topAppBarState = topAppBarState,
                actions = {
                    LogcatTopBarActions(
                        phase = uiState.phase,
                        exportFileName = uiState.exportFileName,
                        onStartClick = onStartClick,
                        onStopClick = onStopClick,
                        onExportClick = onExportClick,
                        onClearClick = onClearClick,
                    )
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (uiState.lines.isEmpty()) {
                LogcatEmptyHint(
                    phase = uiState.phase,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                LogcatLineList(uiState = uiState, listState = listState)
            }
        }
    }
}

/** 右上角按钮组：未开始→开始；录制中→停止；已停止→开始（重录）+ 导出 + 清理（同网络日志页的清空按钮）。 */
@Composable
private fun LogcatTopBarActions(
    phase: LogcatPhase,
    exportFileName: String?,
    onStartClick: () -> Unit,
    onStopClick: () -> Unit,
    onExportClick: (String) -> Unit,
    onClearClick: () -> Unit,
) {
    when (phase) {
        LogcatPhase.Idle -> TextButton(onClick = onStartClick) {
            Text(stringResource(R.string.logcat_start))
        }
        LogcatPhase.Recording -> TextButton(onClick = onStopClick) {
            Text(stringResource(R.string.logcat_stop))
        }
        LogcatPhase.Stopped -> {
            TextButton(onClick = onStartClick) {
                Text(stringResource(R.string.logcat_start))
            }
            TextButton(onClick = { onExportClick(exportFileName ?: FallbackExportFileName) }) {
                Text(stringResource(R.string.logcat_export))
            }
            IconButton(onClick = onClearClick) {
                Icon(
                    imageVector = AppIcons.Clean,
                    contentDescription = stringResource(R.string.logcat_clear),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(Dimens.iconMedium),
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun LogcatPreview() {
    MineChatTheme {
        LogcatContent(
            uiState = LogcatUiState(
                phase = LogcatPhase.Recording,
                lines = listOf(
                    "09-09 21:03:44.101 12345 12345 I MineChat: 应用启动完成",
                    "09-09 21:03:44.233 12345 12390 D OkHttp: --> POST https://api.deepseek.com/chat/completions",
                    "09-09 21:03:45.871 12345 12390 W System.err: 响应缓慢 1638ms",
                    "09-09 21:03:46.002 12345 12390 E OkHttp: socket timeout",
                ),
                lineCount = 4,
                exportFileName = "logcat-20260909-210344.log",
            ),
            snackbarState = rememberAppSnackbarState(),
            onBack = {},
            onStartClick = {},
            onStopClick = {},
            onExportClick = {},
            onClearClick = {},
        )
    }
}
