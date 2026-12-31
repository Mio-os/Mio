package com.mine.mio.feature.chat.history

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.prepareJson
import com.mine.mio.core.contentui.render.LocalBodyStreaming
import com.mine.mio.core.contentui.render.MarkdownCodeBlock
import com.mine.mio.core.designsystem.component.CardGroupSkeleton
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.SheetDetailSection
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.session.HistoryLine
import com.mine.mio.core.domain.session.TraceActor
import com.mine.mio.core.domain.session.TraceInspection
import com.mine.mio.core.domain.session.TraceRawEvent
import com.mine.mio.core.domain.session.TraceRecord
import com.mine.mio.core.domain.session.field
import com.mine.mio.core.domain.session.number
import com.mine.mio.core.model.session.SessionEvent
import com.mine.mio.feature.chat.message.parts.richtext.ChatContentEnvironment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

private const val SyncJsonFormatThreshold = 4_000
private const val TraceRawExpandMillis = 200
private val DetailCardCorner = 20.dp
private val DetailCardPadH = 16.dp
private val DetailCardPadV = 14.dp
private val ChevronSize = 16.dp

@Composable
internal fun TraceOverviewContent(
    record: TraceRecord,
    inspection: TraceInspection?,
    onCopy: (String) -> Unit,
) {
    when {
        record.isRequestRecord() -> RequestOverviewSections(record, inspection, onCopy)
        record.isToolRecord() -> ToolOverviewSections(record, inspection, onCopy)
        else -> GenericOverviewSections(record, inspection, onCopy)
    }
    RawEventsCard(inspection?.rawEvents, onCopy)
}

@Composable
private fun RequestOverviewSections(
    record: TraceRecord,
    inspection: TraceInspection?,
    onCopy: (String) -> Unit,
) {
    val start = record.line.event
    val end = record.requestEndEvent()
    val status = record.resolvedStatus()
    val errorText = inspection?.errorDetail ?: end?.field("error")
    val input = end?.number("input")
    val output = end?.number("output")
    val totalTok = if (input != null || output != null) (input ?: 0L) + (output ?: 0L) else null

    MetricStripCard(
        first = "首字延迟" to formatDuration(record.resolvedFirstMs()),
        second = "总耗时" to formatDuration(record.resolvedDurationMs()),
        third = "Token" to formatCompactTokens(totalTok),
    )

    val rows = buildList {
        start.field("model")?.let { add("模型" to it) }
        start.field("provider")?.let { add("提供商" to it) }
        val statusCode = end?.field("statusCode")
        add("状态" to listOfNotNull(stateName(status), statusCode).joinToString(" · "))
        add("发起时间" to formatExactDateTime(start.ts))
        val pos = listOfNotNull(start.field("step")?.let { "步骤 $it" }, start.field("attempt")?.let { "第 $it 次" }).joinToString(" · ")
        if (pos.isNotEmpty()) add("位置" to pos)
        end?.number("decodeMs")?.let { add("解码耗时" to formatDuration(it)) }
        record.resolvedDecodeSpeed()?.let { add("输出速度" to formatSpeed(it)) }
        if (input != null || output != null) {
            add("输入 / 输出" to "${formatInt(input)} / ${formatInt(output)}")
        }
        val cacheRead = end?.number("cacheRead")
        if (cacheRead != null && cacheRead > 0L) {
            val pct = input?.takeIf { it > 0L }?.let { " (${formatPercent(cacheRead.toDouble() / it)})" }.orEmpty()
            add("缓存读取" to "${formatInt(cacheRead)}$pct")
        }
        val cacheWrite = end?.number("cacheWrite")
        if (cacheWrite != null && cacheWrite > 0L) add("缓存写入" to formatInt(cacheWrite))
    }
    DetailFlatCard(
        rows = rows,
        dangerLabels = if (isErrorStatus(status)) setOf("状态") else emptySet(),
    )

    if (!errorText.isNullOrBlank()) {
        TraceCodeSection(title = "错误信息", rawText = errorText, forcePlain = true, onCopy = onCopy)
    }
}

@Composable
private fun ToolOverviewSections(
    record: TraceRecord,
    inspection: TraceInspection?,
    onCopy: (String) -> Unit,
) {
    val start = record.line.event
    val dispatchEnd = record.toolDispatchEndEvent()
    val resultEvent = record.toolResultEvent()
    val status = record.resolvedStatus()
    val name = start.field("name")
        ?: record.toolEvents.firstNotNullOfOrNull { it.event.field("name") }
        ?: "—"

    MetricStripCard(
        first = "耗时" to formatDuration(record.resolvedDurationMs()),
        second = "结果" to (resultEvent?.number("bytes")?.let { "${formatCompactTokens(it)} 字" } ?: "—"),
        third = "状态" to stateName(status),
        thirdDanger = isErrorStatus(status),
    )

    val rows = buildList {
        add("工具" to name)
        add("时间" to formatExactDateTime(start.ts))
        start.field("step")?.let { add("步骤" to "步骤 $it") }
    }
    DetailFlatCard(rows = rows)

    if (inspection == null) {
        if (com.mine.mio.core.designsystem.component.rememberDelayedLoading(true)) {
            CardGroupSkeleton(groups = 1, rowsPerGroup = 2)
        }
        return
    }
    inspection.toolArguments?.let { args ->
        TraceCodeSection(title = "调用参数", rawText = args, onCopy = onCopy)
    }
    inspection.toolResult?.let { result ->
        val label = if (isErrorStatus(status)) "错误结果" else "返回结果"
        TraceCodeSection(title = label, rawText = result, onCopy = onCopy)
    }
    val err = inspection.errorDetail ?: dispatchEnd?.field("error")
    if (!err.isNullOrBlank() && err != inspection.toolResult) {
        TraceCodeSection(title = "错误信息", rawText = err, forcePlain = true, onCopy = onCopy)
    }
}

@Composable
private fun GenericOverviewSections(
    record: TraceRecord,
    inspection: TraceInspection?,
    onCopy: (String) -> Unit,
) {
    val event = record.line.event
    val status = record.resolvedStatus()
    val rows = buildList {
        add("角色" to record.actor.displayLabel())
        add("事件" to event.eventTitle())
        if (status != null) add("状态" to stateName(status))
        record.resolvedDurationMs()?.let { add("耗时" to formatDuration(it)) }
        add("时间" to formatExactDateTime(event.ts))
        event.field("reason")?.let { add("原因" to stateName(it)) }
    }
    DetailFlatCard(
        rows = rows,
        dangerLabels = if (isErrorStatus(status)) setOf("状态", "原因") else emptySet(),
    )

    if (inspection == null) {
        if (com.mine.mio.core.designsystem.component.rememberDelayedLoading(true)) {
            CardGroupSkeleton(groups = 1, rowsPerGroup = 2)
        }
        return
    }
    inspection.messageBody?.let { body ->
        SheetDetailSection(title = "正文", actionLabel = "复制", onAction = { onCopy(body) }) {
            SelectionContainer {
                Text(body, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    inspection.errorDetail?.let { err ->
        TraceCodeSection(title = "错误信息", rawText = err, forcePlain = true, onCopy = onCopy)
    }
}

@Composable
private fun DetailFlatCard(
    rows: List<Pair<String, String>>,
    dangerLabels: Set<String> = emptySet(),
) {
    if (rows.isEmpty()) return
    val shape = com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit.current.shapes.shapeFor(DetailCardCorner)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), shape)
            .padding(horizontal = DetailCardPadH, vertical = DetailCardPadV),
    ) {
        FlatKvList(rows = rows, dangerLabels = dangerLabels)
    }
}

@Composable
internal fun TraceSnapshotTabBody(
    inspection: TraceInspection?,
    onCopy: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val topInset = LocalSettingsTabsTopInset.current
    if (inspection == null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(horizontal = MaterialTheme.mioBaselines.pageSideInset, vertical = topInset + MaterialTheme.mioSpacing.m),
        ) {
            if (com.mine.mio.core.designsystem.component.rememberDelayedLoading(true)) {
                CardGroupSkeleton(groups = 1, rowsPerGroup = 4)
            }
        }
        return
    }
    val hasRequest = !inspection.requestSnapshot.isNullOrBlank()
    val hasPrompt = !inspection.promptSnapshot.isNullOrBlank()
    if (!hasRequest && !hasPrompt) {
        EmptyStateHint("暂无", modifier.fillMaxSize())
        return
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = MaterialTheme.mioBaselines.pageSideInset,
                end = MaterialTheme.mioBaselines.pageSideInset,
                top = topInset + MaterialTheme.mioSpacing.s,
                bottom = MaterialTheme.mioBaselines.segmentTabClearance,
            ),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l),
    ) {
        inspection.requestSnapshot?.takeIf { it.isNotBlank() }?.let { snapshot ->
            TraceCodeSection(title = "发送给模型的请求消息", rawText = snapshot, onCopy = onCopy)
        }
        inspection.promptSnapshot?.takeIf { it.isNotBlank() }?.let { prompt ->
            TraceCodeSection(title = "步骤组装提示词", rawText = prompt, onCopy = onCopy)
        }
    }
}

@Composable
private fun RawEventsCard(rawEvents: List<TraceRawEvent>?, onCopy: (String) -> Unit) {
    if (rawEvents.isNullOrEmpty()) return
    val expanded = remember(rawEvents) { mutableStateMapOf<String, Boolean>() }
    val shape = com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit.current.shapes.shapeFor(DetailCardCorner)
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs)) {
        Text(
            text = "原始事件 JSON",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.textColors.secondary,
            modifier = Modifier.padding(start = MaterialTheme.mioSpacing.xs),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), shape)
                .clip(shape),
        ) {
            val chevronIcon = LocalMioIconPack.current.resolve(MioIconKey.ChevronRight)
            rawEvents.forEachIndexed { index, raw ->
                val isOpen = expanded[raw.key] == true
                val synthetic = SessionEvent(0, raw.ts, "", raw.type)
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { expanded[raw.key] = !isOpen }
                            .padding(horizontal = DetailCardPadH, vertical = MaterialTheme.mioSpacing.m),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(synthetic.eventTitle(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.textColors.primary)
                            Text(
                                text = "${raw.type} · ${formatExactDateTime(raw.ts)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.textColors.tertiary,
                                maxLines = 1,
                            )
                        }
                        Icon(
                            imageVector = chevronIcon,
                            contentDescription = null,
                            tint = MaterialTheme.textColors.tertiary,
                            modifier = Modifier.size(ChevronSize).rotate(if (isOpen) 90f else 0f),
                        )
                    }
                    AnimatedVisibility(
                        visible = isOpen,
                        enter = fadeIn(mioTween(TraceRawExpandMillis)) + expandVertically(mioTween(TraceRawExpandMillis)),
                        exit = fadeOut(mioTween(TraceRawExpandMillis)) + shrinkVertically(mioTween(TraceRawExpandMillis)),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = DetailCardPadH, end = DetailCardPadH, bottom = MaterialTheme.mioSpacing.s),
                            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
                        ) {
                            TraceCodeBody(rawText = raw.json, forceJson = true)
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                MioTextButton(onClick = { onCopy(raw.json) }) { Text("复制 JSON") }
                            }
                        }
                    }
                    if (index < rawEvents.lastIndex) {
                        MioDivider(
                            modifier = Modifier.padding(horizontal = DetailCardPadH),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun TraceCodeSection(
    title: String,
    rawText: String,
    forcePlain: Boolean = false,
    onCopy: (String) -> Unit,
) {
    val formatted = rememberFormattedCode(rawText, forcePlain)
    SheetDetailSection(
        title = title,
        actionLabel = "复制",
        onAction = { onCopy(formatted.text) },
    ) {
        TraceHighlightedCodeBlock(code = formatted.text, language = formatted.language)
    }
}

@Composable
private fun TraceCodeBody(rawText: String, forceJson: Boolean = false) {
    val formatted = rememberFormattedCode(rawText, forcePlain = false, forceJson = forceJson)
    TraceHighlightedCodeBlock(code = formatted.text, language = formatted.language)
}

private data class FormattedTraceCode(val text: String, val language: String)

@Composable
private fun rememberFormattedCode(
    rawText: String,
    forcePlain: Boolean,
    forceJson: Boolean = false,
): FormattedTraceCode {
    val looksJson = forceJson || (!forcePlain && looksLikeJson(rawText))
    var formatted by remember(rawText, looksJson) {
        mutableStateOf(
            if (looksJson && rawText.length <= SyncJsonFormatThreshold) {
                val prepared = prepareJson(rawText)
                FormattedTraceCode(prepared.text, "json")
            } else {
                FormattedTraceCode(rawText, if (looksJson) "json" else "")
            },
        )
    }
    LaunchedEffect(rawText, looksJson) {
        if (looksJson && rawText.length > SyncJsonFormatThreshold) {
            val prepared = withContext(Dispatchers.Default) { prepareJson(rawText) }
            formatted = FormattedTraceCode(prepared.text, "json")
        }
    }
    return formatted
}

private fun looksLikeJson(text: String): Boolean {
    val first = text.firstOrNull { !it.isWhitespace() } ?: return false
    return first == '{' || first == '['
}

@Composable
private fun TraceHighlightedCodeBlock(code: String, language: String) {
    ChatContentEnvironment {
        CompositionLocalProvider(LocalBodyStreaming provides false) {
            SelectionContainer {
                MarkdownCodeBlock(
                    code = code,
                    language = language,
                    copyText = code,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun TraceOverviewPreview() {
    val start = SessionEvent(
        seq = 1, ts = 1_730_000_000_000L, sessionId = "s", type = "request/start",
        payload = buildJsonObject { put("model", "gemini-2.5-pro"); put("provider", "GEMINI"); put("step", 1); put("attempt", 1) },
    )
    val end = SessionEvent(
        seq = 2, ts = 1_730_000_002_400L, sessionId = "s", type = "request/end",
        payload = buildJsonObject {
            put("status", "completed"); put("firstMs", 780); put("decodeMs", 1620); put("durationMs", 2400)
            put("input", 4200); put("output", 180); put("cacheRead", 2800)
        },
    )
    val record = TraceRecord(HistoryLine("e1", start), TraceActor.Assistant, requestEvents = listOf(HistoryLine("e2", end)))
    MioTheme {
        Column(Modifier.padding(MaterialTheme.mioBaselines.pageSideInset), verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m)) {
            TraceOverviewContent(record, TraceInspection(rawEvents = listOf(TraceRawEvent("e1", "request/start", start.ts, """{"model":"gemini-2.5-pro"}"""))), {})
        }
    }
}
