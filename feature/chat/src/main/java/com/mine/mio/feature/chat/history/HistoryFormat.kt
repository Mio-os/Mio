package com.mine.mio.feature.chat.history

import com.mine.mio.core.designsystem.format.compactNumber
import com.mine.mio.core.domain.session.TraceActor
import com.mine.mio.core.domain.session.TraceRecord
import com.mine.mio.core.domain.session.field
import com.mine.mio.core.domain.session.number
import com.mine.mio.core.model.session.SessionEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun formatDuration(ms: Long?): String {
    if (ms == null) return "—"
    if (ms < 1_000L) return "$ms ms"
    val sec = ms / 1000.0
    if (sec < 60.0) return String.format(Locale.getDefault(), "%.1f s", sec)
    val totalSec = (sec + 0.5).toLong()
    val min = totalSec / 60
    val remSec = totalSec % 60
    return if (min < 60) "${min}分${remSec}秒" else "${min / 60}时${min % 60}分"
}

internal fun formatInt(n: Number?): String =
    n?.let { String.format(Locale.US, "%,d", it.toLong()) } ?: "—"

internal fun formatCompactTokens(n: Long?): String =
    n?.toInt()?.compactNumber() ?: "—"

internal fun formatSpeed(tokPerSec: Double?): String =
    tokPerSec?.let { String.format(Locale.getDefault(), "%.1f tok/s", it) } ?: "—"

internal fun formatPercent(ratio: Double?): String =
    ratio?.let { String.format(Locale.getDefault(), "%.1f%%", it * 100.0) } ?: "—"

internal fun stateName(value: String?): String = when (value) {
    "completed" -> "完成"
    "failed" -> "失败"
    "cancelled", "aborted" -> "取消"
    "skipped" -> "跳过"
    "running" -> "运行中"
    "queued" -> "排队"
    "interrupted" -> "中断"
    "doom_loop_tripped", "DOOM_LOOP_TRIPPED" -> "死循环已熔断"
    else -> value ?: "—"
}

internal fun isErrorStatus(status: String?): Boolean =
    status == "failed" ||
        status == "cancelled" ||
        status == "aborted" ||
        status == "interrupted" ||
        status == "doom_loop_tripped" ||
        status == "DOOM_LOOP_TRIPPED"

internal fun TraceActor.displayLabel(): String = when (this) {
    TraceActor.User -> "用户"
    TraceActor.Assistant -> "助手"
    TraceActor.Tool -> "工具"
    TraceActor.Compression -> "压缩"
    TraceActor.Runtime -> "事件"
}

internal fun SessionEvent.eventTitle(): String = when (type) {
    "message/stored", "message/committed" -> "消息"
    "assistant/message" -> "模型响应"
    "request/start" -> "模型请求"
    "request/first" -> "首个输出"
    "request/end" -> "请求结束"
    "prompt/assembled" -> "提示词组装"
    "tool/call" -> "工具调用"
    "tool/result" -> if (field("isError") == "true") "工具报错" else "工具结果"
    "tool/dispatch/start" -> "执行开始"
    "tool/dispatch/end" -> "执行结束"
    "tool/image-result" -> "图片结果"
    "approval/start" -> "等待审批"
    "approval/end" -> "审批结束"
    "retry/start" -> "等待重试"
    "retry/end" -> "重试等待结束"
    "compression/start" -> "开始压缩"
    "compression/end" -> "压缩结束"
    "run/end" -> "运行结束"
    "run/start" -> "运行开始"
    "run/queued" -> "运行排队"
    "run/recovered" -> "运行恢复"
    "run/record" -> "历史运行"
    "turn/start" -> "回合开始"
    "turn/end" -> "回合结束"
    "turn/doom_loop" -> if (field("action") == "nudge") "死循环预警 · 注入纠偏" else "死循环熔断 · 强制中止"
    "step/start" -> "步骤开始"
    "step/end" -> "步骤结束"
    "node/start" -> "流程节点开始"
    "node/end" -> "流程节点结束"
    else -> type
}

internal fun formatExactDateTime(ts: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault()).format(Date(ts))

internal fun TraceRecord.requestEndEvent(): SessionEvent? =
    (listOf(line) + requestEvents).lastOrNull { it.event.type == "request/end" }?.event

internal fun TraceRecord.requestFirstEvent(): SessionEvent? =
    (listOf(line) + requestEvents).firstOrNull { it.event.type == "request/first" }?.event

internal fun TraceRecord.toolDispatchEndEvent(): SessionEvent? =
    (listOf(line) + toolEvents).lastOrNull { it.event.type == "tool/dispatch/end" }?.event

internal fun TraceRecord.toolResultEvent(): SessionEvent? =
    (listOf(line) + toolEvents).lastOrNull { it.event.type == "tool/result" }?.event

internal fun TraceRecord.isRequestRecord(): Boolean = line.event.type.startsWith("request/")

internal fun TraceRecord.isToolRecord(): Boolean =
    line.event.type.startsWith("tool/") || toolEvents.isNotEmpty()

internal fun TraceRecord.hasSnapshotTab(): Boolean =
    line.event.field("hash") != null || prompt?.event?.field("hash") != null

internal fun TraceRecord.resolvedStatus(): String? = when {
    isRequestRecord() -> requestEndEvent()?.field("status") ?: line.event.field("status")
    isToolRecord() -> {
        val err = toolResultEvent()?.field("isError") == "true"
        if (err) "failed" else toolDispatchEndEvent()?.field("status") ?: line.event.field("status")
    }
    else -> line.event.field("status")
        ?: line.event.field("reason")?.takeIf { isErrorStatus(it) }
}

internal fun TraceRecord.resolvedDurationMs(): Long? = when {
    isRequestRecord() -> requestEndEvent()?.number("durationMs") ?: line.event.number("durationMs")
    isToolRecord() -> toolDispatchEndEvent()?.number("durationMs") ?: line.event.number("durationMs")
    else -> line.event.number("durationMs")
}

internal fun TraceRecord.resolvedFirstMs(): Long? =
    requestEndEvent()?.number("firstMs") ?: requestFirstEvent()?.number("firstMs")

internal fun TraceRecord.resolvedDecodeSpeed(): Double? {
    val end = requestEndEvent() ?: return null
    val decodeMs = end.number("decodeMs")?.takeIf { it > 0 } ?: return null
    val output = end.number("output") ?: return null
    return output * 1000.0 / decodeMs
}

internal fun TraceRecord.pageTitle(): String = when {
    isRequestRecord() -> line.event.field("model") ?: "模型请求"
    isToolRecord() -> line.event.field("name")
        ?: toolEvents.firstNotNullOfOrNull { it.event.field("name") }
        ?: "工具调用"
    else -> "${actor.displayLabel()} · ${line.event.eventTitle()}"
}
