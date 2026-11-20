package com.mine.minechat.feature.chat.history

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.domain.session.SessionMetrics
import com.mine.minechat.core.domain.session.StepTransition

private val laneHeight = 5.dp

@Composable
internal fun StepSummary(step: String, metrics: SessionMetrics, change: StepTransition?, open: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = Dimens.spacingXs)) {
        EntityCard("步骤 $step", onClick = open,
            subtitle = "${metrics.attempts} 次请求 · ${metrics.calls} 次工具 · 首输出 ${metrics.firstMs?.toLong()?.let { "$it ms" } ?: "—"}")
        val gap = change?.gapMs
        val delta = change?.contextDelta
        if (gap != null || delta != null) Text(listOfNotNull(gap?.let { if (it < 0) "重叠 ${-it} ms" else "步间 $it ms" },
            delta?.let { "上下文 ${if (it > 0) "+" else ""}$it" }).joinToString(" · "),
            style = MaterialTheme.typography.labelSmall)
        val rows = metrics.intervals
        val first = rows.firstOrNull()?.start ?: return@Column
        val span = (rows.maxOf { it.end } - first).coerceAtLeast(1)
        rows.forEach { interval ->
            Text("${interval.label} · ${interval.end - interval.start} ms", style = MaterialTheme.typography.labelSmall)
            val color = if (interval.tool) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
            Canvas(Modifier.fillMaxWidth().height(laneHeight)) {
                val x = size.width * (interval.start - first) / span
                drawRect(color, Offset(x, 0f), Size(size.width * (interval.end - interval.start) / span, size.height))
            }
        }
    }
}
