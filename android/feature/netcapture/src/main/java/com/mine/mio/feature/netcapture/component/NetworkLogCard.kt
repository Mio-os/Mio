package com.mine.mio.feature.netcapture.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.NetworkLogEntry
import com.mine.mio.feature.netcapture.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ── 请求气泡私有尺寸 ──
private val CardInnerPadding = 12.dp
private val CardLineSpacing = 4.dp
private val CardMetaSpacing = 16.dp

// 单条请求气泡：方法+时间 / URL / 状态码+耗时 / 错误行；2xx 用 primary、其余用 error、无响应即进行中
@Composable
internal fun NetworkLogCard(entry: NetworkLogEntry, onClick: () -> Unit) {
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    val shapes = LocalMioStyleKit.current.shapes
    val shape = shapes.shapeFor(shapes.mediumCorner)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), shape),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .clickable(onClick = onClick)
                .padding(CardInnerPadding),
            verticalArrangement = Arrangement.spacedBy(CardLineSpacing),
        ) {
            LogMethodTimeRow(entry = entry, timeFormat = timeFormat)
            Text(
                text = entry.url,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = MaterialTheme.mioCodeFontFamily,
                maxLines = 2,
            )
            LogMetaRow(entry = entry)
            (entry.error ?: entry.responseBodyError)?.let { error ->
                Text(
                    text = stringResource(R.string.netcapture_error_prefix, error),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.textColors.danger,
                )
            }
        }
    }
}

// 方法+时间行：方法 primary 加粗居左，时间小字灰居右
@Composable
private fun LogMethodTimeRow(entry: NetworkLogEntry, timeFormat: SimpleDateFormat) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = entry.method,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.textColors.link,
        )
        Text(
            text = timeFormat.format(Date(entry.timestamp)),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.textColors.secondary,
        )
    }
}

// 状态码+耗时行（含响应体体积：接收中/收口后定稿）
@Composable
private fun LogMetaRow(entry: NetworkLogEntry) {
    Row(horizontalArrangement = Arrangement.spacedBy(CardMetaSpacing)) {
        val code = entry.responseCode
        when {
            code != null -> Text(
                text = stringResource(R.string.netcapture_status, code),
                style = MaterialTheme.typography.labelSmall,
                color = if (code in 200..299) {
                    MaterialTheme.textColors.link
                } else {
                    MaterialTheme.textColors.danger
                },
            )
            entry.error == null -> Text(
                text = stringResource(R.string.netcapture_pending),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.textColors.secondary,
            )
        }
        entry.durationMs?.let { duration ->
            Text(
                text = stringResource(R.string.netcapture_duration, duration),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.textColors.secondary,
            )
        }
        // 响应体体积（开关开时才非 0）：接收中显示「接收中」，收口后定稿
        if (entry.responseBodyBytes > 0) {
            val size = formatByteSize(entry.responseBodyBytes)
            Text(
                text = if (entry.responseBodyDone) {
                    stringResource(R.string.netcapture_card_response_size, size)
                } else {
                    stringResource(R.string.netcapture_card_response_live, size)
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.textColors.secondary,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun NetworkLogCardPreview() {
    MioTheme {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            NetworkLogCard(
                entry = NetworkLogEntry(
                    id = "1",
                    timestamp = System.currentTimeMillis(),
                    method = "POST",
                    url = "https://api.deepseek.com/chat/completions",
                    responseCode = 200,
                    durationMs = 1234,
                ),
                onClick = {},
            )
            NetworkLogCard(
                entry = NetworkLogEntry(
                    id = "2",
                    timestamp = System.currentTimeMillis(),
                    method = "GET",
                    url = "https://api.openai.com/v1/models",
                    error = "timeout",
                    durationMs = 30000,
                ),
                onClick = {},
            )
        }
    }
}
