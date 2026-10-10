package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.domain.prompt.macro.MacroContext
import com.mine.minechat.core.domain.prompt.macro.TavernMacroResolver
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.UserProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * 开场白播种（自 [ChatViewModel] 拆出的协作类，对齐 MR ChatService.initializeConversation / ST 新建聊天语义）：
 *
 *  - **新聊天态预览**（未选中会话）：`assistant.firstMessage` 为主开场白、`alternateGreetings` 为备用，
 *    逐条宏解析后以「虚拟开场白」注入消息列表——真实气泡形态（头像/时间戳/1÷n 左右切换全走现有渲染），
 *    但只活在内存态（id 前缀 [VIRTUAL_ID_PREFIX]，不落库）；
 *  - **首次发送时落库**（[persistPending]）：整组经 [MessageRepository.seedGreeting] 写成会话根部的
 *    真实版本组（当前预览到的版本置为选中），用户消息挂其下——开场白自此天然进提示词历史；
 *  - **铁律：只影响新建会话**。切入任何已有会话立即清空待发态（[onSessionChanged]），
 *    [persistPending] 落库前再验证目标会话为空 + 待发态与目标助手匹配（错配则按目标助手现场重解析），
 *    三重保险杜绝写入旧数据；落库后助手开场白 / 用户档案再改动也不回改已建会话。
 *
 * 宏解析上下文对齐 [com.mine.minechat.core.domain.prompt.pipeline.PromptBuilder] 第 3 步
 * （{{user}}/{{persona}} ← 用户档案，重建预览时读当前值，与组装管线同源）；每条开场白独立开一个解析器
 * （对齐 MR 逐条 resolve，条内 setvar 不跨条污染）。主开场白为空则整组不播种（对齐 MR）。
 */
internal class ChatGreetingSeeder(
    private val _uiState: MutableStateFlow<ChatUiState>,
    private val selection: ChatSelection,
    private val messageRepo: MessageRepository,
    private val assistantRepo: AssistantRepository,
    private val settingsRepo: SettingsRepository,
    private val variableInit: ChatVariableInitializer,
) {

    // 宏解析后的全部开场白文本（[0]=主开场白、其余=备用）；空 = 无待发开场白
    private var texts: List<String> = emptyList()

    // 当前预览的版本下标（左右切换移动）
    private var index = 0

    // 构建当前虚拟开场白所用的助手 id + 时刻（同助手且预览在场则不重建，保住用户已滑到的版本位与时间戳）
    private var builtForAssistantId: String? = null
    private var builtAt = 0L

    // 本次新聊天态内预览是否被用户删除（删除后刷新不重建；切入新聊天态时复位，对齐 ST 每个新聊天重新出现）
    private var dismissed = false

    // 重建代际令牌 + 在飞标记（2026-09-21 切助手去重）：VM 双 collector 会并发触发 [refreshForNewChat]，
    // 旧守卫「先检查后挂起」必然双跑；令牌使旧重建跨挂起点后自动作废结果，非强制调用遇同助手在飞则让位
    private var rebuildToken = 0
    private var rebuildingAssistantId: String? = null

    /** 消息 id 是否为虚拟开场白（未落库的预览态；DB 操作对其一律不适用）。 */
    fun isVirtual(messageId: String) = messageId.startsWith(VIRTUAL_ID_PREFIX)

    /** 当前待发虚拟开场白是否属于指定助手（发送路径据此剔除陈旧虚拟消息，防旧助手开场白混进 history）。 */
    fun isPendingFor(assistantId: String) = builtForAssistantId == assistantId

    /**
     * 会话选中变化（由 [ChatSessionManager.switchSession] 收尾调用）：
     * null = 进入新聊天态（复位删除标记、按当前助手强制重建预览）；非 null = 清空待发态（已有会话永不写入）。
     */
    suspend fun onSessionChanged(sessionId: String?) {
        if (!sessionId.isNullOrBlank()) {
            clearPending()
            return
        }
        dismissed = false
        refreshForNewChat(force = true) // 全新进入新聊天态：强制重建（新时间戳、版本回主开场白）
    }

    /**
     * 新聊天态刷新（切助手**无寄存会话可恢复**时 selectedSessionId 仍 null、StateFlow 不再发射，由 VM 的三流 combine 兜底触发；命中寄存则发射非 null，本函数首行守卫早退让位 switchSession，2026-09-22）：
     * 已有会话 / 已删除预览 / 同助手且预览在场 → 不动；否则按当前助手重建虚拟开场白。
     * [force] = 强制重建（全新进入新聊天态专用，不看在场守卫）；非强制调用遇同助手在飞重建直接让位（双 collector 去重）。
     * 宏解析在 Dispatchers.Default 执行（2026-09-21 下主线程：长开场白 × 多备用条数是纯 CPU 活，压主线程即掉帧卡顿）。
     */
    suspend fun refreshForNewChat(force: Boolean = false) {
        if (!selection.selectedSessionId.value.isNullOrBlank() || dismissed) return
        val assistantId = selection.currentAssistantId.value
        if (assistantId.isBlank()) {
            clearPending()
            applyVirtual()
            return
        }
        if (!force) {
            if (builtForAssistantId == assistantId && _uiState.value.messages.any { isVirtual(it.id) }) return
            if (rebuildingAssistantId == assistantId) return // 在飞去重：另一 collector 正在重建同一助手
        }
        val token = ++rebuildToken
        rebuildingAssistantId = assistantId
        try {
            val assistant = assistantRepo.getById(assistantId)
            val resolved = resolveGreetings(assistant)
            // 跨挂起点校验：令牌被更新的重建接管 / clearPending 已作废本次 → 结果直接丢弃；
            // 期间已切入会话（发送收养等）→ 虚拟预览不再适用，同样丢弃
            if (token != rebuildToken) return
            if (!selection.selectedSessionId.value.isNullOrBlank()) return
            builtForAssistantId = assistantId
            builtAt = System.currentTimeMillis()
            texts = resolved
            index = 0
            applyVirtual()
        } finally {
            if (token == rebuildToken) rebuildingAssistantId = null
        }
    }

    /**
     * 首发落库：把待发开场白整组播种为会话根部真实版本组，返回**当前选中版本行 id**
     * （= 用户消息的 parentId；ChatGPT 式分叉树：孩子挂具体版本行，切换开场白版本 = 切换其下子树）；
     * 无待发态返回 null（调用方回落「挂前一轮选中版本行」语义）。仅应在新建会话流程被调用。
     * [assistant] = 本次发送的目标助手：待发态与其不匹配（切助手后快速发送、重建未完成）时
     * **按目标助手现场重解析**，杜绝把旧助手的开场白错播进新会话（2026-09-21 竞态修复）。
     * 防御线：目标会话已有任何消息则拒绝播种（铁律「旧会话不动」）。
     */
    suspend fun persistPending(sessionId: String, groupId: String, assistant: Assistant): String? {
        val mismatch = builtForAssistantId != null && builtForAssistantId != assistant.id
        // 无待发态且无错配（旧会话常规发送 / 助手本就无开场白）：零开销快路径，不读库不解析
        if (texts.isEmpty() && !mismatch) return null
        // EXISTS 短路：只判有无，不拉整棵树（原 getBySession 会把全部消息行读回再判空）
        if (messageRepo.hasAnyMessage(sessionId)) {
            clearPending()
            return null
        }
        if (mismatch) {
            texts = resolveGreetings(assistant)
            index = 0
            builtForAssistantId = assistant.id
            builtAt = System.currentTimeMillis()
            if (texts.isEmpty()) return null
        }
        val seeded = messageRepo.seedGreeting(
            sessionId = sessionId,
            groupId = groupId,
            texts = texts,
            selectedIndex = index.coerceIn(texts.indices),
            createdAt = System.currentTimeMillis(),
        )
        val selectedText = texts[index.coerceIn(texts.indices)] // clearPending 清空 texts，先取
        clearPending()
        // MVU ②：链根版本行刚落库 ⇒ 铺初始变量（[initvar] 条目 + 开场白级块 + 更新块；
        // 幂等、解析失败落 ParseError 行、基础设施失败仅日志——都不阻塞发送）
        variableInit.initializeFor(seeded.id, assistant, selectedText)
        return seeded.id
    }

    /** 左右切换虚拟开场白版本；命中虚拟 id 返回 true（VM 据此短路 DB 版本切换）。 */
    fun swipeIfVirtual(messageId: String, delta: Int): Boolean {
        if (!isVirtual(messageId) || texts.isEmpty()) return isVirtual(messageId)
        val target = (index + delta).coerceIn(0, texts.lastIndex)
        if (target != index) {
            index = target
            applyVirtual()
        }
        return true
    }

    /** 编辑虚拟开场白 = 只改内存预览文本（发送时才落库）；命中虚拟 id 返回 true。 */
    fun editIfVirtual(messageId: String, newText: String): Boolean {
        if (!isVirtual(messageId) || texts.isEmpty()) return isVirtual(messageId)
        texts = texts.toMutableList().also { it[index] = newText }
        applyVirtual()
        return true
    }

    /** 删除虚拟开场白 = 撤销本次新聊天态的预览（不落库、发送时不再播种）；命中虚拟 id 返回 true。 */
    fun dismissIfVirtual(messageId: String): Boolean {
        if (!isVirtual(messageId)) return false
        clearPending()
        dismissed = true
        applyVirtual()
        return true
    }

    /** 原始开场白列表：主开场白 + 备用（对齐 MR：主开场白为空 → 整组不播种，即使备用非空）。 */
    private fun rawGreetings(assistant: Assistant?): List<String> {
        val main = assistant?.firstMessage.orEmpty()
        if (assistant == null || main.isBlank()) return emptyList()
        return listOf(main) + assistant.alternateGreetings
    }

    /**
     * 整组宏解析（主 + 全部备用）：档案读当前值，解析在 Dispatchers.Default（纯 CPU，不压主线程）；
     * 主开场白为空 / 助手缺失 → 空列表（对齐 MR：整组不播种）。[refreshForNewChat] 与 [persistPending] 共用。
     */
    private suspend fun resolveGreetings(assistant: Assistant?): List<String> {
        val raw = rawGreetings(assistant)
        if (raw.isEmpty() || assistant == null) return emptyList()
        // 宏接线：{{user}}/{{persona}} ← 用户档案（重建时读当前值；已落库的旧会话开场白永不回改）
        val profile = settingsRepo.userProfile.first()
        return withContext(Dispatchers.Default) { raw.map { resolveMacros(it, assistant, profile) } }
    }

    /** 单条宏解析（上下文对齐 PromptBuilder 第 3 步；每条独立解析器，对齐 MR 逐条 resolve）。 */
    private fun resolveMacros(raw: String, a: Assistant, profile: UserProfile): String {
        val ctx = MacroContext(
            user = profile.name, char = a.name,
            description = a.description, personality = a.personality,
            scenario = a.scenario, persona = profile.persona, mesExamplesRaw = a.mesExamples,
            charPrompt = a.mainPromptOverride.ifBlank { a.systemPrompt },
            charInstruction = a.postHistoryInstructions,
            creatorNotes = a.creatorNotes, charVersion = a.characterVersion,
        )
        return TavernMacroResolver(ctx).apply(raw) ?: raw
    }

    /** 把当前待发态投影进 uiState：清掉旧虚拟气泡，texts 非空则前置当前版本的虚拟消息 + 版本表。 */
    private fun applyVirtual() {
        _uiState.update { s ->
            val restMessages = s.messages.filterNot { isVirtual(it.id) }
            val restVersions = s.versions.filterKeys { !isVirtual(it) }
            if (texts.isEmpty()) {
                s.copy(messages = restMessages, versions = restVersions)
            } else {
                val ids = texts.indices.map { VIRTUAL_ID_PREFIX + it }
                val virtual = ChatMessage(
                    id = ids[index],
                    role = ChatRole.Assistant,
                    parts = listOf(ChatMessagePart.Text(texts[index])),
                    swipeGroupId = ids[index],
                    createdAt = builtAt,
                )
                s.copy(
                    messages = listOf(virtual) + restMessages,
                    versions = restVersions + ids.associateWith { ids },
                )
            }
        }
    }

    private fun clearPending() {
        rebuildToken++ // 作废在飞重建（防其迟到结果把已清空的待发态又写回来）
        rebuildingAssistantId = null
        texts = emptyList()
        index = 0
        builtForAssistantId = null
    }

    private companion object {
        /** 虚拟开场白消息 id 前缀（真实消息 id 为 m/s/g + 时间戳，永不冲突）。 */
        const val VIRTUAL_ID_PREFIX = "vg"
    }
}
