package com.mine.mio.core.agent

import com.mine.mio.core.domain.prompt.pipeline.ChatInputMapper
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.RunSource

// 排队条目对外快照：id + 预览文本（输入区渲染排队栏）。
data class InboxTurn(val id: String, val preview: String)

// 待发插话对外快照（立即档）：输入区据此显示「已就绪」。
data class InboxSteer(val id: String, val preview: String)

// 待送达输入的类别：立即插话、普通待发、子代理回执。
enum class PendingKind { STEER, TURN, RECEIPT }

// 领取口径：STEP 只取立即档；TURN 取全部立即档 + 排队档一条。
enum class ClaimTarget { STEP, TURN }

data class InboxDelivery(val input: PendingInput, val receipts: List<PendingInput> = emptyList())

// 混合输入写到一半失败时，已落库的上提消息从队列确认，回执批次留给内核恢复。
internal class PartialStepInputWrite(val persistedSteers: List<PendingInput>, val original: Exception) : Exception(original)

// 待送达的一条输入：住在两个档位之一。
data class PendingInput(
    val id: String,
    val kind: PendingKind,
    val preview: String,
    val message: PromptMessage,
    // 原始 UI parts（含 Document 附件卡）；null = 送达方由 message 重建（Text+Image）。
    val parts: List<ChatMessagePart>? = null,
    // 唤醒源（审计 + 驱动续跑的 RunRecord 归因）：手打/插话 = USER，后台回报/定时/goal 各归其名。
    val source: RunSource = RunSource.USER,
    // 内核排队号：busy 会话的 Send 经内核路由入队时盖的 RunId（驱动续跑按它接上外部 await 方）。
    // 自动化关联号落盘用于重启对账，其它输入由驱动器另起新号。
    val runId: String? = null,
    val automationTaskId: String? = null,
    val context: com.mine.mio.core.model.RunContext = com.mine.mio.core.model.RunContext(),
    val useFrozenAutomationConfig: Boolean = false,
    val preparedRequest: TurnRequest.Send? = null,
    // 换任务预约。新 run 登记前条目仍按原顺序落盘。
    val handoffRunId: String? = null,
    // 后台工作区回投绑定号：用于切工作区/改目录后精准丢弃陈旧回投，不误伤用户排队消息。
    val workspaceBindingId: String? = null,
) {
    fun hasContent() = !parts.isNullOrEmpty() || message.texts.isNotEmpty() || message.images.isNotEmpty()
}

// 待发输入的模型消息（入队共用件：UI 排队与内核 busy 路由同一把刀——Document 已在入队时拍平，无法还原）。
fun pendingInputMessage(parts: List<ChatMessagePart>): PromptMessage {
    val (text, images) = ChatInputMapper.userInputOf(parts)
    return PromptMessage(
        role = "user",
        texts = listOfNotNull(text.takeIf { it.isNotBlank() }),
        images = images,
        videos = ChatInputMapper.videosOf(parts),
    )
}

// 待发用户输入的落库行 id 前缀：同一条输入无论经插话落地还是驱动器送达
// 都派生同一个确定性 id——崩溃后重投走 upsert 幂等，不产生重复行（两段式领取的配套件）。
const val INBOX_ROW_ID_PREFIX = "q_"

fun inboxRowId(itemId: String): String = INBOX_ROW_ID_PREFIX + itemId

internal fun PendingInput.steerContext(current: com.mine.mio.core.domain.tool.TurnIdentity) =
    context.copy(authority = context.authority?.copy(ownerSessionId = current.context.authority?.ownerSessionId ?: current.sessionId))

// 待发输入的预览文本（输入区排队栏与内核路由共用；纯图/纯附件给占位词）。
fun pendingInputPreview(parts: List<ChatMessagePart>): String {
    val text = ChatInputMapper.userInputOf(parts).first.trim()
    return when {
        text.isNotEmpty() -> text.take(60)
        parts.any { it is ChatMessagePart.Image } -> "[图片]"
        else -> "[附件]"
    }
}
