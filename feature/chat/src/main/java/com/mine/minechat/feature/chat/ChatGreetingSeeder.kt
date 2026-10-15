package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.domain.prompt.macro.MacroContext
import com.mine.minechat.core.domain.prompt.macro.TavernMacroResolver
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.UserProfile
import com.mine.minechat.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.minechat.feature.chat.message.parts.richtext.MarkdownPreheat
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentPreheat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 开场白播种（自 [ChatViewModel] 拆出的协作类，对齐 MR ChatService.initializeConversation / ST 新建聊天语义）：
 *  - **新聊天态预览**（未选中会话）：`assistant.firstMessage` 为主开场白、`alternateGreetings` 为备用，
 *    逐条宏解析后以「虚拟开场白」注入消息列表——真实气泡形态（头像/时间戳/1÷n 左右切换全走现有渲染），
 *    但只活在内存态（id 前缀 [VIRTUAL_ID_PREFIX]，不落库）；
 *  - **首次发送时落库**（[persistPending]）：整组经 [MessageRepository.seedGreeting] 写成会话根部的
 *    真实版本组（当前预览到的版本置为选中），用户消息挂其下——开场白自此天然进提示词历史；
 *  - **铁律：只影响新建会话**。切入已有会话立即清空待发态；落库前三重保险（目标会话为空 +
 *    待发态与目标助手匹配、错配按目标助手现场重解析）杜绝写入旧数据。
 * 宏解析上下文对齐 PromptBuilder 第 3 步（{{user}}/{{persona}} ← 用户档案）；每条开场白独立
 * 解析器（对齐 MR 逐条 resolve，条内 setvar 不跨条污染）。主开场白为空则整组不播种（对齐 MR）。
 */
internal class ChatGreetingSeeder(
    private val _uiState: MutableStateFlow<ChatUiState>,
    private val selection: ChatSelection,
    private val messageRepo: MessageRepository,
    private val assistantRepo: AssistantRepository,
    private val modelRepo: ModelRepository,
    private val settingsRepo: SettingsRepository,
    private val variableInit: ChatVariableInitializer,
    private val markdownPreheat: MarkdownPreheat,
    private val richPreheat: RichContentPreheat,
    private val skinSnapshots: DisplaySkinSnapshotStore, // 治A：newchat 合成键的皮快照提升口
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

    // 夜十一：等皮作用域——Main.immediate ⇒ 暖路径同帧直落；SupervisorJob ⇒ 失败不传染。
    private val applyScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // 重建代际令牌 + 在飞标记（2026-09-21 切助手去重）：VM 双 collector 并发触发 [refreshForNewChat] 时令牌使旧重建跨挂起点自动作废，非强制调用遇同助手在飞则让位
    private var rebuildToken = 0
    private var rebuildingAssistantId: String? = null

    /** 消息 id 是否为虚拟开场白（未落库的预览态；DB 操作对其一律不适用）。 */
    fun isVirtual(messageId: String) = messageId.startsWith(VIRTUAL_ID_PREFIX)

    /** 当前待发虚拟开场白是否属于指定助手（发送路径据此剔除陈旧虚拟消息，防旧助手开场白混进 history）。 */
    fun isPendingFor(assistantId: String) = builtForAssistantId == assistantId

    /** 会话选中变化（switchSession 收尾调用）：null = 新聊天态（强制重建预览）；非 null = 清空待发态。 */
    suspend fun onSessionChanged(sessionId: String?) {
        if (!sessionId.isNullOrBlank()) {
            clearPending()
            return
        }
        dismissed = false
        refreshForNewChat(force = true) // 全新进入新聊天态：强制重建（新时间戳、版本回主开场白）
    }

    /**
     * 新聊天态刷新（切助手无寄存会话可恢复时由 VM 三流 combine 兜底触发；命中寄存则 switchSession 收尾）：
     * 已有会话 / 已删除预览 / 同助手且预览在场 → 不动；否则按当前助手重建虚拟开场白。
     * [force] = 强制重建；宏解析在 Dispatchers.Default 执行（长开场白 × 多备用 = 纯 CPU 活）。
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
            // 治C（夜七）：投影前挂起等皮+解析缓存；夜十四：宏指纹两异步分量（助手/模型名）同链等齐，首组合查 L2 必命中（治冷启原文一帧闪）。
            if (texts.isNotEmpty()) {
                assistantRepo.assistants.first { it.isNotEmpty() } // getById 已证选中有行，非空必达
                withTimeoutOrNull(600) { modelRepo.models.first { it.isNotEmpty() } } // 空模型配置不悬挂
                val allVersions = allVersionMessages()
                skinSnapshots.promoteNow(DisplaySkinSnapshotStore.NEW_CHAT_SESSION_KEY, allVersions)
                markdownPreheat.preheatNow(allVersions)
            }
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

    /** 编辑虚拟开场白 = 只改内存预览文本（发送时才落库）；命中返回 true。 */
    fun editIfVirtual(messageId: String, newText: String): Boolean {
        if (!isVirtual(messageId) || texts.isEmpty()) return isVirtual(messageId)
        texts = texts.toMutableList().also { it[index] = newText }
        applyVirtual()
        return true
    }

    /** 删除虚拟开场白 = 撤销预览（不落库、不再播种）；命中返回 true。 */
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

    /** 整组宏解析（Default 线程纯 CPU）；主开场白空/助手缺失 → 空列表（对齐 MR：整组不播种）。 */
    private suspend fun resolveGreetings(assistant: Assistant?): List<String> {
        val raw = rawGreetings(assistant)
        if (raw.isEmpty() || assistant == null) return emptyList()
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
        // 夜十一（双跳定罪）：先投影原文、皮 L2 落地再投影 ⇒ 内容两跳 ⇒ key 双打 ⇒ 铲掉粘性旧图 ⇒
        // 684 掉档 + 600ms 爬回。修 = 投影前挂起等皮（暖仓同帧直落）。
        applyScope.launch {
            if (texts.isNotEmpty()) {
                skinSnapshots.promoteNow(DisplaySkinSnapshotStore.NEW_CHAT_SESSION_KEY, allVersionMessages())
            }
            projectVirtual()
        }
    }

    /** uiState 投影 + 即发即忘预热（预热只与卡片层竞速，不参与首帧内容；空投影零成本跳过）。 */
    private fun projectVirtual() {
        _uiState.update { s ->
            val restMessages = s.messages.filterNot { isVirtual(it.id) }
            val restVersions = s.versions.filterKeys { !isVirtual(it) }
            if (texts.isEmpty()) {
                s.copy(messages = restMessages, versions = restVersions)
            } else {
                val ids = texts.indices.map { VIRTUAL_ID_PREFIX + it }
                val virtual = ChatMessage(
                    // 稳定 id（治C）：id 随版本变 ⇒ MessageList 按 id 拆 item ⇒ 跨 item 高度跳变不过
                    // 动画（真机定罪）。稳定后 = 同气泡重组，富卡粘性面持旧图至新版 Ready 原子换图。
                    id = VIRTUAL_ID,
                    role = ChatRole.Assistant,
                    parts = listOf(ChatMessagePart.Text(texts[index])),
                    swipeGroupId = VIRTUAL_ID,
                    createdAt = builtAt,
                )
                s.copy(
                    messages = listOf(virtual) + restMessages,
                    // 当前位 = 稳定 id（切换器定位用）；其余位 = 占位标记，永不成为消息 id。
                    versions = restVersions + (VIRTUAL_ID to ids.toMutableList().also { it[index] = VIRTUAL_ID }),
                )
            }
        }
        // 第四装载点（虚拟开场白不落库 ⇒ 三装载点预热输入永远缺它）：投影完即发解析/富恢复两预热
        //（抢在组合前填缓存；自带取消语义连发无害；空投影零成本跳过）。
        if (texts.isNotEmpty()) {
            val allVersions = allVersionMessages()
            allVersions.forEach { version ->
                skinSnapshots.promoteAsync(DisplaySkinSnapshotStore.NEW_CHAT_SESSION_KEY, listOf(version))
            }
            markdownPreheat.preheat(allVersions, null)
            richPreheat.preheat(allVersions, null)
        }
    }

    /** 全版本虚拟消息列表（冷启等待与 applyVirtual 预热共用形态；id = 稳定 vg（治C））。 */
    private fun allVersionMessages(): List<ChatMessage> = texts.map { t ->
        ChatMessage(id = VIRTUAL_ID, role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text(t)))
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

        /** 虚拟消息的**稳定 id**（= 前缀本身）：切版本不换列表 item（见 applyVirtual 治C 注释）。 */
        const val VIRTUAL_ID = VIRTUAL_ID_PREFIX
    }
}
