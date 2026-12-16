package com.mine.mio.core.kernel

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

internal fun parseRunRecord(line: String): RunRecord? = runCatching {
        val o = Json.parseToJsonElement(line).jsonObject
        val rawState = o.str("state")
        val state = when {
            rawState.equals("DOOM_LOOP_TRIPPED", ignoreCase = true) -> RunState.FAILED
            else -> enumValueOf(rawState)
        }
        RunRecord(
            runId = RunId(o.str("runId")),
            sessionId = o.str("sessionId"),
            source = enumValueOf(o.str("source")),
            state = state,
            startedAt = o.long("startedAt"),
            turn = o["turn"]?.jsonPrimitive?.longOrNull?.toInt() ?: 0,
            step = o["step"]?.jsonPrimitive?.longOrNull?.toInt() ?: 0,
            resultMessageId = o["resultMessageId"]?.jsonPrimitive?.contentOrNull,
            failureCode = o["failureCode"]?.jsonPrimitive?.contentOrNull,
            handoffInputId = o["handoffInputId"]?.jsonPrimitive?.contentOrNull,
        )
    }.getOrNull()

internal fun encodeRunRecord(r: RunRecord): JsonObject = buildJsonObject {
        put("runId", JsonPrimitive(r.runId.value))
        put("sessionId", JsonPrimitive(r.sessionId))
        put("source", JsonPrimitive(r.source.name))
        put("state", JsonPrimitive(r.state.name))
        put("startedAt", JsonPrimitive(r.startedAt))
        put("turn", JsonPrimitive(r.turn))
        put("step", JsonPrimitive(r.step))
        r.resultMessageId?.let { put("resultMessageId", JsonPrimitive(it)) }
        r.failureCode?.let { put("failureCode", JsonPrimitive(it)) }
        r.handoffInputId?.let { put("handoffInputId", JsonPrimitive(it)) }
    }

private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content

private fun JsonObject.long(key: String) = getValue(key).jsonPrimitive.longOrNull ?: 0L
