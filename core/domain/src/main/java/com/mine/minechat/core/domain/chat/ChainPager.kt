package com.mine.minechat.core.domain.chat

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart

// 消息时间线分页的页界策略：算页首锚 id，切片交给 ChainWindow；窗口自链尾起逐页向链首生长。
// 锚记在消息 id 上，失效即明确退化为链尾一页；分页只改屏上驻留量，不改 prompt 看的历史长度。
object ChainPager {

    // 一页的条数上限（软护栏之一）。
    const val PAGE_SIZE = 50

    // 一页的字符上限（软护栏之二；与 PAGE_SIZE 取先到者）。
    const val PAGE_CHAR_BUDGET = 100_000

    // 初始窗口锚 = 链尾一页的页首 id；整链一页装得下则 null（全量驻留）。
    fun tailAnchor(chain: List<ChatMessage>): String? = anchorAt(chain, pageStart(chain, chain.size))

    // 窗口锚上移一页，返回新页首 id；null = 已到链首；锚失效则退化为链尾一页再早一页。
    fun olderAnchor(chain: List<ChatMessage>, anchorId: String?): String? =
        anchorAt(chain, pageStart(chain, startOf(chain, anchorId)))

    // 窗口锚 → 链上下标：锚 null ⇒ 0；锚在链上 ⇒ 其下标；锚失效 ⇒ 链尾一页起点。
    fun startOf(chain: List<ChatMessage>, anchorId: String?): Int {
        if (anchorId == null) return 0
        val idx = chain.indexOfFirst { it.id == anchorId }
        return if (idx >= 0) idx else pageStart(chain, chain.size)
    }

    // 把记忆里的锚归一化到当前链：失效退化为链尾一页的页首；消费方必须回存归一化后的锚。
    fun normalizedAnchor(chain: List<ChatMessage>, anchorId: String?): String? =
        anchorAt(chain, startOf(chain, anchorId))

    // 驻留窗口 = 自锚起至链尾；锚 null / 在链首时原链原样返回。
    fun resident(chain: List<ChatMessage>, anchorId: String?): List<ChatMessage> {
        val start = startOf(chain, anchorId)
        return if (start <= 0) chain else ChainWindow.window(chain, start, chain.size - start)
    }

    // 下标 → 页首 id：0（链首）= 没有更早页，返回 null。
    private fun anchorAt(chain: List<ChatMessage>, start: Int): String? =
        if (start <= 0) null else chain[start].id

    // 一页的起点下标：自 endExclusive 往前量，至多 PAGE_SIZE 条 / PAGE_CHAR_BUDGET 字；单条超预算则该页只含它。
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

    // 单条消息的驻留体积（字符数）：只数在内存里的文本——正文/摘要/思考/工具入参与结果。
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