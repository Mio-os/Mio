package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.ThinkingConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * 消息级操作（自 [ChatViewModel] 搬入宿主的协作类，2026-09-25 进程级宿主整改）：左右切版本、删除、
 * 编辑、思考档位直切。语义与搬入前逐行一致，差别只有两处：
 *  - 门卫从「全局 `uiState.generating`」改为 [ChatTimelineWriter.isGenerating]（**按显示会话判定**：
 *    别的会话在生成不再拦本会话的编辑操作）；
 *  - 协程从 `viewModelScope` 改为宿主 scope（进 Home 真换页不再中断一次删除/编辑的落库与刷新），
 *    `sessions.reload()` 改为显式 `reloadCurrent()`（不再有「读到别的会话」的可能）。
 */
internal class ChatMessageOps(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<ChatUiState>,
    private val selection: ChatSelection,
    private val assistantRepo: AssistantRepository,
    private val messageRepo: MessageRepository,
    private val sessionRepo: SessionRepository,
    /** 「思考」档位直切要解析当前协议（模型 → 提供商）：思考配置按协议各存一份（2026-10-13）。 */
    private val modelRepo: ModelRepository,
    private val providerRepo: Lazy<ProviderRepository>,
    private val greetings: ChatGreetingSeeder,
    private val sessions: ChatSessionManager,
    private val promptAssembler: Lazy<ChatPromptAssembler>,
    private val writer: ChatTimelineWriter,
    /** 「保存并提交」的用户消息编辑：落库新版本后触发重生成（宿主注入，避免与本类环形依赖）。 */
    private val regenerate: (String) -> Unit,
) {

    /** 左右切换版本：沿同组版本列表移动 [delta]（-1 上一个 / +1 下一个），越界忽略；虚拟开场白走内存预览切换（不落库）。 */
    fun onSwipeVersion(messageId: String, delta: Int) {
        if (writer.isGenerating(uiState.value.sessionId)) return
        if (greetings.swipeIfVirtual(messageId, delta)) return
        val versions = uiState.value.versions[messageId] ?: return
        val target = versions.getOrNull(versions.indexOf(messageId) + delta) ?: return
        scope.launch {
            messageRepo.selectVersion(target)
            sessions.reloadCurrent()
        }
    }

    /** 删除消息（级联删其子树），随后重载时间线；虚拟开场白 = 撤销本次预览（不落库、发送时不再播种）。 */
    fun onDeleteMessage(messageId: String) {
        if (writer.isGenerating(uiState.value.sessionId) || greetings.dismissIfVirtual(messageId)) return
        scope.launch {
            messageRepo.delete(messageId)
            val sid = uiState.value.sessionId
            if (!sid.isNullOrBlank()) sessionRepo.touch(sid)
            sessions.reloadCurrent()
        }
    }

    /** 编辑消息：落库前全文宏烘焙（ST script.js:8115 决策 A；正则不落库 = 方案 B，语义与偏差见 applyEditReceipt KDoc），替换该消息全部正文 Text（附件/思考/工具块原样保留树/版本结构）。ChatGPT 式「保存并提交」：编辑**用户消息** = 同轮开新版本分支（旧分支子树保留、切回可见）并自动重生成下方回复；编辑助手消息只落新版本不触发生成。虚拟开场白 = 只改内存预览文本（发送时才落库；编辑态预览不烘焙 = 文档化跳过，见 design/功能/编辑落库通道/方案.md）。 */
    fun onEditMessage(messageId: String, newText: String) {
        if (writer.isGenerating(uiState.value.sessionId) || greetings.editIfVirtual(messageId, newText)) return
        scope.launch {
            val target = uiState.value.messages.find { it.id == messageId } ?: return@launch
            val assistant = assistantRepo.getById(selection.currentAssistantId.value)
            // 分页回补（阶段 5 · AT_DEPTH 收口）：宏上下文的 history 必须是**完整链**（世界书注入位认 history.size，
            // 显示宏认链尾）；屏上 messages 已是驻留窗口 ⇒ 经唯一出口回补，未分页时零额外读、原样返回。
            val chain = sessions.chainForPrompt(uiState.value.sessionId, uiState.value.messages)
            val parts = promptAssembler.value.applyEditReceipt(assistant, selection.currentModelId.value, uiState.value.sessionId.orEmpty(), chain, target.parts, newText)
            val edited = messageRepo.editMessage(messageId, parts)
            sessions.reloadCurrent()
            // 保存并提交：新版本行已在时间线上（reload 后），从它重新生成本分支的第一条回复
            if (target.role == ChatRole.User) regenerate(edited.id)
        }
    }

    /**
     * 配置栏 / 顶栏「模型」选择（**会话级权威**，2026-10-26 用户拍板「session model ID 也做到会话级别」）：
     * 已建会话 = 写 `session.model_id`（本会话自己的模型，子代理与主会话同一机制：生成都读它）；
     * 新聊天态 = 直写助手出厂值（会话行还没有，出厂值就是当前生效配置）。
     * 无论哪支都同步一次选中态（`selection.selectModel`）：它是**显示/解析用的当前值**，不是真相源。
     */
    fun onModelSelect(modelId: String) {
        if (modelId.isBlank()) return
        selection.selectModel(modelId)
        scope.launch {
            val a = assistantRepo.getById(selection.currentAssistantId.value) ?: return@launch
            val sid = uiState.value.sessionId
            if (sid.isNullOrBlank()) {
                if (a.modelId != modelId) assistantRepo.upsert(a.copy(modelId = modelId))
            } else {
                val session = sessionRepo.getById(sid) ?: return@launch
                if (session.modelId != modelId) sessionRepo.upsert(session.copy(modelId = modelId))
            }
        }
    }

    /**
     * 配置栏「思考」档位直切（#47 分流写）：**已建会话 = 写本会话 config 快照**（助手行不动，
     * 不回溯其他会话）；**新聊天态（懒播种无行）= 直写助手**（出厂值，首落库定型带上）。
     * 只动当前模型所属协议那一份（思考配置按协议各一份，见 [ThinkingConfig]）。
     *
     * ⚠ **两个分支的数据面必须各归各的**（2026-10-26 事故修）：会话分支的**同值判据、clamp 档位表、
     * 写回基座**全部取会话快照（`c ?: SessionConfig.of(a)` 只是快照缺失时的整包回退）；
     * 助手那份配置在会话存在时一次都不许读——曾因两处都取助手 cfg，导致「助手停在哪一档、
     * 哪一档在会话里就点不动」（默认助手停「中」⇒ 只能 关闭/低/高），且切档会把助手
     * template/levels 反向烧回快照。尺子统一在 [withThinkingLevel]。
     */
    fun onThinkingLevelSelect(index: Int) {
        scope.launch {
            val a = assistantRepo.getById(selection.currentAssistantId.value) ?: return@launch
            val type = currentProviderType(a)
            val sid = uiState.value.sessionId
            if (sid.isNullOrBlank()) {
                // 新聊天态：会话行还不存在，出厂值就是当前生效配置
                val next = a.thinking.withThinkingLevel(type, index)
                if (next != a.thinking) assistantRepo.upsert(a.copy(thinking = next))
            } else {
                // 已建会话：基座 = 会话快照（判据与 clamp 全在快照上）
                sessionRepo.updateConfig(sid) { c -> (c ?: SessionConfig.of(a)).withThinkingLevel(type, index) }
            }
        }
    }

    /**
     * 配置弹窗「思考」详情页的**整包**编辑（模板 / 档位表 / 选中位）：分流写与档位直切同款——
     * 已建会话 = 写本会话 config 快照（助手行不动、不回溯他人会话）；新聊天态 = 直写助手出厂值。
     * 只动当前模型所属协议那一份；整包一次 `copy` 落库（拆三路写会露「模板已换、档位表未换」中间态）。
     */
    fun onThinkingConfigChange(next: ThinkingConfig) {
        scope.launch {
            val a = assistantRepo.getById(selection.currentAssistantId.value) ?: return@launch
            val type = currentProviderType(a)
            val sid = uiState.value.sessionId
            if (sid.isNullOrBlank()) {
                val merged = a.thinking.withThinkingConfig(type, next)
                if (merged != a.thinking) assistantRepo.upsert(a.copy(thinking = merged))
            } else {
                sessionRepo.updateConfig(sid) { c -> (c ?: SessionConfig.of(a)).withThinkingConfig(type, next) }
            }
        }
    }

    /**
     * 当前生效协议：`selection.currentModelId.ifBlank { assistant.modelId }` → 模型 → 提供商 → 类型。
     * 与请求侧（[ChatGenerationRunner]）逐字同款解析，且与页面侧（[com.mine.minechat.core.model.providerTypeOf]）
     * 同一函数 ⇒ 三处不可能各说各话。未知（未选模型 / 已删）回落 OpenAI 口径。
     */
    private suspend fun currentProviderType(assistant: Assistant): ProviderType {
        val modelId = selection.currentModelId.value.ifBlank { assistant.modelId }
        if (modelId.isBlank()) return ProviderType.OpenAI
        val model = modelRepo.getById(modelId) ?: return ProviderType.OpenAI
        return providerRepo.value.getById(model.providerId)?.type ?: ProviderType.OpenAI
    }

    /**
     * 配置栏「采样」双值（温度 / Top-p，2026-10-26 进会话私有配置层）——**分流写**同思考/压缩：
     * 已建会话 = 写本会话 config 快照（助手页改采样不回溯本会话）；新聊天态 = 直写助手出厂值。
     * `null` = 关闭（该键不进请求体）是**显式值**，不是「未配置」，故判据一律 `==` 比的是快照自身。
     * 一次 `copy` 同写两值 = 一次落库（分两次写会露中间态）。
     */
    fun onSamplingChange(temperature: Float?, topP: Float?) {
        scope.launch {
            val a = assistantRepo.getById(selection.currentAssistantId.value) ?: return@launch
            val sid = uiState.value.sessionId
            if (sid.isNullOrBlank()) {
                if (temperature != a.temperature || topP != a.topP) {
                    assistantRepo.upsert(a.copy(temperature = temperature, topP = topP))
                }
            } else {
                sessionRepo.updateConfig(sid) { c -> (c ?: SessionConfig.of(a)).withSampling(temperature, topP) }
            }
        }
    }

    /**
     * 配置栏「上下文压缩」弹窗的两个必填输入框（#47 分流写）：已建会话 = 写 config 快照
     * （快照后本会话压缩自成一体，助手页改出厂值不回溯）；新聊天态 = 直写助手。
     * 一次 `copy` 同写两值 = 一次落库：分两次写会中间态落库（只改了一项的行被别的读方看到）。
     *
     * ⚠ 同值判据同样**只比会话快照**（2026-10-26 一并修）：曾比助手出厂值 ⇒ 会话里把两值改走后，
     * 再想改回「与助手相同的值」会被静默吞掉（第二个死值实例）。尺子见 [withCompressParams]。
     */
    fun onCompressParamsChange(targetTokens: Int, keepPercent: Int) {
        scope.launch {
            val a = assistantRepo.getById(selection.currentAssistantId.value) ?: return@launch
            val sid = uiState.value.sessionId
            if (sid.isNullOrBlank()) {
                if (targetTokens != a.compressTargetTokens || keepPercent != a.compressKeepPercent) {
                    assistantRepo.upsert(a.copy(compressTargetTokens = targetTokens, compressKeepPercent = keepPercent))
                }
            } else {
                sessionRepo.updateConfig(sid) { c ->
                    (c ?: SessionConfig.of(a)).withCompressParams(targetTokens, keepPercent)
                }
            }
        }
    }

    /**
     * 配置栏「压缩模型」（2026-10-27 用户令接入会话入口——数据面本就是会话字段、此前会话层无入口）。
     * 分流写同采样/压缩双值：已建会话 = 写 config 快照；新聊天态 = 直写助手出厂值。
     * 空串 = 解绑（运行期回落聊天模型）；同值判据只比快照自身，尺子见 [withCompressModel]。
     */
    fun onCompressModelChange(modelId: String) {
        scope.launch {
            val a = assistantRepo.getById(selection.currentAssistantId.value) ?: return@launch
            val sid = uiState.value.sessionId
            if (sid.isNullOrBlank()) {
                if (modelId != a.compressModelId) assistantRepo.upsert(a.copy(compressModelId = modelId))
            } else {
                sessionRepo.updateConfig(sid) { c -> (c ?: SessionConfig.of(a)).withCompressModel(modelId) }
            }
        }
    }
}