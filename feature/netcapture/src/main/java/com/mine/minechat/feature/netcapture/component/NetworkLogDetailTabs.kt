package com.mine.minechat.feature.netcapture.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.NetworkLogEntry
import com.mine.minechat.feature.netcapture.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 请求详情子页里概览 / 请求头+响应头 / 请求体三页的内容与行级排版子件（**响应体页在
 * NetworkLogResponseTab.kt**），由 NetworkLogDetailContent 的页签分发按页渲染。
 *
 * 三页各自滚动、底部留 `segmentTabClearance` 避让悬浮页签条（原弹层形态已删除）。
 */

// ── 页签内容私有尺寸（对齐 MR LogPage 详情区）──
private val SheetContentSideInset = 16.dp
private val SheetContentTopInset = 0.dp
private val SheetOverviewSpacing = 12.dp
private val SheetHeaderSpacing = 8.dp
private val SheetHeaderItemVertical = 2.dp
private val SheetHeaderDividerVertical = 4.dp

/** 请求体提示条（截断 / 原文超限）与正文之间的间距。 */
private val BodyNoticeSpacing = 8.dp

/** 解析失败时原文最多铺多少字符（超长只铺头部并提示导出——拒「百万字符进一个 Text」）。 */
private const val RawBodyDisplayMaxChars = 200_000

/** 概览：时间 / URL / 方法 / 状态码 / 耗时 / 错误（可选中复制，等宽字体）。 */
@Composable
internal fun OverviewContent(entry: NetworkLogEntry) {
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault()) }
    SelectionContainer {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = SheetContentSideInset,
                    end = SheetContentSideInset,
                    top = SheetContentTopInset,
                    bottom = Dimens.segmentTabClearance,
                ),
            verticalArrangement = Arrangement.spacedBy(SheetOverviewSpacing),
        ) {
            DetailSection(stringResource(R.string.netcapture_label_time), dateFormat.format(Date(entry.timestamp)))
            DetailSection(stringResource(R.string.netcapture_label_url), entry.url)
            DetailSection(stringResource(R.string.netcapture_label_method), entry.method)
            entry.responseCode?.let {
                DetailSection(stringResource(R.string.netcapture_label_status), it.toString())
            }
            entry.durationMs?.let {
                DetailSection(stringResource(R.string.netcapture_label_duration), stringResource(R.string.netcapture_duration, it))
            }
            entry.error?.let { DetailSection(stringResource(R.string.netcapture_label_error), it) }
        }
    }
}

/** 请求头 + 响应头两分区（敏感头已在采集端打码）；两侧都空时显示占位提示。 */
@Composable
internal fun HeadersContent(requestHeaders: Map<String, String>, responseHeaders: Map<String, String>) {
    val hasRequest = requestHeaders.isNotEmpty()
    val hasResponse = responseHeaders.isNotEmpty()
    if (!hasRequest && !hasResponse) {
        SheetEmptyHint(hint = stringResource(R.string.netcapture_empty_headers))
        return
    }
    SelectionContainer {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = SheetContentSideInset,
                    end = SheetContentSideInset,
                    top = SheetContentTopInset,
                    bottom = Dimens.segmentTabClearance,
                ),
            verticalArrangement = Arrangement.spacedBy(SheetHeaderSpacing),
        ) {
            if (hasRequest) {
                Text(
                    text = stringResource(R.string.netcapture_request_headers),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                requestHeaders.forEach { (key, value) -> HeaderItem(key = key, value = value) }
            }
            if (hasResponse) {
                if (hasRequest) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = SheetHeaderDividerVertical))
                }
                Text(
                    text = stringResource(R.string.netcapture_response_headers),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                responseHeaders.forEach { (key, value) -> HeaderItem(key = key, value = value) }
            }
        }
    }
}

/**
 * 请求体：后台解析（`Dispatchers.Default`，1M 字符实测几十毫秒）→ JSON 分页树（默认展开前两层）；
 * 解析失败 / 采集端已截断 → 等宽纯文本（原文超 [RawBodyDisplayMaxChars] 只铺头部并提示导出）。
 * 截断条目在树/原文上方挂一条明示——此前「树突然变原文」没有任何解释。
 */
@Composable
internal fun BodyContent(body: String?, emptyHint: String, truncated: Boolean = false) {
    if (body.isNullOrBlank()) {
        SheetEmptyHint(hint = emptyHint)
        return
    }
    // 解析放后台：冷组合不再在主线程同步付「1M 字符 parse」，且解析期先给占位
    val parsed by produceState<Result<JsonElement>?>(null, body) {
        value = withContext(Dispatchers.Default) { runCatching { Json.parseToJsonElement(body) } }
    }
    val jsonElement = parsed?.getOrNull()
    SelectionContainer {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = SheetContentSideInset,
                    end = SheetContentSideInset,
                    top = SheetContentTopInset,
                    bottom = Dimens.segmentTabClearance,
                ),
        ) {
            if (truncated) {
                Text(
                    text = stringResource(
                        R.string.netcapture_body_truncated,
                        NetworkLogEntry.REQUEST_BODY_MAX_CHARS / 10_000,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = BodyNoticeSpacing),
                )
            }
            when {
                parsed == null -> Text(
                    text = stringResource(R.string.netcapture_body_parsing),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                jsonElement != null -> JsonTree(
                    json = jsonElement,
                    initialExpandLevel = 2,
                    stateKey = "${body.length}:${body.hashCode()}",
                )
                else -> RawBodyText(body)
            }
        }
    }
}

/** 解析失败（或已截断）时的原文兜底：超长只铺头部，避免百万字符进一个 Text。 */
@Composable
private fun RawBodyText(body: String) {
    val shown = body.take(RawBodyDisplayMaxChars)
    Text(text = shown, fontFamily = FontFamily.Monospace)
    if (shown.length < body.length) {
        Text(
            text = stringResource(R.string.netcapture_body_raw_capped, RawBodyDisplayMaxChars / 10_000),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = BodyNoticeSpacing),
        )
    }
}

/** 弹层空态：居中一句 outline 色提示（对齐 MR EmptyPage）。 */
@Composable
internal fun SheetEmptyHint(hint: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = hint,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.outline,
        )
    }
}

/** 概览一行：labelSmall 次级标签 + 等宽正文。 */
@Composable
private fun DetailSection(label: String, value: String) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
        )
    }
}

/** 头部一条：primary 色 key + 等宽 value。 */
@Composable
private fun HeaderItem(key: String, value: String) {
    Column(modifier = Modifier.padding(vertical = SheetHeaderItemVertical)) {
        Text(
            text = key,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun NetworkLogDetailTabsPreview() {
    MineChatTheme {
        OverviewContent(
            entry = NetworkLogEntry(
                id = "1",
                timestamp = System.currentTimeMillis(),
                method = "POST",
                url = "https://api.deepseek.com/chat/completions",
                requestHeaders = mapOf(
                    "Authorization" to "Bearer ••••cdef",
                    "Content-Type" to "application/json",
                ),
                requestBody = """{"model":"deepseek-chat","stream":true,"messages":[{"role":"user","content":"你好"}]}""",
                responseCode = 200,
                responseHeaders = mapOf("Content-Type" to "text/event-stream"),
                durationMs = 1234,
            ),
        )
    }
}
