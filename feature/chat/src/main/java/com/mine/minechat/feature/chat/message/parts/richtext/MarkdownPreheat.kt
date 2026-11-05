package com.mine.minechat.feature.chat.message.parts.richtext

import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// 正文解析产物的会话装载预热：ChatSessionManager 在时间线落地处（切会话/重载/翻页）把本页消息交本类，
// 在 Default 上先于组合解析入 MarkdownParseCache，冷组合从主线程同步解析变成缓存命中（miss 保留同步兜底）。
// 顺序：有记忆滚动位 ⇒ 视口窗优先，否则新者先行；逐条并行、新预热取消旧预热。
internal class MarkdownPreheat(
    private val settingsRepo: SettingsRepository,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var job: Job? = null

    // 预热一窗消息：Text/Summary 两类 part 进 parseToArtifactCached（Thinking/Tool 不经 markdown 解析，不热）；
    // anchor = 记忆滚动位（firstVisibleItemIndex，-1 哨兵归入新者先行）。
    fun preheat(messages: List<ChatMessage>, anchor: Int?) {
        if (messages.isEmpty()) return
        job?.cancel()
        job = scope.launch {
            val prefs = settingsRepo.preferenceSettings.first()
            if (!prefs.markdown) return@launch
            val latex = prefs.latex
            coroutineScope {
                for (index in preheatIndices(messages.size, anchor)) {
                    ensureActive()
                    launch {
                        messages[index].parts.forEach { part ->
                            when (part) {
                                is ChatMessagePart.Text ->
                                    if (part.content.isNotBlank()) parseToArtifactCached(part.content, latex)
                                is ChatMessagePart.Summary -> parseToArtifactCached(part.content, latex)
                                else -> Unit
                            }
                        }
                    }
                }
            }
        }
    }

    // 播种器冷启首帧专用可等待预热：在 uiState 投影前挂起等本口，保证首组合的 MarkdownText 即缓存命中。
    // 幂等，与 preheat 双发无害。
    suspend fun preheatNow(messages: List<ChatMessage>) {
        if (messages.isEmpty()) return
        val prefs = settingsRepo.preferenceSettings.first()
        if (!prefs.markdown) return
        val latex = prefs.latex
        withContext(Dispatchers.Default) {
            messages.forEach { message ->
                message.parts.forEach { part ->
                    when (part) {
                        is ChatMessagePart.Text ->
                            if (part.content.isNotBlank()) parseToArtifactCached(part.content, latex)
                        is ChatMessagePart.Summary -> parseToArtifactCached(part.content, latex)
                        else -> Unit
                    }
                }
            }
        }
    }

    // 冷组合前的可等待首帧窗预热：只等首帧会组合的视口窗，其余交 preheat 后台补，保证首帧是缓存命中。
    // 与 preheatNow 的区别：后者等整表（新聊天开场白），本口只等视口窗。
    suspend fun preheatWindow(messages: List<ChatMessage>, anchor: Int?) {
        if (messages.isEmpty()) return
        val prefs = settingsRepo.preferenceSettings.first()
        if (!prefs.markdown) return
        val latex = prefs.latex
        withContext(Dispatchers.Default) {
            coroutineScope {
                for (index in preheatWindowIndices(messages.size, anchor)) {
                    ensureActive()
                    launch {
                        messages[index].parts.forEach { part ->
                            when (part) {
                                is ChatMessagePart.Text ->
                                    if (part.content.isNotBlank()) parseToArtifactCached(part.content, latex)
                                is ChatMessagePart.Summary -> parseToArtifactCached(part.content, latex)
                                else -> Unit
                            }
                        }
                    }
                }
            }
        }
        // 窗外其余消息仍后台补：窗内已入缓存，重复调用 = 命中直返。
        preheat(messages, anchor)
    }
}

// 视口窗跨度：anchor 是 firstVisibleItemIndex（视口顶），可见体在其下方，留 HEADROOM 给向上露出。
private const val VISIBLE_SPAN = 8

// 视口顶上方余量：往上滚最先露出的几条。
private const val HEADROOM = 2

// 预热顺序：anchor 无效（null/负数〔含 Bottom 哨兵 -1〕/越界）⇒ 整窗新者先行；有效 ⇒ 视口窗优先，其余新者先行。
// 每个下标恰好出现一次（窗口与余量互补）。
internal fun preheatIndices(size: Int, anchor: Int?): List<Int> {
    if (size <= 0) return emptyList()
    if (anchor == null || anchor < 0 || anchor >= size) return (size - 1 downTo 0).toList()
    val bottom = (anchor + VISIBLE_SPAN).coerceAtMost(size - 1)
    val top = (anchor - HEADROOM).coerceAtLeast(0)
    return (bottom downTo top).toList() + (size - 1 downTo 0).filter { it < top || it > bottom }
}

// 首帧覆盖窗：有效锚 ⇒ 视口窗；无效锚（含 Bottom 哨兵）⇒ 链尾一窗（初始视口在链尾）。
internal fun preheatWindowIndices(size: Int, anchor: Int?): List<Int> {
    if (size <= 0) return emptyList()
    if (anchor == null || anchor < 0 || anchor >= size) {
        val top = (size - VISIBLE_SPAN - HEADROOM).coerceAtLeast(0)
        return (size - 1 downTo top).toList()
    }
    val bottom = (anchor + VISIBLE_SPAN).coerceAtMost(size - 1)
    val top = (anchor - HEADROOM).coerceAtLeast(0)
    return (bottom downTo top).toList()
}
