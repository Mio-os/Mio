package com.mine.minechat.feature.logcat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.logcat.component.CrashReportList
import com.mine.minechat.feature.logcat.component.CrashStackCard
import org.koin.androidx.compose.koinViewModel
import java.io.File

/**
 * 崩溃兜底调试页（安全模式）：MainActivity 检出上次崩溃标记时直接承载本页、不进正常导航。
 * 内容：常开日志开关（开启后下次启动即自动录制 logcat）+ 最新崩溃堆栈 + 留档记录（导出/删除）
 * + 「正常进入应用」（清标记后由 Activity recreate 回正常导航）。
 * 顶栏返回 = 正常进入；系统返回手势 = 退出且保留标记（下次启动仍进本页，证据不丢）。
 */
@Composable
fun CrashFallbackScreen(
    viewModel: CrashFallbackViewModel = koinViewModel(),
    onEnterApp: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarState = rememberAppSnackbarState()
    val context = LocalContext.current
    // SAF 导出：三类文件复用同一个 launcher，pending 记录本次导出目标；
    // 双回音（2026-10-02 回音统一）：写结果由 Store 经 VM onResult 回吐——原先成与败都静默
    var pendingExport by remember { mutableStateOf<File?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        val file = pendingExport
        pendingExport = null
        val echo = { ok: Boolean ->
            snackbarState.show(
                context.getString(
                    if (ok) R.string.crash_export_success else R.string.crash_export_failed,
                ),
                if (ok) AppSnackbarType.Success else AppSnackbarType.Error,
            )
        }
        if (uri != null && file != null) {
            viewModel.onExportUriReceived(uri, file, echo)
        } else {
            echo(false)
        }
    }

    // SettingsPage 骨架无 snackbar 槽 → Box 外包 + 底部对齐 overlay host（不违骨架规矩）
    Box(Modifier.fillMaxSize()) {
        CrashFallbackContent(
            uiState = uiState,
            onBack = onEnterApp,
            onAutoLogToggle = viewModel::onAutoLogToggle,
            onDeleteReport = viewModel::onDeleteReport,
            onExportReportFile = { id, kind ->
                viewModel.fileFor(id, kind)?.let { file ->
                    pendingExport = file
                    exportLauncher.launch(file.name)
                }
            },
            onEnterApp = onEnterApp,
        )
        AppSnackbarHost(snackbarState, modifier = Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun CrashFallbackContent(
    uiState: CrashFallbackUiState,
    onBack: () -> Unit,
    onAutoLogToggle: (Boolean) -> Unit,
    onDeleteReport: (String) -> Unit,
    onExportReportFile: (String, CrashExportKind) -> Unit,
    onEnterApp: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.crash_fallback_title),
        onBack = onBack,
    ) {
        CardGroup(title = { Text(stringResource(R.string.crash_debug_group)) }) {
            item(
                headlineContent = { Text(stringResource(R.string.crash_autolog)) },
                supportingContent = { Text(stringResource(R.string.crash_autolog_desc)) },
                trailingContent = {
                    Switch(checked = uiState.autoLogEnabled, onCheckedChange = onAutoLogToggle)
                },
            )
        }
        CrashStackCard(stack = uiState.latestStack)
        CrashReportList(
            reports = uiState.reports,
            onDelete = onDeleteReport,
            onExportFile = onExportReportFile,
        )
        Button(onClick = onEnterApp, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.crash_enter_app))
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun CrashFallbackPreview() {
    MineChatTheme {
        CrashFallbackContent(
            uiState = CrashFallbackUiState(
                autoLogEnabled = true,
                reports = listOf(
                    CrashReport(id = "20260910-001530", hasSessionLog = true, hasDumpLog = true),
                    CrashReport(id = "20260909-235959", hasSessionLog = false, hasDumpLog = true),
                ),
                latestStack = "java.lang.IllegalStateException: 示例崩溃\n" +
                    "\tat com.mine.minechat.feature.chat.ChatViewModel.send(ChatViewModel.kt:42)",
            ),
            onBack = {},
            onAutoLogToggle = {},
            onDeleteReport = {},
            onExportReportFile = { _, _ -> },
            onEnterApp = {},
        )
    }
}
