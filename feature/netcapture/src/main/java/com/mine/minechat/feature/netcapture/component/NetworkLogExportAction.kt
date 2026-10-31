package com.mine.minechat.feature.netcapture.component

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.NetworkLogEntry
import com.mine.minechat.feature.netcapture.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// 导出文件名时间戳格式（请求体多为 JSON，扩展名恒 .json，非法 JSON 也可存）
private const val FileNamePattern = "yyyyMMdd-HHmmss"

// 缩进美化用（解析失败回退原文，导出永不因格式崩）
private val PrettyJson = Json { prettyPrint = true }

/** 导出目标：详情页顶栏那一个下载按钮，语义跟着当前页签走。 */
internal enum class ExportTarget { Request, Response }

/**
 * 详情页顶栏右上角的导出动作（唯一一个下载按钮）：
 *  - [ExportTarget.Request] → 请求体，存 `.json` 并做 JSON 美化缩进；
 *  - [ExportTarget.Response] → 响应体，存 `.txt` 原文（不美化——原文才是证据）。
 *
 * 无对应正文时按钮禁用；回执走 sheet 内统一的 AppSnackbar（失败 = Error、截断 = 提示不完整）。
 */
@Composable
internal fun NetworkLogExportAction(
    entry: NetworkLogEntry,
    target: ExportTarget,
    snackbarState: AppSnackbarState,
) {
    val body = if (target == ExportTarget.Request) entry.requestBody else entry.responseBody
    val launch = when (target) {
        ExportTarget.Request -> rememberRequestBodyExport(entry = entry, snackbarState = snackbarState)
        ExportTarget.Response -> rememberResponseBodyExport(entry = entry, snackbarState = snackbarState)
    }
    IconButton(onClick = launch, enabled = !body.isNullOrBlank()) {
        Icon(
            imageVector = AppIcons.Netcapture_Export,
            contentDescription = stringResource(
                if (target == ExportTarget.Request) R.string.netcapture_export else R.string.netcapture_export_response_body,
            ),
            // 与列表页右上「清空」同款主色（随主题明暗变化）
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}

/** 请求体导出：SAF CreateDocument(`application/json`) → IO 线程美化 + 写盘。 */
@Composable
private fun rememberRequestBodyExport(entry: NetworkLogEntry, snackbarState: AppSnackbarState): () -> Unit =
    rememberBodyWriter(
        text = entry.requestBody,
        fileName = exportFileName(entry, prefix = "request", ext = "json"),
        truncated = entry.requestBodyTruncated,
        mime = "application/json",
        doneMessage = R.string.netcapture_export_done,
        truncatedMessage = R.string.netcapture_export_truncated,
        snackbarState = snackbarState,
        prettify = true,
    )

/** 响应体导出：SAF CreateDocument(`text/plain`) → 原文原样写盘（流式 SSE 即完整逐 chunk 原文）。 */
@Composable
private fun rememberResponseBodyExport(entry: NetworkLogEntry, snackbarState: AppSnackbarState): () -> Unit =
    rememberBodyWriter(
        text = entry.responseBody,
        fileName = exportFileName(entry, prefix = "response", ext = "txt"),
        truncated = entry.responseBodyTruncated,
        mime = "text/plain",
        doneMessage = R.string.netcapture_export_response_done,
        truncatedMessage = R.string.netcapture_export_response_truncated,
        snackbarState = snackbarState,
        prettify = false,
    )

/**
 * 导出机（两个目标共用）：SAF CreateDocument → IO 线程美化/写盘 → snackbar 回执。
 * [text] 取调用时最新值（详情页随响应体增量刷新，导出拿到的永远是当前看到的那份）。
 */
@Composable
private fun rememberBodyWriter(
    text: String?,
    fileName: String,
    truncated: Boolean,
    mime: String,
    doneMessage: Int,
    truncatedMessage: Int,
    snackbarState: AppSnackbarState,
    prettify: Boolean,
): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(mime),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult // 用户取消
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                // 美化（1M 字符级 parse + 缩进重排）必须也在 IO：原先在 launcher 回调里同步跑主线程
                val payload = if (prettify) prettifyJson(text) else text.orEmpty()
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use {
                        it.write(payload.toByteArray(Charsets.UTF_8))
                    } ?: error("no stream")
                }.isSuccess
            }
            val msg = when {
                !ok -> context.getString(R.string.netcapture_export_failed)
                truncated -> context.getString(truncatedMessage)
                else -> context.getString(doneMessage)
            }
            snackbarState.show(msg, if (ok) AppSnackbarType.Success else AppSnackbarType.Error)
        }
    }
    return { launcher.launch(fileName) }
}

/** 请求体美化：合法 JSON → 缩进重排；否则原样返回（空体返回空串）。 */
private fun prettifyJson(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    return runCatching {
        PrettyJson.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(raw))
    }.getOrDefault(raw)
}

/** 建议文件名：`request-<抓取时刻>.json` / `response-<抓取时刻>.txt`（SAF 里用户仍可改名/改位置）。 */
private fun exportFileName(entry: NetworkLogEntry, prefix: String, ext: String): String {
    val stamp = SimpleDateFormat(FileNamePattern, Locale.US).format(Date(entry.timestamp))
    return "$prefix-$stamp.$ext"
}

@Preview(showBackground = true)
@Composable
private fun NetworkLogExportActionPreview() {
    MineChatTheme {
        NetworkLogExportAction(
            entry = NetworkLogEntry(
                id = "1",
                timestamp = System.currentTimeMillis(),
                method = "POST",
                url = "https://api.deepseek.com/chat/completions",
                requestBody = """{"model":"deepseek-chat","stream":true}""",
            ),
            target = ExportTarget.Request,
            snackbarState = rememberAppSnackbarState(),
        )
    }
}