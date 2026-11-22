package com.mine.minechat.feature.chat.history

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.session.*
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun StatisticsList(
    page: HistoryPage,
    topInset: Dp = 0.dp,
    bottomInset: Dp = 0.dp,
    select: (String) -> Unit,
) {
    if (page.rows.isEmpty()) { EmptyStateHint("暂无", Modifier.fillMaxSize()); return }
    var expanded by remember { mutableStateOf<String?>(null) }
    val date = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM) }
    LazyColumn(
        contentPadding = PaddingValues(
            start = Dimens.pageSideInset,
            end = Dimens.pageSideInset,
            top = topInset + Dimens.spacingS,
            bottom = bottomInset + Dimens.pageSideInset,
        ),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        item { Text("已记录合计", style = MaterialTheme.typography.titleMedium) }
        item {
            MetricRows(page.stats, page.runs.count { it.started })
            if (page.runs.any { !it.started }) Metric("仅排队或未见开始", page.runs.count { !it.started }.toString())
            if (page.stats.legacySteps > 0) {
                Metric("历史步骤记录（${page.stats.legacySteps} 步）", "输入 / 输出 Token")
                Metric("旧协议汇总", "${value(page.stats.legacyInput)} / ${value(page.stats.legacyOutput)}")
            }
            val historic = page.runs.mapNotNull { it.legacy }
            if (historic.isNotEmpty()) {
                Text("已关联的历史回复（${historic.size} 条）", style = MaterialTheme.typography.titleSmall)
                Metric("输入 / 输出 Token", "${total(historic.map { it.input })} / ${total(historic.map { it.output })}")
            }
        }
        items(page.runs, key = { "run:" + it.id }) { run ->
            EntityCard(title = date.format(Date(run.time)), subtitle = "运行 " + run.id,
                badge = stateName(run.state), onClick = { expanded = if (expanded == run.id) null else run.id })
            androidx.compose.animation.AnimatedVisibility(expanded == run.id) {
                Column {
                    run.legacy?.let { LegacyMetrics(it) } ?: MetricRows(run.total)
                    TextButton(onClick = { select(run.id) }) { Text("查看运行轨迹") }
                    run.steps.forEach { (step, metrics) ->
                        StepSummary(step, metrics, run.transitions[step]) { select(run.id + "#" + step) }
                    }
                }
            }
        }
        if (page.legacy.isNotEmpty()) item { Text("历史回复汇总", style = MaterialTheme.typography.titleMedium) }
        items(page.legacy, key = { "message:" + it.id }) { msg ->
            Text(date.format(Date(msg.ended ?: msg.time)), style = MaterialTheme.typography.labelMedium)
            LegacyMetrics(msg)
        }
    }
}

@Composable
private fun LegacyMetrics(msg: HistoryMessage) {
    Metric("输入 / 输出 Token", "${value(msg.input)} / ${value(msg.output)}")
    Metric("消息记录请求数", value(msg.requests))
    Metric("模型 / 工具累计", "${ms(msg.modelMs)} / ${ms(msg.toolMs)}")
    Metric("平均首输出", ms(msg.firstCount?.takeIf { it > 0 }?.let { msg.firstSum?.div(it) }))
}

@Composable
private fun MetricRows(data: SessionMetrics, runs: Int? = null) {
    Column {
        if (runs != null) Metric("运行", runs.toString())
        Metric("步骤 / 请求 / 工具", "${data.steps} / ${data.attempts} / ${data.calls}")
        Metric("请求失败 / 退避", "${data.failures} / ${data.retries}")
        Metric("活动跨度 / 运行累计", "${ms(data.spanMs)} / ${ms(data.runMs)}")
        Metric("最近上报上下文", value(data.lastContext))
        Metric("模型 / 解码", "${ms(data.requestMs)} / ${ms(data.decodeMs)}")
        Metric("步骤首输出（${data.firstSamples} 个样本）", ms(data.firstMs?.toLong()))
        Metric("解码速度", data.speed?.let { fmt(it) + " tok/s" } ?: "—")
        Metric("工具累计 / 并行覆盖", "${ms(data.toolMs)} / ${ms(data.intervalMs)}")
        Metric("审批 / 退避 / 压缩", "${ms(data.waitMs)} / ${ms(data.retryMs)} / ${ms(data.compressionMs)}")
        Metric("输入 / 输出（${data.usageSamples} 次上报）", "${value(data.input)} / ${value(data.output)}")
        Metric("缓存读 / 写", "${value(data.cacheRead)} / ${value(data.cacheWrite)}")
        Metric("缓存命中率（${data.cacheSamples} 个样本）", data.cacheRatio?.let { fmt(it * 100) + "%" } ?: "—")
    }
}

@Composable
private fun Metric(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = Dimens.spacingXs), horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun total(values: List<Int?>) = values.filterNotNull().takeIf { it.isNotEmpty() }?.sumOf { it.toLong() }?.toString() ?: "—"
private fun value(n: Number?) = n?.toString() ?: "—"
private fun fmt(n: Double) = String.format(Locale.getDefault(), "%.1f", n)
private fun ms(n: Long?) = n?.let { if (it < 1000) "$it ms" else fmt(it / 1000.0) + " s" } ?: "—"
internal fun stateName(value: String?) = when (value) {
    "completed" -> "完成"; "failed" -> "失败"; "cancelled", "aborted" -> "取消"; "skipped" -> "跳过"
    "running" -> "运行中"; "queued" -> "排队"; "interrupted" -> "中断"; else -> value ?: "—"
}

@Preview @Composable
private fun SessionStatisticsPreview() { MineChatTheme { MetricRows(SessionMetrics(emptyList()), 0) } }
