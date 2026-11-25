package com.mine.mio.feature.chat

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.greeting.GreetingPreview
import com.mine.mio.core.domain.greeting.GreetingSeeder
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentPreheat
import com.mine.mio.feature.chat.message.presentation.ChatPresentationProjector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// 开场白播种的 feature 侧：竞态编排 + UI 投影 + 预热；域规则半段（候选裁决/宏解析/守卫落库）在 core:domain GreetingSeeder。
// 新聊天态以虚拟开场白（内存态、不落库）预览；首次发送时经守卫落库为会话根部真实版本组，用户消息挂其下。
// 切入已有会话立即清空待发态；主开场白为空则整组不播种。
internal class ChatGreetingSeeder(
    private val _uiState: MutableStateFlow<ChatUiState>,
    private val selection: ChatSelection,
    // 域规则半段（候选裁决/宏解析/守卫落库）；本类只留编排与投影。
    private val seeder: GreetingSeeder,
    private val assistantRepo: AssistantRepository,
    private val modelRepo: ModelRepository,
    private val settingsRepo: SettingsRepository,
    private val projector: ChatPresentationProjector,
    private val richPreheat: RichContentPreheat,
    private val skinSnapshots: DisplaySkinSnapshotStore, // newchat 合成键的皮快照提升口
) {

    // 预览态值对象（宏解析后的全部版本 + 当前预览版本位；空 = 无待发开场白）
    private var preview = GreetingPreview()

    // 构建当前虚拟开场白所用的助手 id + 时刻（同助手且预览在场则不重建，保住版本位与时间戳）
    private var builtForAssistantId: String? = null
    private var builtAt = 0L

    // 本次新聊天态内预览是否被用户删除（删除后刷新不重建；切入新聊天态时复位）
    private var dismissed = false

    // 等皮作用域——Main.immediate ⇒ 暖路径同帧直落；SupervisorJob ⇒ 失败不传染。
    private val applyScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // 重建代际令牌 + 在飞标记：并发触发 refreshForNewChat 时令牌使旧重建自动作废，在飞则让位
    private var rebuildToken = 0
    private var rebuildingAssistantId: String? = null

    // 消息 id 是否为虚拟开场白（未落库的预览态；DB 操作对其一律不适用）。
    fun isVirtual(messageId: String) = messageId.startsWith(VIRTUAL_ID_PREFIX)

    // 当前屏上是否有真实（非虚拟）消息——空会话（急建行）与 null 态同为开场白预览资格。
    private fun hasRealMessages() = _uiState.value.messages.any { !isVirtual(it.id) }

    // 当前待发虚拟开场白是否属于指定助手（发送路径据此剔除陈旧虚拟消息，防混进 history）。
    fun isPendingFor(assistantId: String) = builtForAssistantId == assistantId

    // 会话选中变化：空会话（零真实消息）→ 强制重建预览（预览在内存、首发才落库）；有真实消息 → 清空待发态（旧会话不动）。
    suspend fun onSessionChanged(sessionId: String?, empty: Boolean) {
        if (!sessionId.isNullOrBlank() && !empty) {
            clearPending()
            return
        }
        dismissed = false
        refreshForNewChat(force = true) // 全新进入新聊天态：强制重建（新时间戳、版本回主开场白）
    }

    // 新聊天态刷新（VM 三流 combine 兜底触发）：判据 = 有无真实消息——空会话与 null 态同为预览资格；
    // 已有真实消息/已删除预览 → 不动；否则按当前助手重建。force = 强制重建。
    suspend fun refreshForNewChat(force: Boolean = false) {
        if (hasRealMessages() || dismissed) return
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
            val resolved = seeder.resolveGreetings(assistant)
            // 跨挂起点校验：令牌被更新的重建接管 / clearPending 已作废本次 → 结果丢弃；
            // 期间已切入有真实消息的会话 → 虚拟预览不再适用，同样丢弃
            if (token != rebuildToken) return
            if (hasRealMessages()) return
            builtForAssistantId = assistantId
            builtAt = System.currentTimeMillis()
            preview = GreetingPreview(resolved)
            // 投影前挂起等皮+解析缓存；宏指纹两异步分量（助手/模型名）同链等齐，首组合查 L2 必命中。
            if (!preview.isEmpty) {
                assistantRepo.assistants.first { it.isNotEmpty() } // getById 已证选中有行，非空必达
                withTimeoutOrNull(600) { modelRepo.models.first { it.isNotEmpty() } } // 空模型配置不悬挂
                val allVersions = allVersionMessages()
                skinSnapshots.promoteNow(DisplaySkinSnapshotStore.NEW_CHAT_SESSION_KEY, allVersions)
                val prefs = settingsRepo.preferenceSettingsSnapshot()
                projector.prepareMessagesNow(
                    DisplaySkinSnapshotStore.NEW_CHAT_SESSION_KEY,
                    allVersions,
                    DisplayOptions(prefs.markdown, prefs.latex, prefs.html),
                )
                richPreheat.seedAspects() // 富块真高先于投影就绪（首帧占位不谎报，见 RichAspectIndex）
            }
            applyVirtual()
        } finally {
            if (token == rebuildToken) rebuildingAssistantId = null
        }
    }

    fun previewForSend(assistantId: String): GreetingPreview? = when {
        dismissed -> GreetingPreview()
        isPendingFor(assistantId) -> preview
        else -> null
    }

    // 左右切换虚拟开场白版本；命中虚拟 id 返回 true（VM 据此短路 DB 版本切换）。
    fun swipeIfVirtual(messageId: String, delta: Int): Boolean {
        if (!isVirtual(messageId) || preview.texts.isEmpty()) return isVirtual(messageId)
        val next = preview.swiped(delta)
        if (next.selectedIndex != preview.selectedIndex) {
            preview = next
            applyVirtual()
        }
        return true
    }

    // 编辑虚拟开场白 = 只改内存预览文本（发送时才落库）；命中返回 true。
    fun editIfVirtual(messageId: String, newText: String): Boolean {
        if (!isVirtual(messageId) || preview.texts.isEmpty()) return isVirtual(messageId)
        preview = preview.edited(newText)
        applyVirtual()
        return true
    }

    // 删除虚拟开场白 = 撤销预览（不落库、不再播种）；命中返回 true。
    fun dismissIfVirtual(messageId: String): Boolean {
        if (!isVirtual(messageId)) return false
        clearPending()
        dismissed = true
        applyVirtual()
        return true
    }

    // 把当前待发态投影进 uiState：清掉旧虚拟气泡，预览非空则前置当前版本的虚拟消息 + 版本表。
    private fun applyVirtual() {
        // 投影前先挂起等皮快照落地（避免内容两跳导致旧图残留）。
        applyScope.launch {
            if (!preview.isEmpty) {
                skinSnapshots.promoteNow(DisplaySkinSnapshotStore.NEW_CHAT_SESSION_KEY, allVersionMessages())
            }
            projectVirtual()
        }
    }

    // uiState 投影 + 即发即忘预热（预热只与卡片层竞速，不参与首帧内容；空投影零成本跳过）。
    private fun projectVirtual() {
        _uiState.update { s ->
            val restMessages = s.messages.filterNot { isVirtual(it.id) }
            val restVersions = s.versions.filterKeys { !isVirtual(it) }
            if (preview.isEmpty) {
                s.copy(messages = restMessages, versions = restVersions)
            } else {
                val ids = preview.texts.indices.map { VIRTUAL_ID_PREFIX + it }
                val virtual = ChatMessage(
                    // 稳定 id：id 随版本变 ⇒ 列表按 id 拆 item ⇒ 跨 item 高度跳变不过动画；稳定后 = 同气泡重组。
                    id = VIRTUAL_ID,
                    role = ChatRole.Assistant,
                    parts = listOf(ChatMessagePart.Text(preview.current)),
                    swipeGroupId = VIRTUAL_ID,
                    createdAt = builtAt,
                )
                s.copy(
                    messages = listOf(virtual) + restMessages,
                    // 当前位 = 稳定 id（切换器定位用）；其余位 = 占位标记，永不成为消息 id。
                    versions = restVersions + (VIRTUAL_ID to ids.toMutableList().also { it[preview.selectedIndex] = VIRTUAL_ID }),
                )
            }
        }
        // 虚拟开场白不落库 ⇒ 三装载点预热输入永远缺它——投影完即发解析/富恢复两预热（抢在组合前填缓存）。
        if (!preview.isEmpty) {
            val allVersions = allVersionMessages()
            allVersions.forEach { version ->
                skinSnapshots.promoteAsync(DisplaySkinSnapshotStore.NEW_CHAT_SESSION_KEY, listOf(version))
            }
            val prefs = settingsRepo.preferenceSettingsSnapshot()
            projector.prepareMessagesAsync(
                DisplaySkinSnapshotStore.NEW_CHAT_SESSION_KEY,
                allVersions,
                DisplayOptions(prefs.markdown, prefs.latex, prefs.html),
            )
            richPreheat.preheat(allVersions, null)
        }
    }
    // 全版本虚拟消息列表（冷启等待与 applyVirtual 预热共用；id = 稳定 vg）。
    private fun allVersionMessages(): List<ChatMessage> = preview.texts.map { t ->
        ChatMessage(id = VIRTUAL_ID, role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text(t)))
    }

    private fun clearPending() {
        rebuildToken++ // 作废在飞重建（防其迟到结果把已清空的待发态又写回来）
        rebuildingAssistantId = null
        preview = GreetingPreview()
        builtForAssistantId = null
    }

    private companion object {
        // 虚拟开场白消息 id 前缀（真实消息 id 为 UUID，永不冲突）。
        const val VIRTUAL_ID_PREFIX = "vg"

        // 虚拟消息的稳定 id（= 前缀本身）：切版本不换列表 item。
        const val VIRTUAL_ID = VIRTUAL_ID_PREFIX
    }
}
