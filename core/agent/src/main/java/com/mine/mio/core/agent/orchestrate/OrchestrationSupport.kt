package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.domain.lifecycle.HookExecutionRecord
import com.mine.mio.core.domain.lifecycle.TurnActivity
import com.mine.mio.core.domain.session.SessionTrace
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.session.SessionRecorder
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlin.coroutines.CoroutineContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// 编排层辅助函数收口：错误文案映射、追踪上下文、钩子审计桥与活动态上报。

// 生成异常 → 用户可读文案（错误分类映射集中处）：网络族异常按类型映射中文可行动提示，原始英文细节归抓包/日志；
// 生成管线自带文案的业务异常原样透传；中断且半截已落库的先解包原因再追加「已保留」后缀。
fun generationErrorText(e: Throwable): String = when (e) {
    is InterruptedWithPersistedPartial -> "${generationErrorText(e.original)}（已保留已生成的内容）"
    is UnknownHostException -> "无法连接服务器：域名解析失败，请检查网络或基础地址"
    is SocketTimeoutException -> "请求超时：服务器未及时响应，请稍后重试"
    is InterruptedIOException -> "请求超时：服务器长时间未返回数据，请稍后重试"
    is ConnectException -> "无法连接服务器：请检查网络或基础地址"
    is SSLException -> "安全连接失败：证书校验未通过"
    is IOException -> "网络请求失败：请检查网络后重试"
    else -> e.message ?: e.javaClass.simpleName
}

internal fun generationTrace(
    context: CoroutineContext,
    recorder: SessionRecorder,
    listener: AgentLoopListener,
    session: String,
    identity: () -> TurnIdentity,
): SessionTrace {
    val parent = context[SessionTrace]?.takeIf { it.sessionId == session } ?: SessionTrace(
        session,
        { type, payload -> recorder.custom(session, type, payload) },
        { buildJsonObject { put("runId", listener.executionId) } },
    )
    return parent.child {
        val current = identity()
        buildJsonObject {
            put("userMessageId", current.userMessageId)
            put("replyId", current.replyId)
            put("flowTaskId", current.flowTaskId)
            put("source", current.runSource?.name)
        }
    }
}

// 将钩子执行审计事实写入会话事件日志（hook/run），并同步经 AgentLoopListener 投影到内核事件流与多端 SSE。
fun SessionRecorder.hookAuditSink(
    fallbackSessionId: String,
    listener: AgentLoopListener? = null,
): (HookExecutionRecord) -> Unit = { record ->
    val sid = record.sessionId?.takeIf { it.isNotBlank() } ?: fallbackSessionId
    custom(
        sid,
        "hook/run",
        buildJsonObject {
            put("hookId", record.hookId)
            put("event", record.event)
            put("outcome", record.outcome.name.lowercase())
            put("durationMs", record.durationMs)
            record.detail?.let { put("detail", it) }
            record.runId?.let { put("runId", it) }
        },
    )
    listener?.onHookExecuted(if (record.sessionId.isNullOrBlank()) record.copy(sessionId = sid) else record)
}

// 将可插拔钩子的活动切换翻译为成对的 AgentLoopListener.onActivityStarted / onActivityEnded，
// 保证异常或取消退出时不会在 KernelLive 留下悬挂活动态。
fun AgentLoopListener.activityReporter(): (TurnActivity?) -> Unit {
    val lock = Any()
    var active: TurnActivity? = null
    return { next ->
        synchronized(lock) {
            if (active != next) {
                active?.let { prev -> onActivityEnded(prev.hookId, prev.stage) }
                active = next
                next?.let { cur -> onActivityStarted(cur.hookId, cur.stage, cur.label) }
            }
        }
    }
}
