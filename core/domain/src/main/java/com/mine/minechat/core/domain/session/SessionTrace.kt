package com.mine.minechat.core.domain.session

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 一次内核运行共享单调时钟原点。子作用域只添加本地关联字段。 */
class SessionTrace(
    val sessionId: String,
    private val record: (String, JsonObject) -> Unit,
    private val fields: () -> JsonObject,
    private val nanos: () -> Long = System::nanoTime,
    private val origin: Long = nanos(),
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<SessionTrace>
    fun elapsed() = (nanos() - origin) / 1_000_000
    fun context() = buildJsonObject { fields().forEach { (k, v) -> put(k, v) }; put("offsetMs", elapsed()) }
    fun child(extra: () -> JsonObject) = SessionTrace(sessionId, record, { JsonObject(fields() + extra()) }, nanos, origin)
    fun event(type: String, data: JsonObjectBuilder.() -> Unit = {}) {
        record(type, JsonObject(context() + buildJsonObject(data)))
    }
}

suspend fun <T> withTraceFields(fields: JsonObjectBuilder.() -> Unit, block: suspend () -> T): T {
    val parent = coroutineContext[SessionTrace] ?: return block()
    val extra = buildJsonObject(fields)
    return kotlinx.coroutines.withContext(parent.child { extra }) { block() }
}

suspend fun <T> traceInterval(
    name: String, status: (T) -> String = { "completed" },
    resultFields: JsonObjectBuilder.(T) -> Unit = {}, block: suspend () -> T,
): T {
    val trace = coroutineContext[SessionTrace] ?: return block()
    val start = trace.elapsed()
    trace.event("$name/start")
    var outcome = "failed"
    var detail: JsonObject? = null
    var error: String? = null
    try {
        return block().also { value -> outcome = status(value); detail = buildJsonObject { resultFields(value) } }
    } catch (e: CancellationException) {
        outcome = "cancelled"
        throw e
    } catch (e: Exception) {
        error = e.message
        throw e
    } finally {
        trace.event("$name/end") {
            put("startOffsetMs", start); put("durationMs", trace.elapsed() - start); put("status", outcome)
            error?.let { put("error", it) }
            detail?.forEach { (key, value) -> put(key, value) }
        }
    }
}
