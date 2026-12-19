package com.mine.mio.core.server.api

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.Goal
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.model.SessionPermissionState
import com.mine.mio.core.model.TodoItem
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class IdListDto(val ids: List<String>)

@Serializable
data class RenameDto(val title: String)

@Serializable
data class SetPinnedDto(val pinned: Boolean)

@Serializable
data class BatchPinnedDto(val ids: List<String>, val pinned: Boolean)

@Serializable
data class WorkspaceConfigDto(
    val effective: SessionConfig = SessionConfig(),
    val overrides: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class NewChatDto(
    val assistantId: String = "",
    val modelId: String = "",
    val workspaceId: String? = null,
    val draftConfig: JsonObject? = null,
    val workspace: SessionConfig? = null,
    val permissionMode: com.mine.mio.core.model.SessionPermission? = null,
)

@Serializable
data class GreetingPreviewDto(
    val texts: List<String> = emptyList(),
    val selectedIndex: Int = 0,
)

@Serializable
data class SendChatDto(
    val sessionId: String? = null,
    val newChat: NewChatDto = NewChatDto(),
    val parts: List<ChatMessagePart>,
    val requestId: String = "",
    val greeting: GreetingPreviewDto? = null,
)

@Serializable
data class SendChatResponseDto(
    val accepted: Boolean,
    val sessionId: String = "",
    val runId: String = "",
    val queued: Boolean = false,
    val message: String? = null,
)

@Serializable
data class SubmitExternalDto(val parts: List<ChatMessagePart>)

@Serializable
data class SubmitCardDto(val text: String)

@Serializable
data class RunIdResponseDto(val runId: String)

@Serializable
data class BoolResponseDto(val ok: Boolean)

@Serializable
data class RegenerateDto(val messageId: String, val replyId: String = "")

@Serializable
data class RegenerateResponseDto(val runId: String? = null)

@Serializable
data class EditMessageDto(val messageId: String, val text: String)

@Serializable
data class DeleteMessageDto(val messageId: String)

@Serializable
data class SelectVersionDto(val versionId: String)

@Serializable
data class ChooseModelDto(
    val sessionId: String? = null,
    val assistantId: String = "",
    val modelId: String,
)

@Serializable
data class CompressResponseDto(
    val outcome: String,
    val foldedCount: Int = 0,
    val reason: String? = null,
    val chain: List<ChatMessage> = emptyList(),
    // PRUNED = 仅清理旧工具输出（无摘要）：清理调用数与估算释放量
    val prunedCalls: Int = 0,
    val freedTokens: Int = 0,
)

@Serializable
data class RetryDto(
    val attempt: Int,
    val maxAttempts: Int,
    val reason: String,
    val delayMs: Long,
)

@Serializable
data class ActivityDto(
    val hookId: String,
    val stage: String,
    val label: String,
)

@Serializable
data class LiveViewDto(
    val replyId: String? = null,
    val phase: String,
    val flowNode: String? = null,
    val retry: RetryDto? = null,
    val runId: String? = null,
    val output: String? = null,
    val awaitingConfirmation: Boolean = false,
    val activity: ActivityDto? = null,
)

@Serializable
data class RunViewDto(
    val runId: String,
    val sessionId: String,
    val source: RunSource,
    val state: String,
    val resultMessageId: String? = null,
    val failureCode: String? = null,
    val startedAt: Long = 0L,
)

@Serializable
data class ApprovalRememberOptionDto(
    val pattern: String,
    val label: String,
)

@Serializable
data class ToolApprovalDto(
    val id: String,
    val sessionId: String,
    val toolName: String,
    val displayText: String,
    val rememberOption: ApprovalRememberOptionDto? = null,
    val riskWarning: String? = null,
)

@Serializable
data class QuestionOptionDto(
    val label: String,
    val description: String? = null,
)

@Serializable
data class PendingQuestionDto(
    val id: String,
    val question: String,
    val options: List<QuestionOptionDto>,
    val multiSelect: Boolean,
    val createdAt: Long,
    val header: String? = null,
    val sessionId: String = "",
    val rootSessionId: String = sessionId,
)

@Serializable
data class ApprovalResolveDto(
    val sessionId: String,
    val allow: Boolean,
    val rememberPattern: String? = null,
)

@Serializable
data class QuestionAnswerDto(val sessionId: String, val answer: String)

@Serializable
data class SelectionDto(
    val modelId: String = "",
    val assistantId: String = "",
    val sessionId: String = "",
    val restoreLastSession: Boolean = true,
)

@Serializable
data class SetSelectionDto(
    val modelId: String? = null,
    val assistantId: String? = null,
    val sessionId: String? = null,
)

@Serializable
data class SessionBranchResponseDto(val sessionId: String? = null)

@Serializable
data class AppendUserDto(
    val id: String,
    val parts: List<ChatMessagePart>,
    val source: String = "user",
)

@Serializable
data class EditPartsDto(val parts: List<ChatMessagePart>)

@Serializable
data class UnfoldSummaryDto(val summaryId: String)

@Serializable
data class AttachmentRefQueryDto(val path: String)

@Serializable
data class PermissionChangeRequestDto(val mode: SessionPermission)

@Serializable
data class PermissionChallengeDto(val challengeId: String)

@Serializable
data class PendingMessageDto(
    val id: String,
    val preview: String,
    val kind: String,
    val source: String,
    val parts: List<ChatMessagePart>? = null,
    val texts: List<String> = emptyList(),
)

@Serializable
data class StopAndSendPendingDto(
    val expectedRunId: String,
    val pendingId: String,
)

@Serializable
data class TakePendingResponseDto(
    val parts: List<ChatMessagePart>? = null,
)

// 单会话权威实时快照（对齐 OpenCode / Pi bootstrap + single-stream 模式）：
// 客户端 watch 或断线重连时一次性原子对齐全部实时态，再由统一 /events SSE 增量驱动。
@Serializable
data class SessionSnapshotDto(
    val sessionId: String,
    val running: Boolean = false,
    val live: LiveViewDto? = null,
    val goal: Goal? = null,
    val approvals: List<ToolApprovalDto> = emptyList(),
    val questions: List<PendingQuestionDto> = emptyList(),
    val permission: SessionPermissionState = SessionPermissionState(),
    val pending: List<PendingMessageDto> = emptyList(),
    val todos: List<TodoItem> = emptyList(),
    // 中途接入或断线超窗降级时随快照带出当前在飞回复分片与 rev 基线，客户端立即可续接 DisplayPartsDelta。
    val liveReplyId: String? = null,
    val liveReplyParts: List<ChatMessagePart>? = null,
    val liveReplyRev: Long = 0L,
)
