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

/**
 * 正文解析产物的**会话装载预热**。
 *
 * **症状（取证账面）**：杀进程冷启动 / 大会话整页重进时，[MarkdownText] 冷组合的 `remember`
 * 同步在主线程逐条付「markdown 解析 + jsoup + 清洗」——实测每条 2-12ms（单次最大 12.4ms ≈ 1.5×
 * 帧预算），一页 50 条外推 150-400ms 摊在首屏帧里 = 用户看到的「整页重新跑」。
 *
 * **修法**：[ChatSessionManager] 在时间线落地处（切会话 / 重载 / 翻页）把本页消息交本类，
 * 在 [Dispatchers.Default] 上**先于组合**解析入 [MarkdownParseCache]——冷组合从「主线程同步解析」
 * 变成「缓存命中」（0.003ms 级，同暖路径）。这是显示换肤快照「装载期提升」的同款姿势：异步做在
 * 需要之前，而不是首帧之后（Markdown 产物决定布局结构，首帧空/纯文本再翻正式产物 = 无占位的
 * 裸替换——闪一帧 + 整体重排 = 突兀感本体（感知交付定调 ui-rules §3.9：治突兀感而非延迟本身），
 * 此处无「等高占位 + 渐进填充」通道可用，故冷组合 miss 保留同步解析兜底）。
 *
 * 细节：
 *  - **顺序**见 [preheatIndices]：有记忆滚动位 ⇒ 视口窗优先（重启回原位 / 中段重进也对准），
 *    无 ⇒ 新者先行（初始视口在链尾）；其余一律新者先行。
 *  - **并行**：逐条 `launch` 进 Default 池（并发 = 核数，先发先跑）——一页 50 条墙钟 ≈ 总账 / 核数，
 *    视口窗大概率在首帧组合前备妥；未覆盖到的少数冷组合回落同步解析（旧行为，无害）。
 *  - **开关**：markdown 关 = 不预热（[MarkdownText] 走纯文本，缓存无人读）；latex 值每次
 *    `first()` 读权威流（DataStore 内存命中，微秒级；首启首读也只在后台付一次磁盘）。
 *  - 取消：新预热取消旧预热（快速切会话只热最后那个）；进程寿命 = 作用域寿命。
 */
internal class MarkdownPreheat(
    private val settingsRepo: SettingsRepository,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var job: Job? = null

    /**
     * 预热一窗消息：Text / Summary 两类 part 进 [parseToArtifactCached]（Thinking 纯文本、
     * Tool 走代码块，均不经 markdown 解析，不热）。[anchor] = 记忆滚动位（firstVisibleItemIndex，
     * [com.mine.minechat.feature.chat.message.SavedScroll.Bottom] 的 -1 会被 [preheatIndices] 归入新者先行）。
     */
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

    /**
     * 播种器冷启首帧专用**可等待**预热：即发即忘形态与 uiState 投影赛跑
     * ⇒ 首组合的 MarkdownText 晚一拍命中解析缓存 = 1 帧纯文本布局高（冷启 15324→11988 真机头部
     * 定罪）。[ChatGreetingSeeder.refreshForNewChat] 在投影前挂起等本口（Default 池数 ms~数十 ms，
     * 不压主线程）；幂等，与 [preheat] 双发无害。
     */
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

    /**
     * 冷组合前的**可等待首帧窗**预热：只等首帧会组合的那一窗（[preheatWindowIndices]），
     * 其余仍交 [preheat] 后台补——不阻写屏，但保证首帧是缓存命中，而不是主线程同步解析。
     *
     * 与 [preheatNow] 的区别：后者等整表（新聊天开场白，条数少）；本口只等视口窗（10 条量级：
     * 冷缓存 10–50 ms、热缓存微秒级），供 [ChatSessionManager] 在写 uiState 前挂起等。
     */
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

/** 视口窗跨度：[anchor] 是 firstVisibleItemIndex（视口顶），可见体在其下方，留 [HEADROOM] 给向上露出。 */
private const val VISIBLE_SPAN = 8

/** 视口顶上方余量：往上滚最先露出的几条。 */
private const val HEADROOM = 2

/**
 * 预热顺序（纯函数，JVM 单测见 MarkdownPreheatTest）：
 *  - [anchor] 无效（null / 负数〔含 Bottom 哨兵 -1〕/ 越界）⇒ 整窗**新者先行**（初始视口在链尾）；
 *  - 有效 ⇒ **视口窗优先**（`anchor + [VISIBLE_SPAN]` 往下到 `anchor - [HEADROOM]` 往上，
 *    先可见体后上方余量），其余仍新者先行。
 * 返回的每个下标恰好出现一次（窗口与余量互补）。
 */
internal fun preheatIndices(size: Int, anchor: Int?): List<Int> {
    if (size <= 0) return emptyList()
    if (anchor == null || anchor < 0 || anchor >= size) return (size - 1 downTo 0).toList()
    val bottom = (anchor + VISIBLE_SPAN).coerceAtMost(size - 1)
    val top = (anchor - HEADROOM).coerceAtLeast(0)
    return (bottom downTo top).toList() + (size - 1 downTo 0).filter { it < top || it > bottom }
}

/**
 * 首帧覆盖窗（[preheatWindow] 用，纯函数，JVM 单测见 MarkdownPreheatTest）：
 *  - 有效锚 ⇒ 视口窗 `anchor + [VISIBLE_SPAN]` 往下到 `anchor - [HEADROOM]` 往上（与 [preheatIndices] 前缀同集）；
 *  - 无效锚（null / 负数〔含 Bottom 哨兵〕/ 越界）⇒ 链尾一窗（初始视口在链尾）。
 */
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
