package com.mine.mio.core.server.routes

import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.domain.session.AgentRunView
import com.mine.mio.core.domain.session.BudgetOutcome
import com.mine.mio.core.domain.session.PendingMessage
import com.mine.mio.core.domain.tool.PendingQuestion
import com.mine.mio.core.domain.tool.ToolApprovalRequest
import com.mine.mio.core.server.api.ApiError
import com.mine.mio.core.server.api.ApiErrorCodes
import com.mine.mio.core.server.api.CompressResponseDto
import com.mine.mio.core.server.api.LiveViewDto
import com.mine.mio.core.server.api.PendingMessageDto
import com.mine.mio.core.server.api.PendingQuestionDto
import com.mine.mio.core.server.api.QuestionOptionDto
import com.mine.mio.core.server.api.RetryDto
import com.mine.mio.core.server.api.RunViewDto
import com.mine.mio.core.server.api.ApprovalRememberOptionDto
import com.mine.mio.core.server.api.ServerProtocol
import com.mine.mio.core.server.api.ToolApprovalDto
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import java.util.Base64
import kotlinx.serialization.SerializationException

internal suspend fun ApplicationCall.respondError(
    status: HttpStatusCode,
    code: String,
    message: String,
    retryable: Boolean = false,
) {
    respond(status, ApiError(code = code, message = message, retryable = retryable))
}

internal suspend fun ApplicationCall.respondNotFound(message: String) {
    respondError(HttpStatusCode.NotFound, ApiErrorCodes.NOT_FOUND, message)
}

internal suspend fun ApplicationCall.respondNotImplemented(feature: String) {
    respondError(HttpStatusCode.NotImplemented, ApiErrorCodes.NOT_IMPLEMENTED, "$feature is not enabled on this server")
}

internal suspend fun ApplicationCall.requirePathParam(name: String): String? {
    val value = parameters[name]?.takeIf { it.isNotBlank() }
    if (value == null) {
        respondError(HttpStatusCode.BadRequest, ApiErrorCodes.BAD_REQUEST, "Missing path parameter '$name'")
    }
    return value
}

internal suspend fun ApplicationCall.decodeBase64OrBadRequest(encoded: String, fieldName: String): ByteArray? =
    try {
        Base64.getDecoder().decode(encoded)
    } catch (e: IllegalArgumentException) {
        respondError(
            HttpStatusCode.BadRequest,
            ApiErrorCodes.BAD_REQUEST,
            "Invalid base64 in '$fieldName': ${e.message ?: "malformed encoding"}",
        )
        null
    }

// 对齐 Rust `parse_optional_json`：仅空/空白请求体回落默认对象；畸形 JSON 严格抛 400（绝不静默吞错）。
internal suspend inline fun <reified T> ApplicationCall.receiveOptionalJson(defaultValue: () -> T): T {
    val raw = receiveText()
    if (raw.isBlank()) return defaultValue()
    return try {
        ServerProtocol.json.decodeFromString(raw)
    } catch (err: SerializationException) {
        throw BadRequestException("Invalid JSON body: ${err.message}", err)
    } catch (err: IllegalArgumentException) {
        throw BadRequestException("Invalid JSON body: ${err.message}", err)
    }
}

internal fun AgentLiveView.toDto(): LiveViewDto = LiveViewDto(
    replyId = replyId,
    phase = phase.name,
    flowNode = flowNode,
    retry = retry?.let { RetryDto(it.attempt, it.maxAttempts, it.reason, it.delayMs) },
    runId = runId,
    output = output?.name,
    awaitingConfirmation = awaitingConfirmation,
    activity = activity?.let { com.mine.mio.core.server.api.ActivityDto(it.hookId, it.stage, it.label) },
)

internal fun AgentRunView.toDto(): RunViewDto = RunViewDto(
    runId = runId,
    sessionId = sessionId,
    source = source,
    state = state.name,
    resultMessageId = resultMessageId,
    failureCode = failureCode,
    startedAt = startedAt,
)

internal fun ToolApprovalRequest.toDto(): ToolApprovalDto = ToolApprovalDto(
    id = id,
    sessionId = sessionId,
    toolName = toolName,
    displayText = displayText,
    rememberOption = rememberOption?.let { ApprovalRememberOptionDto(it.pattern, it.label) },
    riskWarning = riskWarning,
)

internal fun PendingQuestion.toDto(): PendingQuestionDto = PendingQuestionDto(
    id = id,
    question = question,
    options = options.map { QuestionOptionDto(it.label, it.description) },
    multiSelect = multiSelect,
    createdAt = createdAt,
    header = header,
    sessionId = sessionId,
    rootSessionId = rootSessionId,
)

internal fun BudgetOutcome?.toDto(): CompressResponseDto = when (this) {
    null -> CompressResponseDto(outcome = "NONE")
    is BudgetOutcome.Compressed -> CompressResponseDto(
        outcome = "COMPRESSED",
        foldedCount = foldedCount,
        chain = chain,
    )
    is BudgetOutcome.Skipped -> CompressResponseDto(
        outcome = "SKIPPED",
        reason = reason?.name,
    )
    is BudgetOutcome.Failed -> CompressResponseDto(
        outcome = "FAILED",
        reason = reason,
    )
}

internal fun PendingMessage.toDto(): PendingMessageDto = PendingMessageDto(
    id = id,
    preview = preview,
    kind = kind.name,
    source = source.name,
    parts = parts,
    texts = message.texts,
)
