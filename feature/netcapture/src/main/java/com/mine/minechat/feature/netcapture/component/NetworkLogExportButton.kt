package com.mine.minechat.feature.netcapture.component

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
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

// 响应体页签「导出」文字钮里的图标尺寸（TextButton 自带 8dp 前后内距）
private val ExportIconSize = 18.dp

// 缩进美化用（解析失败回退原文，导出永不因格式崩）
private val PrettyJson = Json { prettyPrint = true }

/**
 * 详情弹层右上角「导出请求体」：经 SAF（[ActivityResultContracts.CreateDocument]）把当前
 * 条目的请求体存成本地 JSON 文件——沿用 logcat 导出同款机制（页面起 launcher，IO 写流）。
 *
 *  - 导出内容 = 请求体原文经 JSON 美化缩进（非法 JSON / 解析失败原样导出，保真优先）；
 *  - 无请求体（GET / 空体）→ 按钮禁用；
 *  - 采集端曾因超长截断（[NetworkLogEntry.requestBodyTruncated]）→ 导出后提示条明示不完整；
 * - 回音走全项目统一 AppSnackbar：失败 = Error 竖条、
 *    完成/截断 = Notice；[snackbarState] 由详情 sheet 内部宿主提供（sheet 是独立窗口层，
 *    屏幕级 host 会被盖住）。
 */
@Composable
internal fun NetworkLogExportButton(entry: NetworkLogEntry, snackbarState: AppSnackbarState) {
    val body = entry.requestBody
    val launch = rememberBodyWriter(
        text = body,
        fileName = exportFileName(entry, prefix = "request", ext = "json"),
        truncated = entry.requestBodyTruncated,
        mime = "application/json",
        doneMessage = R.string.netcapture_export_done,
        truncatedMessage = R.string.netcapture_export_truncated,
        snackbarState = snackbarState,
        prettify = true,
    )
    IconButton(
        onClick = launch,
        enabled = !body.isNullOrBlank(),
    ) {
        Icon(
            imageVector = AppIcons.Netcapture_Export,
            contentDescription = stringResource(R.string.netcapture_export),
            // 与列表页右上「清空」同款主色（随主题明暗变化）
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}

/**
 * 响应体页签里的「导出」文字钮：把响应体（流式 SSE 即完整原文，含每一个 chunk）存成 `.txt`。
 * 与请求体导出共用同一套 SAF + IO 写入 + snackbar 回音，只是**不美化**（原文才是要的证据）。
 */
@Composable
internal fun NetworkLogResponseExportButton(entry: NetworkLogEntry, snackbarState: AppSnackbarState) {
    val body = entry.responseBody
    val launch = rememberBodyWriter(
        text = body,
        fileName = exportFileName(entry, prefix = "response", ext = "txt"),
        truncated = entry.responseBodyTruncated,
        mime = "text/plain",
        doneMessage = R.string.netcapture_export_response_done,
        truncatedMessage = R.string.netcapture_export_response_truncated,
        snackbarState = snackbarState,
        prettify = false,
    )
    TextButton(onClick = launch, enabled = !body.isNullOrBlank()) {
        Icon(
            imageVector = AppIcons.Netcapture_Export,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(ExportIconSize),
        )
        Text(text = stringResource(R.string.netcapture_export_response))
    }
}

/**
 * 导出机（两个按钮共用）：SAF CreateDocument → IO 线程美化/写盘 → snackbar 回音。
 * [text] 取调用时最新值（详情弹层随响应体增量刷新，导出拿到的永远是当前看到的那份）。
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
private fun NetworkLogExportButtonPreview() {
    MineChatTheme {
        NetworkLogExportButton(
            entry = NetworkLogEntry(
                id = "1",
                timestamp = System.currentTimeMillis(),
                method = "POST",
                url = "https://api.deepseek.com/chat/completions",
                requestBody = """{"model":"deepseek-chat","stream":true}""",
            ),
            snackbarState = rememberAppSnackbarState(),
        )
    }
}