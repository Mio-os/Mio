package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

// 消息级操作：左右切版本、删除、编辑。门卫 = ChatTimelineWriter.isGenerating（按显示会话判定）；
// 协程用宿主 scope（进 Home 不中断落库），重载用显式 reloadCurrent()。
internal class ChatMessageOps(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<ChatUiState>,
    private val selection: ChatSelection,
    private val assistantRepo: AssistantRepository,
    private val messageRepo: MessageRepository,
    private val sessionRepo: SessionRepository,
    private val greetings: ChatGreetingSeeder,
    private val sessions: ChatSessionManager,
    private val promptAssembler: Lazy<ChatPromptAssembler>,
    private val writer: ChatTimelineWriter,
    // 「保存并提交」的用户消息编辑：落库新版本后触发重生成（宿主注入，避免环形依赖）。
    private val regenerate: (String) -> Unit,
) {

    // 左右切换版本：沿同组版本列表移动 delta（-1 上一个 / +1 下一个），越界忽略；虚拟开场白走内存预览切换（不落库）。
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

    // 删除消息（级联删其子树），随后重载时间线；虚拟开场白 = 撤销本次预览（不落库、不再播种）。
    fun onDeleteMessage(messageId: String) {
        if (writer.isGenerating(uiState.value.sessionId) || greetings.dismissIfVirtual(messageId)) return
        scope.launch {
            messageRepo.delete(messageId)
            val sid = uiState.value.sessionId
            if (!sid.isNullOrBlank()) sessionRepo.touch(sid)
            sessions.reloadCurrent()
        }
    }

    // 编辑消息：落库前全文宏烘焙，替换该消息全部正文 Text（附件/思考/工具块原样保留树/版本结构）。
    // 编辑用户消息 = 同轮开新版本分支（旧分支子树保留）并自动重生成下方回复；编辑助手消息只落新版本不触发生成；
    // 虚拟开场白 = 只改内存预览文本（发送时才落库）。
    fun onEditMessage(messageId: String, newText: String) {
        if (writer.isGenerating(uiState.value.sessionId) || greetings.editIfVirtual(messageId, newText)) return
        scope.launch {
            val target = uiState.value.messages.find { it.id == messageId } ?: return@launch
            val assistant = assistantRepo.getById(selection.currentAssistantId.value)
            // 宏上下文的 history 必须是完整链（世界书注入位认 history.size，显示宏认链尾）
            // ⇒ 经唯一出口回补，未分页时零额外读、原样返回。
            val chain = sessions.chainForPrompt(uiState.value.sessionId, uiState.value.messages)
            val parts = promptAssembler.value.applyEditReceipt(assistant, selection.currentModelId.value, uiState.value.sessionId.orEmpty(), chain, target.parts, newText)
            val edited = messageRepo.editMessage(messageId, parts)
            sessions.reloadCurrent()
            // 保存并提交：新版本行已在时间线上（reload 后），从它重新生成本分支的第一条回复
            if (target.role == ChatRole.User) regenerate(edited.id)
        }
    }

    // 配置栏/顶栏「模型」选择：已建会话 = 写 session.model_id；新聊天态 = 直写助手出厂值。
    // 两支都同步一次选中态（显示/解析用的当前值，不是真相源）。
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

    // 配置栏「采样」双值分流写：已建会话 = 写本会话 config 快照；新聊天态 = 直写助手出厂值。
    // null = 关闭是显式值，判据一律 == 比快照自身；一次 copy 同写两值 = 一次落库。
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

    // 配置栏「上下文压缩」两输入框分流写：已建会话 = 写 config 快照；新聊天态 = 直写助手；一次 copy 同写两值。
    // 同值判据只比会话快照（比助手出厂值会吞掉「改回与助手相同值」的写）。
    fun onCompressParamsChange(ratio: Int, keepPercent: Int) {
        scope.launch {
            val a = assistantRepo.getById(selection.currentAssistantId.value) ?: return@launch
            val sid = uiState.value.sessionId
            if (sid.isNullOrBlank()) {
                if (ratio != a.compressRatio || keepPercent != a.compressKeepPercent) {
                    assistantRepo.upsert(a.copy(compressRatio = ratio, compressKeepPercent = keepPercent))
                }
            } else {
                sessionRepo.updateConfig(sid) { c ->
                    (c ?: SessionConfig.of(a)).withCompressParams(ratio, keepPercent)
                }
            }
        }
    }

    // 配置栏「压缩模型」分流写：已建会话 = 写 config 快照；新聊天态 = 直写助手出厂值；空串 = 解绑（回落聊天模型）。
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