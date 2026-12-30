package com.mine.mio.feature.netcapture.component

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.AppSnackbarState
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.model.NetworkLogEntry
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.netcapture.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.mine.mio.feature.netcapture.RequestBodySession
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val EXPORT_TAG = "NetworkLogExport"

// 导出文件名时间戳格式（请求体多为 JSON，扩展名恒 .json，非法 JSON 也可存）
private const val FileNamePattern = "yyyyMMdd-HHmmss"

// 导出目标：详情页顶栏那一个下载按钮，语义跟着当前页签走
internal enum class ExportTarget { Request, Response }

// 详情页顶栏导出动作：请求体存 .json 原始字节；响应体存 .txt 原文；无正文时禁用
@Composable
internal fun NetworkLogExportAction(
    entry: NetworkLogEntry,
    target: ExportTarget,
    request: RequestBodySession,
    snackbarState: AppSnackbarState,
) {
    val response = target == ExportTarget.Response
    val enabled = if (response) !entry.responseBody.isNullOrEmpty() else entry.requestBodyBytes != null
    val launch = rememberBodyWriter(
        fileName = if (response) exportFileName(entry, "response", "txt") else exportFileName(entry, "request", "json"),
        mime = if (response) "text/plain" else "application/json",
        doneMessage = when {
            !response -> R.string.netcapture_export_done
            entry.responseBodyTruncated -> R.string.netcapture_export_response_truncated
            else -> R.string.netcapture_export_response_done
        },
        snackbarState = snackbarState,
    ) { output ->
        if (response) output.write(entry.responseBody.orEmpty().toByteArray()) else request.exportTo(output)
    }
    MioIconButton(onClick = launch, enabled = enabled) {
        Icon(
            imageVector = LocalMioIconPack.current.resolve(MioIconKey.NetcaptureExport),
            contentDescription = stringResource(
                if (target == ExportTarget.Request) R.string.netcapture_export else R.string.netcapture_export_response_body,
            ),
            // 主色图标（随主题明暗变化）
            tint = MaterialTheme.styleColors.colorScheme.primary,
        )
    }
}

@Composable
private fun rememberBodyWriter(
    fileName: String,
    mime: String,
    doneMessage: Int,
    snackbarState: AppSnackbarState,
    write: (OutputStream) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime)) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val stream = context.contentResolver.openOutputStream(uri, "wt")
                        ?: throw IOException("无法打开导出文件流")
                    stream.use(write)
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(EXPORT_TAG, "export network log body failed: uri=$uri", e)
                    false
                }
            }
            val msg = context.getString(if (ok) doneMessage else R.string.netcapture_export_failed)
            snackbarState.show(msg, if (ok) AppSnackbarType.Success else AppSnackbarType.Error)
        }
    }
    return { launcher.launch(fileName) }
}

// 建议文件名：`request-<抓取时刻>.json` / `response-<抓取时刻>.txt`
private fun exportFileName(entry: NetworkLogEntry, prefix: String, ext: String): String {
    val stamp = SimpleDateFormat(FileNamePattern, Locale.US).format(Date(entry.timestamp))
    return "$prefix-$stamp.$ext"
}

@Preview(showBackground = true)
@Composable
private fun NetworkLogExportActionPreview() {
    MioTheme {
        NetworkLogExportAction(
            entry = NetworkLogEntry(
                id = "1",
                timestamp = System.currentTimeMillis(),
                method = "POST",
                url = "https://api.deepseek.com/chat/completions",
                requestBodyBytes = 32,
            ),
            target = ExportTarget.Request,
            request = RequestBodySession("1", rememberCoroutineScope()) { error("Preview") },
            snackbarState = rememberAppSnackbarState(),
        )
    }
}