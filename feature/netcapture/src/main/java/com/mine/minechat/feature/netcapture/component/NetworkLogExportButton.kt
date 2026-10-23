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

/**
 * 详情弹层右上角「导出请求体」：经 SAF（[ActivityResultContracts.CreateDocument]）把当前
 * 条目的请求体存成本地 JSON 文件——沿用 logcat 导出同款机制（页面起 launcher，IO 写流）。
 *
 *  - 导出内容 = 请求体原文经 JSON 美化缩进（非法 JSON / 解析失败原样导出，保真优先）；
 *  - 无请求体（GET / 空体）→ 按钮禁用；
 *  - 采集端曾因超长截断（[NetworkLogEntry.requestBodyTruncated]）→ 导出后提示条明示不完整；
 *  - 回音走全项目统一 AppSnackbar（2026-10-02 替换系统 Toast）：失败 = Error 竖条、
 *    完成/截断 = Notice；[snackbarState] 由详情 sheet 内部宿主提供（sheet 是独立窗口层，
 *    屏幕级 host 会被盖住）。
 */
@Composable
internal fun NetworkLogExportButton(entry: NetworkLogEntry, snackbarState: AppSnackbarState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val body = entry.requestBody
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult // 用户取消
        val truncated = entry.requestBodyTruncated
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                // 美化（1M 字符级 parse + 缩进重排）必须也在 IO：原先在 launcher 回调里同步跑主线程
                val text = prettify(body)
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use {
                        it.write(text.toByteArray(Charsets.UTF_8))
                    } ?: error("no stream")
                }.isSuccess
            }
            val msg = when {
                !ok -> context.getString(R.string.netcapture_export_failed)
                truncated -> context.getString(R.string.netcapture_export_truncated)
                else -> context.getString(R.string.netcapture_export_done)
            }
            snackbarState.show(msg, if (ok) AppSnackbarType.Success else AppSnackbarType.Error)
        }
    }
    IconButton(
        onClick = { launcher.launch(exportFileName(entry)) },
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

/** 请求体美化：合法 JSON → 缩进重排；否则原样返回（空体返回空串）。 */
private fun prettify(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    return runCatching {
        PrettyJson.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(raw))
    }.getOrDefault(raw)
}

/** 建议文件名：request-<抓取时刻>.json（SAF 里用户仍可改名/改位置）。 */
private fun exportFileName(entry: NetworkLogEntry): String {
    val stamp = SimpleDateFormat(FileNamePattern, Locale.US).format(Date(entry.timestamp))
    return "request-$stamp.json"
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
