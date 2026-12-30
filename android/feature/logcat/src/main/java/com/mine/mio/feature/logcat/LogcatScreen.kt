package com.mine.mio.feature.logcat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.feature.logcat.component.LogcatEmptyHint
import com.mine.mio.feature.logcat.component.LogcatLineList
import org.koin.androidx.compose.koinViewModel

// 距底部多少行以内才自动吸底（用户上翻查看时不打扰）
private const val AutoScrollThresholdItems = 20
// 无默认名时的导出兜底文件名
private const val FallbackExportFileName = "logcat.log"

// 系统日志（LogCat）页：手动录制本进程 logcat（终端式实时滚动），停止后可导出/清理
// 套公共骨架 SettingsPage（终端列表用 contentScrollable = false 关掉骨架滚动）
@Composable
fun LogcatScreen(
    viewModel: LogcatViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarState = rememberAppSnackbarState()
    val context = LocalContext.current
    // 导出结果经 VM onResult 回吐，成功/失败各弹对应提示条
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
    onBack: () -> Unit,
    onStartClick: () -> Unit,
    onStopClick: () -> Unit,
    onExportClick: (String) -> Unit,
    onClearClick: () -> Unit,
) {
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

    SettingsPage(
        title = stringResource(R.string.logcat_title),
        onBack = onBack,
        topBarActions = {
            LogcatTopBarActions(
                phase = uiState.phase,
                exportFileName = uiState.exportFileName,
                onStartClick = onStartClick,
                onStopClick = onStopClick,
                onExportClick = onExportClick,
                onClearClick = onClearClick,
            )
        },
        // 终端列表 = 自持 LazyColumn，外层禁再套 verticalScroll（同向嵌套滚动必崩）
        contentScrollable = false,
    ) {
        if (uiState.lines.isEmpty()) {
            // 空态提示：复用公共 EmptyStateHint（双轴居中 + 嵌套滚动推收大标题）
            LogcatEmptyHint(phase = uiState.phase, modifier = Modifier.fillMaxSize())
        } else {
            LogcatLineList(uiState = uiState, listState = listState)
        }
    }
}

// 右上角按钮组：未开始→开始；录制中→停止；已停止→重录 + 导出 + 清理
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
        LogcatPhase.Idle -> MioTextButton(onClick = onStartClick) {
            Text(stringResource(R.string.logcat_start))
        }
        LogcatPhase.Recording -> MioTextButton(onClick = onStopClick) {
            Text(stringResource(R.string.logcat_stop))
        }
        LogcatPhase.Stopped -> {
            MioTextButton(onClick = onStartClick) {
                Text(stringResource(R.string.logcat_start))
            }
            MioTextButton(onClick = { onExportClick(exportFileName ?: FallbackExportFileName) }) {
                Text(stringResource(R.string.logcat_export))
            }
            MioIconButton(onClick = onClearClick) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Clean),
                    contentDescription = stringResource(R.string.logcat_clear),
                    tint = MaterialTheme.styleColors.colorScheme.primary,
                    modifier = Modifier.size(Dimens.iconMedium),
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun LogcatPreview() {
    MioTheme {
        LogcatContent(
            uiState = LogcatUiState(
                phase = LogcatPhase.Recording,
                lines = listOf(
                    "09-09 21:03:44.101 12345 12345 I Mio: 应用启动完成",
                    "09-09 21:03:44.233 12345 12390 D OkHttp: --> POST https://api.deepseek.com/chat/completions",
                    "09-09 21:03:45.871 12345 12390 W System.err: 响应缓慢 1638ms",
                    "09-09 21:03:46.002 12345 12390 E OkHttp: socket timeout",
                ),
                lineCount = 4,
                exportFileName = "logcat-20260909-210344.log",
            ),
            onBack = {},
            onStartClick = {},
            onStopClick = {},
            onExportClick = {},
            onClearClick = {},
        )
    }
}
