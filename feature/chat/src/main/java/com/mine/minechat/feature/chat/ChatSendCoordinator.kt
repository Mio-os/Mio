package com.mine.minechat.feature.chat

import android.app.Application
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

// 「点发送」动作链（宿主只做装配与串联，每个动作一个协作类）：
// 门卫 → 同步快照助手/历史 → 同步登记在飞生成 → 乐观上屏 → 协程内校验助手未变（失效撤回+恢复草稿附件）
// → 建/收养会话 → 发送前压缩 → 落库用户消息 → 选中会话 → 生成。
// 取消语义：⑥ 后按「停止」只作用于压缩（降级原链照发），本条消息必落库（⑨⑩⑪ 包 NonCancellable）；
// 压缩与落库消费的 history 必须经 chainForPrompt 回补完整链（屏上 messages 是分页驻留窗口）。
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
    // 发送前压缩钩子（判定/摘要落库/给出本轮该用的链；实现见 ChatCompressor）。
    private val compressor: ChatCompressor,
    // 界面级提示（不落通知）：仅「已切换助手，本次发送已取消」一处。
    private val errorEvents: MutableSharedFlow<String>,
    // 待发输入控制（排队/升级/改/删由宿主持有，UI 不为此构造整个 sender）。
    private val steerCtl: ChatSteerController,
    // 会话 busy 单一判据（宿主注入：内核态 ∪ 表现在飞令牌）。旧判据只看 _live——
    // 插话段切换摘/登记令牌的瞬窗会假阴性，双发造兄弟行（2026-11-13 案）；内核态是更长更稳的真相。
    private val isSessionBusy: (String?) -> Boolean,
    private val kernel: com.mine.minechat.core.kernel.AgentKernel,
) {

    // 常规发送（读草稿）：空闲 = 发送；生成中 = 排队（见 sendText）。
    fun send() {
        val s = uiState.value
        sendText(s.draft, s.attachments, fromDraft = true)
    }

    // 生成中「排队」：只入队 nextTurn，不注入当前轮；本轮完整收口后由宿主作为新用户消息发出（开新一轮）。
    // 要立即生效则在输入框上方栏点 ↑，升级到 nextStep（ChatSteerController.promote）。
    fun queueNextTurn(): Boolean = steerCtl.queueNextTurn()

    // 升级一条排队项为立即插话（当前轮下一个步边界生效）。
    fun promotePending(id: String): Boolean = steerCtl.promote(id)

    // 撤回一条待发输入。
    fun removePending(id: String): Boolean = steerCtl.remove(id)

    // 修改一条待发输入：撤下队列、原文回填输入框。
    fun editPending(id: String): Boolean = steerCtl.edit(id)

    // 插话送达（next-turn 语义）已随 2026-11-13 单队列改造退役：待发输入由内核驱动器收口即续跑消费，
    // 不再经宿主重发（redirectSteer/sendRedirect 链路整体拆除——双队列交接竞态的病灶之一）。

    private fun sendText(rawText: String, attachments: List<ChatMessagePart>, fromDraft: Boolean) {
        val s = uiState.value
        // 生成中：这次发送 = 排队（等本轮完整收口，内核驱动器续跑消费）。要立即生效，由输入框上方栏的 ↑ 升级。
        // 排的是本条内容（重投递=那条插话，草稿=草稿版入口自清），被拦下也无损回排。
        val sessionId = s.sessionId
        val resuming = sessionId != null && kernel.isSendHeld(sessionId)
        if (!resuming && isSessionBusy(sessionId)) {
            if (fromDraft) queueNextTurn() else steerCtl.queueNextTurn(rawText, attachments)
            return
        }
        // 无助手门卫（同步）：无当前助手原地拒绝——不上乐观气泡、不清草稿、不丢附件（内存空指针同步可判，不必等协程查库）。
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
        val replyId = sessions.nextId()
        if (sessionId != null && !kernel.reserveUserSend(sessionId, replyId)) {
            if (fromDraft) queueNextTurn() else steerCtl.queueNextTurn(rawText, attachments)
            return
        }
        // 提示词用「发送前」的历史（不含本条用户输入）；新聊天态只保留属于目标助手的虚拟开场白
        // （防旧会话残影污染新助手提示词并跨会话挂 parent 链）。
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
        // 登记在飞生成（同步，先于任何 suspend）：门卫当场生效（同窗口连点第二次发送被拦），「等待首响应」转圈立刻上屏。
        // 新聊天槽位的 sessionId 暂为 null，落库后由 attachSession 定死。
        // 模型快照：本条消息的模型身份就此定死（落库值与生成中图标同源），中途切模型不回溯本条。
        // 空 = 选中态尚未定（会回落助手出厂模型）⇒ 交 null，消息头按「当前模型」兜底。
        val liveModelId = selection.currentModelId.value.takeIf { it.isNotBlank() }
        fun showOptimistic(visibleHistory: List<ChatMessage>) {
            writer.register(LiveGeneration(
                replyId = replyId, sessionId = sessionId, assistantId = assistantId, modelId = liveModelId,
            ))
            sessions.cancelPage()
            uiState.update { state ->
                if (state.sessionId != sessionId || state.newerCount > 0) state
                else state.copy(messages = visibleHistory + userMessage)
            }
        }
        uiState.update { it.copy(draft = "", attachments = emptyList()) }
        if (!resuming) showOptimistic(history)

        // 执行权交给内核：构建器做提交前准备，完成后交数据请求——生成本体在内核装配的 core:agent/orchestrate/TurnPipelines（FREE/FLOW 分派也在那）。
        var runSessionId: String? = previousSessionId
        launcher.launch(replyId, sessionId ?: replyId, steerSession = { runSessionId }, reservedSessionId = sessionId) {
            // 点击后被切助手/助手已删：目标失效 → 撤回乐观气泡 + 恢复草稿与待发附件 + Snackbar 告知（两态各有文案）。用户输入不丢。
            val assistant = if (selection.currentAssistantId.value == assistantId) assistantRepo.getById(assistantId) else null
            val switched = selection.currentAssistantId.value != assistantId
            if (switched || assistant == null) {
                uiState.update { st ->
                    st.copy(
                        messages = st.messages.filterNot { m -> m.id == userId },
                        draft = if (text.isBlank()) st.draft else text,
                        attachments = if (attachments.isEmpty()) st.attachments else attachments,
                    )
                }
                errorEvents.tryEmit(
                    if (switched) "已切换助手，本次发送已取消" else "当前助手已不存在，请在侧边栏重新选择"
                )
                return@launch null
            }
            // 无会话则新建；先收养（同步写 uiState.sessionId + 乐观现场缓存，掐死在飞 switchSession(null) 的迟到清屏），
            // 再落库用户消息（新会话首发时其内先播种开场白）、最后选中会话（触发重载，读到已落库的消息）
            if (resuming) showOptimistic(uiState.value.messages)
            val session = if (sessionId == null) sessions.ensureSession(assistant)
                else sessionRepo.getById(sessionId) ?: return@launch null
            runSessionId = session.id
            if (previousSessionId.isNullOrBlank()) sessions.adoptSession(session.id, optimistic)
            // 紧邻上一行且同为同步调用：新聊天槽位到真实会话的重绑只在这两行之间短暂不一致，
            // UI 收集器（下一帧才跑）看不到这一瞬，不会有「转圈闪一下」。
            writer.attachSession(replyId, session.id)
            // ★ 发送前压缩：必须在 appendUser 之前——摘要要挂进链的缝上，落库门卫要求 foldedToId 有下游
            // （此刻下游 = 保留段，恒成立）。失败/超时/未越闸/被取消一律降级原链照发（取消只砍压缩，
            // 不砍本条消息；引擎侧超时已转成 Failed，透传到这里的 CancellationException 只可能是外部取消）。
            // ★ 发送前分页回补：屏上 messages 是驻留窗口（链尾一段），直接喂 prompt 会缩 history.size
            // ⇒ 静默挪世界书 AT_DEPTH 的注入位。chainForPrompt 是唯一出口（窗口完整时零额外读、原样返回）；
            // 读期间被取消 → 降级用窗口快照：窗口恒以链尾收尾 ⇒ parent 锚不受影响，且取消态下不起生成。
            val chain = try {
                sessions.chainForPrompt(previousSessionId, history, refresh = resuming)
            } catch (_: CancellationException) {
                if (s.newerCount == 0) history else withContext(NonCancellable) {
                    sessions.chainForPrompt(previousSessionId, history)
                }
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
            val storedUser = withContext(NonCancellable) {
                // 落库用户消息：parent 锚取链末条**真消息**，压缩只在链中间插行、不动链尾 ⇒ 锚不受影响。
                // false = 会话在链路中途被删（墓碑命中）：不选中、不 touch、不起生成，直接静默收尾。
                val stored = writer.appendUser(session.id, userId, parts, chain, assistant)
                if (stored != null) {
                    if (stored.parts != parts) uiState.update { state ->
                        state.copy(messages = state.messages.map { message ->
                            if (message.id == userId) message.copy(parts = stored.parts) else message
                        })
                    }
                    // 真压过 ⇒ 摘要行已在库而屏上还是压缩前那条链：重载一次把摘要卡带上屏（否则要等本轮落库收尾）
                    if (s.newerCount > 0) sessions.jumpToLatest(session.id)
                    else if (sent.compressed) sessions.reload(session.id)
                    selection.selectSession(session.id)
                    // 发消息 → 刷新「最后活跃时间」，会话列表落到最新日期并上浮
                    sessionRepo.touch(session.id)
                }
                stored
            } ?: return@launch null

            // 已取消（本轮多半压在压缩上）⇒ 不提交：上面那段落库已把本条消息钉进库里，屏上是真实气泡
            if (currentCoroutineContext().isActive) {
            // ⑪ 生成：只交数据——replyId/persistedUserId/promptHistory 全是提交前事实；FREE/FLOW 分派在内核装配的 TurnPipelines。
                com.mine.minechat.core.agent.TurnRequest.Send(
                    sessionId = session.id,
                    context = com.mine.minechat.core.model.RunContext.user(session.id),
                    input = storedUser.parts,
                    replyId = replyId,
                    persistedUserId = userId,
                    promptHistory = sent.chain,
                    assistantId = assistantId,
                )
            } else null
        }
    }
}
