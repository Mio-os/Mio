package com.mine.minechat.core.domain.chat

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart

/**
 * 消息时间线分页 —— **页界策略**（2026-09-27 阶段 5，全局台账 #15 其余部分；界面侧接线见 `ChatSessionManager`）。
 *
 * 与 [ChainWindow] 的分工（同一件事的两个层次，**别混**）：
 *  - [ChainWindow] = **切片原语**（锚 id → 一段），压缩与分页共用 ⇒ 分页不重造切片；
 *  - [ChainPager] = **页界策略**（一页多大 / 上一页从哪起 / 锚失效怎么办），只有分页消费。
 * 于是「页 = 从某 id 起的一段窗口」这条台账口径落在两处：页首 id 由本类算，那一段由 [ChainWindow.window] 切。
 *
 * ## 为什么是「链尾起的一段驻留窗口」
 * 时间线的读取面（`MessageRepository.getTimeline`）是**整树一次读**，没有窗口化查询 ⇒ 分页**省不掉那次读**，
 * 能省的只有「**屏上驻留多少行**」。故本类的产出 = 链尾起 N 页的一段：冷启动只驻留一页，
 * 往回翻时逐页向**链首**方向生长。链尾恒在窗内 ⇒ [com.mine.minechat.feature.chat.message.MessageList] 的
 * 展示深度（尾相对）、显示宏的 `{{lastMessage}}/{{timeDiff}}`（尾相对）、钉底/跟随态（认链尾为视口底）
 * 三处语义**零变化**。
 *
 * ⚠ **本期不做驱逐**（2026-09-27 定）：窗口只向链首长，驻留上界由「用户会往回翻多深」自然给出
 * （常态 = 1 页；连翻 8 页以上 = 用户主动读史）。理由不是省事：**驱逐只有在「丢掉的页能低成本取回」时才划算**，
 * 而今天取任何窗口都要先读全树 ⇒ 驱逐等于反复重读 + 把用户正读的那端丢出屏幕（链尾被丢还会静默改上面那三处语义）。
 * 驱逐与「回取一页」一起留给仓储层窗口化那一步（台账 #16 的 SQL 形态护栏与之正面相关）。
 *
 * ⚠ **锚在消息 id，不在下标**（承 [ChainWindow] 的铁律）：驻留窗口的起点以**页首消息 id** 记住，
 * 编辑 / 重生成 / 左右切版本在链上插行换行后，锚要么仍有效、要么**明确失效**退化为链尾一页——绝不静默挪位。
 *
 * ⚠ **分页只改「屏上驻留多少」，绝不改「prompt 看多长历史」**（台账 #15 的 AT_DEPTH 收口）：
 * 世界书 `AT_DEPTH` 的注入位是 `clamp(history.size - depth, 0, history.size)`（`PresetExpander.kt`，默认开）
 * ⇒ 拿窗口去喂 prompt = 静默挪所有深度注入点 = bug。prompt 侧（发送 / 重生成 / 编辑宏上下文）在
 * 窗口不完整时必须**回补全链**，唯一出口 = `ChatSessionManager.chainForPrompt`；
 * 允许改 `history.size` 的只有压缩的折叠缝（[ChainWindow.promptWindow]，宣告式产品决策）。
 *
 * ⚠ **页界与折叠缝不强制对齐**：摘要行在链上就是一条普通行，页界按 [PAGE_SIZE] / [PAGE_CHAR_BUDGET] 量，
 * 不特意切在缝上（缝落在哪一页就显示在那一页）。「共用同一条接口」共用的是**锚 id 读取语义**，不是页界。
 *
 * ⚠ 纯函数（不碰 Room / Context）⇒ 进 `core:domain` JVM 单测，见 `ChainPagerTest`。
 */
object ChainPager {

    /** 一页的条数上限（软护栏之一）。 */
    const val PAGE_SIZE = 50

    /** 一页的字符上限（软护栏之二；与 [PAGE_SIZE] **取先到者**）。 */
    const val PAGE_CHAR_BUDGET = 100_000

    /**
     * 初始窗口锚 = **链尾一页**的页首 id；整链一页装得下 ⇒ null（= 全量驻留，没有更早的页）。
     * 短会话（多数会话）走的就是这条 ⇒ 分页对它们是零行为变化：列表是整条链的**同一实例**。
     */
    fun tailAnchor(chain: List<ChatMessage>): String? = anchorAt(chain, pageStart(chain, chain.size))

    /**
     * 窗口锚上移一页：返回新的页首 id；null = 已到链首（窗口覆盖全链）。
     * [anchorId] 失效（不在链上）⇒ 退化为**比链尾一页再早一页**，既不吞全链也不清空屏幕；传 null ⇒ null。
     */
    fun olderAnchor(chain: List<ChatMessage>, anchorId: String?): String? =
        anchorAt(chain, pageStart(chain, startOf(chain, anchorId)))

    /**
     * 窗口锚 → 链上下标：
     *  - 锚为 null ⇒ 0（全量驻留，无更早页）；
     *  - 锚在链上 ⇒ 它的下标；
     *  - **锚失效**（不在链上，编辑 / 删行 / 切版本所致）⇒ [pageStart] 取链尾一页起点（明确退化，不猜）。
     */
    fun startOf(chain: List<ChatMessage>, anchorId: String?): Int {
        if (anchorId == null) return 0
        val idx = chain.indexOfFirst { it.id == anchorId }
        return if (idx >= 0) idx else pageStart(chain, chain.size)
    }

    /**
     * 把**记忆里的锚**归一化到当前链上：有效则原样返回，失效则退化为链尾一页的页首，null 仍为 null。
     *
     * 消费方（`ChatSessionManager` 的驻留缓存）必须回存**归一化后**的锚，不能原样留着旧值：
     * [resident] 已把陈锚显示为链尾一页，而「有没有更早页」的判据是「锚非 null」⇒ 记忆里留着一个
     * 指向别处的陈锚，会让顶部预取从**链尾一页之前**再往前翻（越翻越远，却永远翻不到用户以为的那一页）。
     */
    fun normalizedAnchor(chain: List<ChatMessage>, anchorId: String?): String? =
        anchorAt(chain, startOf(chain, anchorId))

    /**
     * 驻留窗口 = 自锚起至链尾。锚 null / 锚点在链首 ⇒ **原链原样返回（同一实例）**——
     * 未分页会话连一次列表重建都不发生。
     */
    fun resident(chain: List<ChatMessage>, anchorId: String?): List<ChatMessage> {
        val start = startOf(chain, anchorId)
        return if (start <= 0) chain else ChainWindow.window(chain, start, chain.size - start)
    }

    /** 下标 → 页首 id：0（链首）= 「没有更早页」的 null 形态。 */
    private fun anchorAt(chain: List<ChatMessage>, start: Int): String? =
        if (start <= 0) null else chain[start].id

    /**
     * 一页的起点下标：自 [endExclusive]（不含）往前量，至多 [PAGE_SIZE] 条 / [PAGE_CHAR_BUDGET] 字，先到者停。
     * **单条就超预算 ⇒ 该页只含它**（永不把一条消息劈成两页：消息是渲染与滚动的原子单位，
     * `LazyColumn` 的 key 就是 `message.id`）。
     */
    private fun pageStart(chain: List<ChatMessage>, endExclusive: Int): Int {
        var i = endExclusive.coerceIn(0, chain.size)
        var count = 0
        var chars = 0
        while (i > 0 && count < PAGE_SIZE) {
            val c = charsOf(chain[i - 1])
            if (count > 0 && chars + c > PAGE_CHAR_BUDGET) break
            chars += c
            count++
            i--
        }
        return i
    }

    /**
     * 单条消息的**驻留体积**口径（字符数）：只数**在内存里**的文本——正文 / 摘要 / 思考 / 工具入参与结果。
     *
     * ⚠ 与另两处文本口径**刻意不同、不要合并**：`ChatInputMapper.textOf` 量的是「进 prompt 的文本」
     * （含 Document 模板、丢 Thinking/Tool），`CompressionBudget.measurableText` 量的是「计费规模」
     * （含工具、丢 Thinking）。本处量的是**这一页占多少内存** ⇒ Thinking 必须算（它常常是最大的一块），
     * 而 Image / Document 不算（图在 Coil 缓存里，文档内容在磁盘上，本就不在这一页里）。
     */
    private fun charsOf(message: ChatMessage): Int = message.parts.sumOf { part ->
        when (part) {
            is ChatMessagePart.Text -> part.content.length
            is ChatMessagePart.Summary -> part.content.length
            is ChatMessagePart.Thinking -> part.content.length
            is ChatMessagePart.Tool -> part.arguments.length + part.content.length
            else -> 0
        }
    }
}