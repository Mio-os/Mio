package com.mine.minechat.feature.chat.message.parts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.parts.richtext.BodyLoadMoreRow
import com.mine.minechat.feature.chat.message.parts.richtext.MarkdownCodeBlock
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

// 工具详情弹层的两个分区件：ToolSection 分区壳 + ToolJsonSection JSON 分区（异步美化 + 分行分段）。

private val ToolJson = Json { prettyPrint = true }

// 工具详情分区壳：小标题 + 任意内容体（弹窗各分区的唯一同形容器，标题样式/间距只此一处）。
@Composable
internal fun ToolSection(title: String, content: @Composable () -> Unit) {
    Column(
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.tertiary,
        )
        content()
    }
}

// JSON 分区：参数/结果文本经 MarkdownCodeBlock 美化渲染，长按整块复制（拿整段原文）。
// 美化移出主线程（超 ToolPrettifyMaxChars 直接按原文铺）；超启用门槛时分行分段，首帧只铺第一页。
@Composable
internal fun ToolJsonSection(title: String, body: String, hazeState: HazeState? = null) {
    ToolSection(title = title) {
        val pretty by produceState<String?>(null, body) {
            value = withContext(Dispatchers.Default) {
                if (body.length > ToolPrettifyMaxChars) body else prettifyJson(body)
            }
        }
        val text = pretty
        if (text == null) {
            Text(
                text = stringResource(R.string.chat_tool_formatting),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.secondary,
            )
            return@ToolSection
        }
        val offsets = remember(text) { toolLineOffsets(text) }
        val pagingEnabled = text.length > ToolPagingEnableChars
        var pages by rememberSaveable { mutableIntStateOf(1) }
        val endLine = if (pagingEnabled) toolVisibleEnd(offsets, pages) else offsets.size - 1
        MarkdownCodeBlock(
            code = text.substring(0, offsets[endLine]),
            language = "json",
            hazeState = hazeState,
            copyText = text,
        )
        if (pagingEnabled && endLine < offsets.size - 1) {
            BodyLoadMoreRow(
                remainingBlocks = offsets.size - 1 - endLine,
                autoPrefetch = true,
                onLoad = { pages += 1 },
            )
        }
    }
}

// JSON 美化：合法 JSON → 缩进重排；否则原样返回（空体返回空串）。
private fun prettifyJson(raw: String): String =
    runCatching { ToolJson.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), Json.parseToJsonElement(raw)) }
        .getOrDefault(raw)
