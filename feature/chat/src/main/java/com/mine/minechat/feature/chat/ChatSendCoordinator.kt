package com.mine.minechat.feature.chat

import android.app.Application
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.AgentSessionContext
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.feature.chat.attachments.promoteToUpload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * 「点发送」这条动作链。
 * 拆法与 [ChatRegenerator] / [ChatMessageOps] 一致：宿主只做装配与串联，每个动作一个协作类。
 *
 * 链路的时序契约（**逐字保留自宿主**，任何一行顺序都有理由）：
 *  ① 门卫 [ChatTimelineWriter.isGenerating]（同会话在飞则拦）+ 无助手门卫（内存空指针**同步**拒绝，
 * 草稿/附件原地保留，根治）→ ② 点击瞬间**同步**快照助手 id 与历史 →
 *  ③ 登记在飞生成（同步，先于任何 suspend：门卫当场生效 + 「等待首响应」转圈立刻上屏）→ ④ 乐观上屏 →
 *  ⑤ 协程内校验助手未变且仍存在（失效则撤回乐观气泡 + **恢复草稿与待发附件** + Snackbar 告知，
 * 用户输入不丢，根治旧「静默吞消息」）→ ⑥ 建/收养会话 →
 *  ⑦ 附件改名进已发目录 → ⑧ **发送前压缩**（阶段 4；未越闸 / 失败 / 超时一律原链照发）→
 *  ⑨ 落库用户消息 → ⑩ 选中会话 → ⑪ 生成。
 *
 * ⚠ ⑧ 必须排在 ⑨ **之前**：压缩要往链的缝上插摘要行，而 `insertSummary` 的门卫要求被折叠的末条**有下游**
 * （此刻下游 = 保留段，恒成立）且是它那一组的选中行；用户行先落库会让「判定用的链」与「落库的链」错位。
 *
 * ⚠ ⑧⑨ 消费的 history 必须是**完整链**：屏上 `messages` 已是分页驻留窗口，
 * 交出去会缩 `history.size`（AT_DEPTH 注入位挪位）⇒ 本链路在 ⑦ 之后经 `sessions.chainForPrompt` 回补一次。
 *
 * ⚠ **取消语义（阶段 4 定）**：⑥ 之后按下「停止」只作用于**压缩**、不作用于**本条消息**——压缩是纯增强且耗时
 * （整体超时 60s，取消可及窗口从毫秒级放大到分钟级），取消当场降级成「本轮不压、原链照发」（与失败降级同款）；
 * 而本条消息在 ③ 已登记（转圈上屏、草稿已清），若让取消穿透到 ⑨，乐观气泡会成幽灵（库里没有 / 屏上有 /
 * 还留在切会话缓存里），用户正文与草稿同时丢。故 ⑨⑩⑪ 包 `NonCancellable`（只改取消语义、不换调度器）；
 * **生成本身不入此列**——已取消就不起生成，终局 =「消息已发出、回复已停止」，与生成中途按停止的观感一致。
 *
 * ⑦：附件在挑选时只落到**待发目录**（cacheDir/pending），只有真要落库了才
 * `renameTo` 进已发目录（filesDir/upload）——「没发出去的文件」从此有确定的归属地（待发目录整目录可盲删），
 * 不必再给每条漏路径打补丁。**改名必须早于落库**：行一落库就是「已发文件必须有引用」的判据来源。
 */
internal class ChatSendCoordinator(
    private val application: Application,
    private val uiState: MutableStateFlow<ChatUiState>,
    private val selection: ChatSelection,
    private val assistantRepo: AssistantRepository,
    private val sessionRepo: SessionRepository,
    private val sessions: ChatSessionManager,
    private val greetings: ChatGreetingSeeder,
    private val writer: ChatTimelineWriter,
    private val launcher: ChatGenerationLauncher,
    private val runner: ChatGenerationRunner,
    /** 发送前压缩钩子（判定 / 摘要落库 / 给出本轮该用的链；实现见 [ChatCompressor]）。 */
    private val compressor: ChatCompressor,
    /** 界面级提示（不落通知）：仅「已切换助手，本次发送已取消」一处，语义与 Phase 1 逐字一致。 */
    private val errorEvents: MutableSharedFlow<String>,
    /** 生成中插话的两层投递口（见 [AgentFeedHub]）；未在生成时返回 false，回退到普通发送。 */
    private val feed: AgentFeedHub,
    /** 插话状态机（P1-1 由宿主持有：ChatScreen 每帧读 canUndoSteer，不能为此构造整个 sender）。 */
    private val steerCtl: ChatSteerController,
) {

    /** 有可撤回的插话 = 输入区按钮显示「↓ 取消插话」（现取，见 [ChatSteerController.canUndo]）。 */
    fun canUndoSteer(): Boolean = steerCtl.canUndo()

    /** 常规发送（读草稿）。 */
    fun send() {
        val s = uiState.value
        sendText(s.draft, s.attachments)
    }

    /** T3/T6 程序化发送：不读/不写草稿、不清附件（定时唤醒 / 后台事件注入专用，文本必填）。 */
    fun sendProgrammatic(text: String) {
        if (text.isBlank()) return
        sendText(text, emptyList(), programmatic = true)
    }

    /**
     * 生成中「插话」（steer）：**next-turn 语义**（用户拍板 2026-11-02）——只入队，**不注入当前回合**；
     * 本 run 完整收口后由宿主把它作为**新的用户消息**发出（新开一轮，见 ChatGenerationHostActions.redirectSteer）。
     * 投递成功后按钮转为「↓ 取消插话」，直到该条被送达（状态机见 [ChatSteerController]）。
     */
    fun steer(): Boolean = steerCtl.steer()

    /** 撤回刚插入且尚未被消费的插话：草稿与附件原样回到输入框。 */
    fun undoSteer(): Boolean {
        return when (steerCtl.undo()) {
            SteerUndoResult.REMOVED -> true
            // 已被下一步消费：收不回来了，必须出声（静默失败会让用户以为撤回成功）
            SteerUndoResult.TOO_LATE -> {
                errorEvents.tryEmit("插话已随上一轮发出，无法撤回")
                false
            }
            SteerUndoResult.NONE -> false
        }
    }

    /** 生成中「排到下一条」（followup）：本回合收口后自动开新一轮，**走正常发送链路落库**。 */
    fun queueNextTurn(): Boolean = steerCtl.queueNextTurn()

    /**
     * 插话送达（next-turn 语义）：本轮已收口，把插话当作**新的用户消息**走完整发送链路
     * （建会话 / 落库 / 起新生成）；文本与图片原样带上。
     */
    fun sendRedirect(parts: List<ChatMessagePart>) {
        val text = parts.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
        sendText(text, parts.filterNot { it is ChatMessagePart.Text })
    }

    private fun sendText(rawText: String, attachments: List<ChatMessagePart>, programmatic: Boolean = false) {
        val s = uiState.value
        // 生成中：把这次发送当作「插话」投进在飞循环（没有在飞循环才走下面的常规链路）
        if (writer.isGenerating(s.sessionId) && !programmatic) {
            if (steer()) return
        }
        if (writer.isGenerating(s.sessionId)) return
        // 无助手门卫（同步）：无当前助手 = 发送前置条件不成立，原地拒绝——不上乐观气泡、不清草稿、
        // 不丢附件。旧路径在协程内才发现 null → 撤回气泡 + 草稿已清 + 附件已丢 + 零提示 = 输入凭空
        // 消失（真机复现「消息飞了」）。内存空指针同步可判，不必等协程查库。
        if (selection.currentAssistantId.value.isBlank()) {
            errorEvents.tryEmit("未选择助手，请在侧边栏选择助手")
            return
        }
        val text = rawText.trim()
        if (text.isEmpty() && attachments.isEmpty()) return

        // 附件在前、文本在后，合成一条用户消息 parts（图片/文件/文本按添加顺序）
        val parts = buildList {
            addAll(attachments)
            if (text.isNotBlank()) add(ChatMessagePart.Text(text))
        }

        // 点击瞬间同步快照目标助手（内存读）：协程据此校验与取卡，中途被切助手 → 撤回本次发送
        val assistantId = selection.currentAssistantId.value
        // 同步快照「发送前是否已有会话」= 压缩的前置条件（新会话首发无可压；且虚拟开场白不在库，不能进压缩判定）
        val previousSessionId = selection.selectedSessionId.value
        // 提示词用「发送前」的历史（不含本条用户输入）；新聊天态只保留**属于目标助手**的虚拟开场白——
        // 快速切换+发送时异步管线可能尚未清掉旧会话残影，直接入 history 会污染新助手提示词并跨会话挂 parent 链
        val history = if (previousSessionId.isNullOrBlank()) {
            s.messages.filter { greetings.isVirtual(it.id) && greetings.isPendingFor(assistantId) }
        } else {
            s.messages
        }
        val userId = sessions.nextId()
        val userMessage = ChatMessage(
            id = userId,
            role = ChatRole.User,
            parts = parts,
            swipeGroupId = userId,
        )
        // 消毒过的乐观现场 = 净化 history（匹配的虚拟开场白保留，DB 重载后由真开场白原位替换）+ 本条用户消息
        val optimistic = history + userMessage
        val replyId = sessions.nextId()
        // 登记在飞生成（**同步**，先于任何 suspend）：门卫当场生效（同窗口连点第二次发送被拦），
        // 且「等待首响应」的转圈立刻上屏。新聊天槽位的 sessionId 暂为 null，落库后由 attachSession 定死。
        writer.register(LiveGeneration(replyId = replyId, sessionId = s.sessionId, assistantId = assistantId))
        uiState.update {
            it.copy(
                messages = optimistic,
                draft = if (programmatic) it.draft else "",
                attachments = if (programmatic) it.attachments else emptyList(),
                // 新一轮开始：清上一轮残留的临时气泡（已领取的早已被真行顶掉）
                pendingSteers = emptyList(),
            )
        }

        // 执行权交给内核（T1.4a）：job 由内核持有/排队/取消；新聊天尚无会话 id 时用令牌当键
        // 本轮真实会话 id：收尾时插话送达要用（新聊天首发要等 ensureSession 落库后才有）
        var runSessionId: String? = previousSessionId
        launcher.launch(replyId, s.sessionId ?: replyId, steerSession = { runSessionId }) {
            try {
            // 点击后被切助手 / 助手已删（悬空指针）：目标失效 → 撤回乐观气泡 + **恢复草稿与待发附件**
            // + Snackbar 告知（两态各有文案）。用户输入不丢：文本回输入栏、附件回待发列表（文件从未
            // promote 出待发目录，留在原地即回到发送前状态，无孤儿风险）。
            val assistant = if (selection.currentAssistantId.value == assistantId) assistantRepo.getById(assistantId) else null
            val switched = selection.currentAssistantId.value != assistantId
            if (switched || assistant == null) {
                uiState.update { st ->
                    st.copy(
                        messages = st.messages.filterNot { m -> m.id == userId },
                        draft = if (programmatic) st.draft else if (text.isBlank()) st.draft else text,
                        attachments = if (programmatic) {
                            st.attachments
                        } else if (attachments.isEmpty()) {
                            st.attachments
                        } else {
                            attachments
                        },
                    )
                }
                errorEvents.tryEmit(
                    if (switched) "已切换助手，本次发送已取消" else "当前助手已不存在，请在侧边栏重新选择"
                )
                return@launch
            }
            // 无会话则新建；先收养（同步写 uiState.sessionId + 乐观现场缓存，掐死在飞 switchSession(null) 的迟到清屏），
            // 再落库用户消息（新会话首发时其内先播种开场白）、最后选中会话（触发重载，读到已落库的消息）
            val session = sessions.ensureSession(assistant)
            runSessionId = session.id
            // 附件「待发 → 已发」改名：就在落库前这一步。上屏的乐观气泡、落库、提示词三处必须用同一份改写后的
            // parts——气泡若还指着已改名的旧路径就会图裂。无附件时 parts 恒等，连列表都不重建（免无谓重组）。
            val persistedParts = if (attachments.isEmpty()) parts else promoteToUpload(application, parts)
            val persistedOptimistic = if (persistedParts === parts) {
                optimistic
            } else {
                val rewritten = userMessage.copy(parts = persistedParts)
                uiState.update { st ->
                    st.copy(messages = st.messages.map { m -> if (m.id == userId) rewritten else m })
                }
                history + rewritten
            }
            sessions.adoptSession(session.id, persistedOptimistic)
            // 紧邻上一行且同为同步调用：新聊天槽位（live.sessionId=null）到真实会话的重绑只在这两行之间
            // 短暂不一致，UI 收集器（AndroidUiDispatcher，下一帧才跑）看不到这一瞬，不会有「转圈闪一下」。
            writer.attachSession(replyId, session.id)
            // ★ 发送前压缩（§5.1 滞回 + 先压后发）：必须在 appendUser **之前**——摘要要挂进链的缝上，
            // 而落库门卫要求 foldedToId 有下游（此刻下游 = 保留段，恒成立）；用户行先落库会让新链变长、
            // 判定链与落库链错位。失败/超时/未越闸一律原链照发（§5.1 失败降级，绝不阻塞发送）。
            // 压缩期间被取消（用户按停止 / 作用域销毁）同样降级为原链照发——取消只砍压缩，不砍本条消息（见类 KDoc）。
            // 引擎侧不会把自身超时混进来：整体超时在 ContextCompressor 内已转成 Failed（§7.2），
            // 透传到这里的 CancellationException 只可能是外部取消。
            // ★ 发送前分页回补（阶段 5 · AT_DEPTH 收口）：屏上 `messages` 自阶段 5 起是**驻留窗口**（链尾一段），
            // 直接喂 prompt 会缩 `history.size` ⇒ 静默挪世界书 AT_DEPTH 的注入位（台账 #15 明写这是 bug）。
            // [ChatSessionManager.chainForPrompt] 是唯一出口：窗口完整（未分页）时零额外读、原样返回；
            // 不完整或状态未知时读回全链。读期间被取消（用户按停止）→ 降级用窗口快照：
            // 窗口恒以链尾收尾 ⇒ parent 锚不受影响；且取消态下 ⑪ 本就不会起生成（见末尾 isActive 判据）。
            val chain = try {
                sessions.chainForPrompt(previousSessionId, history)
            } catch (_: CancellationException) {
                history
            }
            val sent = try {
                if (previousSessionId.isNullOrBlank()) {
                    SendHistory(chain, compressed = false)
                } else {
                    compressor.forSend(assistant, session.id, chain, text)
                }
            } catch (_: CancellationException) {
                // 刻意吞掉（不 rethrow）：取消语义已由「⑨ 起 NonCancellable + 末尾 isActive 判据」接管
                SendHistory(chain, compressed = false)
            }
            // ⑨⑩⑪ + 收尾：NonCancellable 保「发送已登记 ⇒ 本条必落库」（见类 KDoc 的取消语义）
            var appended = false
            withContext(NonCancellable) {
                // 落库用户消息：parent 锚取链末条**真消息**，压缩只在链中间插行、不动链尾 ⇒ 锚不受影响。
                // false = 会话在链路中途被删（墓碑命中）：不选中、不 touch、不起生成，直接静默收尾。
                appended = writer.appendUser(session.id, userId, persistedParts, chain, assistant)
                if (appended) {
                    // 真压过 ⇒ 摘要行已在库而屏上还是压缩前那条链：重载一次把摘要卡带上屏（否则要等本轮落库收尾）
                    if (sent.compressed) sessions.reload(session.id)
                    selection.selectSession(session.id)
                    // 发消息 → 刷新「最后活跃时间」，会话列表落到最新日期并上浮
                    sessionRepo.touch(session.id)
                }
            }
            if (!appended) return@launch

            // 已取消（本轮多半压在压缩上）⇒ 不起生成：上面那段落库已把本条消息钉进库里，屏上是真实气泡
            if (currentCoroutineContext().isActive) {
                // 派发上下文：本轮生成在哪条会话里干活、终稿是哪条消息，
                // agent_run 从这里读归属与出生锚——切会话不串台、孙代不冒充兄弟。
                withContext(AgentSessionContext(session.id, replyId)) {
                    launcher.runFor(session.id) {
                        runner.generate(
                            assistant = assistant,
                            // 会话 config 快照（#47：生成零引用；null = 哨兵，effectiveConfig 内回退一次）
                            sessionConfig = session.config,
                            // 会话自己的模型（会话级权威；null/空 = 回退全局选中态与助手）
                            sessionModelId = session.modelId,
                            history = sent.chain,
                            userInput = persistedParts,
                            onFirstToken = { writer.markFirstToken(replyId) },
                            onRoundAwaiting = { writer.markRoundAwaiting(replyId) },
                            persist = { p, modelId, usage, lastUsage, stats, startedAt, finishedAt ->
                                writer.persistReply(replyId, session.id, userId, p, modelId, usage, lastUsage, stats, startedAt, finishedAt)
                            },
                            onDelta = { p -> writer.updateParts(replyId, p) },
                        )
                    }
                }
            }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // 发送链路中途被删（会话行已不在 / 墓碑命中）等：撤回在飞态并按普通失败提示；
                // 不能让未捕获异常穿透到进程（原先 appendUser 的 FK 异常会直接崩 App）。
                writer.remove(replyId)
                errorEvents.tryEmit(generationErrorText(e))
            }
        }
    }
}
