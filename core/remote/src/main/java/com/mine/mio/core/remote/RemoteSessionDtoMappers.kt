package com.mine.mio.core.remote

import com.mine.mio.core.domain.session.AgentActivity
import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.domain.session.AgentOutputKind
import com.mine.mio.core.domain.session.AgentRetry
import com.mine.mio.core.domain.session.PendingMessage
import com.mine.mio.core.domain.tool.ApprovalRememberOption
import com.mine.mio.core.domain.tool.PendingQuestion
import com.mine.mio.core.domain.tool.QuestionOption
import com.mine.mio.core.domain.tool.ToolApprovalRequest
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.server.api.LiveViewDto
import com.mine.mio.core.server.api.PendingMessageDto
import com.mine.mio.core.server.api.PendingQuestionDto
import com.mine.mio.core.server.api.ToolApprovalDto

internal fun LiveViewDto.toDomain(): AgentLiveView = AgentLiveView(
    replyId = replyId,
    phase = AgentLiveView.Phase.entries.firstOrNull { it.name == phase } ?: AgentLiveView.Phase.ASSEMBLING,
    flowNode = flowNode,
    retry = retry?.let { AgentRetry(it.attempt, it.maxAttempts, it.reason, it.delayMs) },
    runId = runId,
    output = output?.let { name -> AgentOutputKind.entries.firstOrNull { it.name == name } },
    awaitingConfirmation = awaitingConfirmation,
    activity = activity?.let { AgentActivity(it.hookId, it.stage, it.label) },
)

internal fun ToolApprovalDto.toDomain(): ToolApprovalRequest =
    ToolApprovalRequest(
        id = id,
        sessionId = sessionId,
        toolName = toolName,
        displayText = displayText,
        rememberOption = rememberOption?.let { ApprovalRememberOption(it.pattern, it.label) },
        riskWarning = riskWarning,
    )

internal fun PendingQuestionDto.toDomain(): PendingQuestion = PendingQuestion(
    id = id,
    question = question,
    options = options.map { QuestionOption(it.label, it.description) },
    multiSelect = multiSelect,
    createdAt = createdAt,
    header = header,
    sessionId = sessionId,
    rootSessionId = rootSessionId,
)

internal fun PendingMessageDto.toDomain(): PendingMessage = PendingMessage(
    id = id,
    preview = preview,
    kind = PendingMessage.Kind.entries.firstOrNull { it.name == kind } ?: PendingMessage.Kind.TURN,
    source = RunSource.entries.firstOrNull { it.name == source } ?: RunSource.USER,
    parts = parts,
    message = PromptMessage(role = "user", texts = texts),
)
