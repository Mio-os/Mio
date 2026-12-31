package com.mine.mio.feature.logcat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.logcat.component.CrashReportList
import com.mine.mio.feature.logcat.component.CrashStackCard
import org.koin.androidx.compose.koinViewModel
import java.io.File
import com.mine.mio.core.designsystem.component.MioSwitch
import com.mine.mio.core.designsystem.component.MioButton

// 崩溃兜底调试页（安全模式）：MainActivity 检出上次崩溃标记时承载本页、不进正常导航
// 内容：常开日志开关 + 最新崩溃堆栈 + 留档记录（导出/删除）+「正常进入应用」
@Composable
fun CrashFallbackScreen(
    viewModel: CrashFallbackViewModel = koinViewModel(),
    onEnterApp: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarState = rememberAppSnackbarState()
    val context = LocalContext.current
    // SAF 导出：三类文件复用同一 launcher，用 rememberSaveable 存路径防止系统选择期间重建 Activity 丢目标
    var pendingExportPath by rememberSaveable { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        val path = pendingExportPath
        pendingExportPath = null
        if (uri == null) return@rememberLauncherForActivityResult
        val echo = { ok: Boolean ->
            snackbarState.show(
                context.getString(
                    if (ok) R.string.crash_export_success else R.string.crash_export_failed,
                ),
                if (ok) AppSnackbarType.Success else AppSnackbarType.Error,
            )
        }
        val file = path?.let(::File)?.takeIf { it.exists() }
        if (file != null) {
            viewModel.onExportUriReceived(uri, file, echo)
        } else {
            echo(false)
        }
    }

    // 提示条走全局单宿主（app 根层 AppSnackbarRoot）
    CrashFallbackContent(
        uiState = uiState,
        onBack = onEnterApp,
        onAutoLogToggle = viewModel::onAutoLogToggle,
        onDeleteReport = viewModel::onDeleteReport,
        onExportReportFile = { id, kind ->
            viewModel.fileFor(id, kind)?.let { file ->
                pendingExportPath = file.absolutePath
                exportLauncher.launch(file.name)
            }
        },
        onEnterApp = onEnterApp,
    )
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
                    MioSwitch(checked = uiState.autoLogEnabled, onCheckedChange = onAutoLogToggle)
                },
            )
        }
        CrashStackCard(stack = uiState.latestStack)
        CrashReportList(
            reports = uiState.reports,
            onDelete = onDeleteReport,
            onExportFile = onExportReportFile,
        )
        MioButton(onClick = onEnterApp, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.crash_enter_app))
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun CrashFallbackPreview() {
    MioTheme {
        CrashFallbackContent(
            uiState = CrashFallbackUiState(
                autoLogEnabled = true,
                reports = listOf(
                    CrashReport(id = "20260910-001530", hasSessionLog = true, hasDumpLog = true),
                    CrashReport(id = "20260909-235959", hasSessionLog = false, hasDumpLog = true),
                ),
                latestStack = "java.lang.IllegalStateException: 示例崩溃\n" +
                    "\tat com.mine.mio.feature.chat.ChatViewModel.send(ChatViewModel.kt:42)",
            ),
            onBack = {},
            onAutoLogToggle = {},
            onDeleteReport = {},
            onExportReportFile = { _, _ -> },
            onEnterApp = {},
        )
    }
}
