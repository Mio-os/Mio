package com.mine.minechat.core.agent

import com.mine.minechat.core.domain.prompt.pipeline.ChatInputMapper
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.RunSource
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// 排队条目对外快照：id + 预览文本（输入区渲染排队栏）。
data class InboxTurn(val id: String, val preview: String)

// 待发插话对外快照（立即档）：输入区据此显示「已就绪」。
data class InboxSteer(val id: String, val preview: String)

// 待送达输入的类别：插话（立即）/ 排队（等整轮收口）。
enum class PendingKind { STEER, TURN }

// 领取口径：STEP 只取立即档；TURN 取全部立即档 + 排队档一条。
enum class ClaimTarget { STEP, TURN }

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
    // 进程内字段，不落盘——重启后由驱动器另起新号。
    val runId: String? = null,
    val automationTaskId: String? = null,
)

// 会话级双档待送达队列：立即档（nextStep，步边界生效）与排队档（nextTurn，整轮收口后取一条）。
// 由内核持有、按会话常驻；还在档位里 = 可撤回/可改，已被 claim 取走 = 已生效。
class SessionInbox(
    // 每次变更后的全量快照回调（内核用于落盘）；null = 不持久化。
    private val onMutated: ((List<PendingInput>) -> Unit)? = null,
) {

    // 立即档：步边界生效（FIFO）。
    private val nextStep = CopyOnWriteArrayList<PendingInput>()

    // 排队档：整轮收口后逐条生效（FIFO）。
    private val nextTurn = CopyOnWriteArrayList<PendingInput>()

    private val seq = AtomicLong(0)
    private val _steers = MutableStateFlow<List<InboxSteer>>(emptyList())
    private val _turns = MutableStateFlow<List<InboxTurn>>(emptyList())
    private val _pending = MutableStateFlow<List<PendingInput>>(emptyList())

    // 立即档快照。
    val steers: StateFlow<List<InboxSteer>> = _steers.asStateFlow()

    // 排队档快照。
    val turns: StateFlow<List<InboxTurn>> = _turns.asStateFlow()

    // 输入区详情与状态共用同一快照，立即档在前。
    val pending: StateFlow<List<PendingInput>> = _pending.asStateFlow()

    // 投一条立即插话（步边界生效）。
    fun offerSteer(
        message: PromptMessage,
        preview: String,
        parts: List<ChatMessagePart>? = null,
        source: RunSource = RunSource.USER,
        runId: String? = null,
    ): String = offer(PendingKind.STEER, nextStep, message, preview, parts, source, runId)

    // 投一条排队（整轮收口后生效）。
    fun offerTurn(
        message: PromptMessage,
        preview: String,
        parts: List<ChatMessagePart>? = null,
        source: RunSource = RunSource.USER,
        runId: String? = null,
        automationTaskId: String? = null,
    ): String = offer(PendingKind.TURN, nextTurn, message, preview, parts, source, runId, automationTaskId)

    private fun offer(
        kind: PendingKind,
        target: MutableList<PendingInput>,
        message: PromptMessage,
        preview: String,
        parts: List<ChatMessagePart>?,
        source: RunSource,
        runId: String?,
        automationTaskId: String? = null,
    ): String {
        val id = (if (kind == PendingKind.STEER) "s" else "t") + seq.incrementAndGet()
        target.add(PendingInput(id, kind, preview, message, parts, source, runId, automationTaskId))
        publish()
        return id
    }

    // 撤回一条；false = 已被取走。
    fun removeSteer(id: String): Boolean = remove(id)

    fun removeTurn(id: String): Boolean = remove(id)

    private fun remove(id: String): Boolean {
        val removed = nextStep.removeAll { it.id == id } or nextTurn.removeAll { it.id == id }
        if (removed) publish()
        return removed
    }

    // 原位改写一条尚未被取走的输入（不动档位与顺序）；false = 已被取走。
    fun replace(id: String, message: PromptMessage, preview: String, parts: List<ChatMessagePart>? = null): Boolean {
        val indexStep = nextStep.indexOfFirst { it.id == id }
        if (indexStep >= 0) {
            nextStep[indexStep] = nextStep[indexStep].copy(message = message, preview = preview, parts = parts)
            publish()
            return true
        }
        val indexTurn = nextTurn.indexOfFirst { it.id == id }
        if (indexTurn >= 0) {
            nextTurn[indexTurn] = nextTurn[indexTurn].copy(message = message, preview = preview, parts = parts)
            publish()
            return true
        }
        return false
    }

    // 升级为立即插话：把一条排队项挪到立即档尾部，下一个步边界生效；false = 不在排队档里。
    fun promote(id: String): Boolean {
        val index = nextTurn.indexOfFirst { it.id == id }
        if (index < 0) return false
        val item = nextTurn.removeAt(index)
        nextStep.add(item.copy(kind = PendingKind.STEER))
        publish()
        return true
    }

    // 领取：STEP 取走全部立即档；TURN 再多取一条排队。顺序 = 立即档在前、排队那条在后。
    fun claim(target: ClaimTarget): List<PendingInput> {
        val claimed = mutableListOf<PendingInput>()
        // 先全取立即档
        if (nextStep.isNotEmpty()) {
            claimed += nextStep.toList()
            nextStep.clear()
        }
        if (target == ClaimTarget.TURN && nextTurn.isNotEmpty()) {
            claimed += nextTurn.removeAt(0)
        }
        if (claimed.isNotEmpty()) publish()
        return claimed
    }

    // 立即档只读快照（不取走）：两段式领取（persist-then-claim）的读半段——
    // 落库成功前条目留在档，崩溃后仍在持久化队列里，不丢文本（对齐 ZCode persistUserPrompt-then-history）。
    fun peekSteers(): List<PendingInput> = nextStep.toList()

    // 两段式领取的确认半段：按 id 移除已落库条目（中途被 UI 撤回的 id 静默跳过）。
    fun confirmSteers(items: List<PendingInput>) {
        if (items.isEmpty()) return
        val ids = items.mapTo(mutableSetOf()) { it.id }
        if (nextStep.removeAll { it.id in ids }) publish()
    }

    // 取一条待送达输入（宿主送达用，逐条串行开轮）：立即档优先，其次排队档。
    fun takeNext(): PendingInput? {
        val next = when {
            nextStep.isNotEmpty() -> nextStep.removeAt(0)
            nextTurn.isNotEmpty() -> nextTurn.removeAt(0)
            else -> return null
        }
        publish()
        return next
    }

    // 撤下并取回一条（修改用：原文 parts 回填输入框）；已被取走 = null。
    fun removeAndGet(id: String): PendingInput? = removeInternal(nextStep, id) ?: removeInternal(nextTurn, id)

    // 按内核排队号摘一条（cancel 用：busy 时 Send 经内核路由入队的项）。
    fun removeByRunId(runId: String): PendingInput? =
        removeInternalBy(nextStep, runId) ?: removeInternalBy(nextTurn, runId)

    private fun removeInternal(list: MutableList<PendingInput>, id: String): PendingInput? {
        val index = list.indexOfFirst { it.id == id }
        if (index < 0) return null
        val item = list.removeAt(index)
        publish()
        return item
    }

    private fun removeInternalBy(list: MutableList<PendingInput>, runId: String): PendingInput? {
        val index = list.indexOfFirst { it.runId == runId }
        if (index < 0) return null
        val item = list.removeAt(index)
        publish()
        return item
    }

    // 是否还有任一档待发。
    fun hasPending(): Boolean = nextStep.isNotEmpty() || nextTurn.isNotEmpty()

    fun hasSteer(): Boolean = nextStep.isNotEmpty()

    fun hasTurn(): Boolean = nextTurn.isNotEmpty()

    // 启动恢复：按 kind 放回原档位，并把 seq 抬到已恢复 id 之后防撞车。
    fun restore(items: List<PendingInput>) {
        if (items.isEmpty()) return
        items.forEach { item ->
            if (item.kind == PendingKind.STEER) nextStep.add(item) else nextTurn.add(item)
            val n = item.id.drop(1).toLongOrNull()
            if (n != null) seq.updateAndGet { current -> maxOf(current, n) }
        }
        publish()
    }

    private fun publish() {
        val all = nextStep.toList() + nextTurn.toList()
        _steers.value = nextStep.map { InboxSteer(it.id, it.preview) }
        _turns.value = nextTurn.map { InboxTurn(it.id, it.preview) }
        _pending.value = all
        onMutated?.invoke(all)
    }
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

// 待发输入的落库行 id 前缀：同一条输入无论经插话落地（landSteer）还是驱动器送达（runSend）
// 都派生同一个确定性 id——崩溃后重投走 upsert 幂等，不产生重复行（两段式领取的配套件）。
const val INBOX_ROW_ID_PREFIX = "q_"

fun inboxRowId(itemId: String): String = INBOX_ROW_ID_PREFIX + itemId

// 待发输入的预览文本（输入区排队栏与内核路由共用；纯图/纯附件给占位词）。
fun pendingInputPreview(parts: List<ChatMessagePart>): String {
    val text = ChatInputMapper.userInputOf(parts).first.trim()
    return when {
        text.isNotEmpty() -> text.take(60)
        parts.any { it is ChatMessagePart.Image } -> "[图片]"
        else -> "[附件]"
    }
}
