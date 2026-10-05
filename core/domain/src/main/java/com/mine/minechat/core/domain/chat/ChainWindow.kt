package com.mine.minechat.core.domain.chat

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart

/**
 * 选中链的「锚 id 读取窗口」（2026-09-27，上下文压缩方案 §8.2 ① —— 分页与压缩**共用的那一条接口**）。
 *
 * 为什么锚在**消息 id** 而不是 `LIMIT/OFFSET`：编辑 / 重生成 / 左右切版本都会在链中间插行、换行，
 * 偏移量当场漂移（同一个 offset 前后指的不是同一条消息）；锚在 id 上的窗口在链被改写后
 * 要么仍然有效、要么**明确失效**（锚不在链上就返回空，绝不静默挪位）。
 *
 * 两个消费者共用同一套边界：
 *  - **prompt 组装**：[promptWindow] 给出「本轮送哪一段」——压缩后 = 最新摘要行起，未压缩 = 全链（全量）；
 *  - **分页**：[window] / [readFrom] 给出「这一页是哪几条」。
 * 于是分页往回翻到的最后一页，页首**就是**压缩的折叠缝（用户要的「每一页开始都是压缩后的结果」）。
 *
 * ⚠ 纯函数（不碰 Room / Context）⇒ 直接进 `core:domain` JVM 单测，见 `ChainWindowTest`。
 * ⚠ 谁改 `history.size` 谁就得声明：世界书 `AT_DEPTH` 的注入位置是 `clamp(history.size - depth, 0, history.size)`
 * （`PresetExpander.kt`，`wiInjectDepth` 默认开）⇒ 压缩是**宣告式**的产品决策（可见、可接受），
 * 本类只是把「宣告」落到一个明确的边界函数上。
 */
object ChainWindow {

    /**
     * 链上**最新**一条摘要行的下标；无摘要 = 0（= 全量历史，未压缩会话零行为变化）。
     *
     * 取「最新」而非「最旧」：压缩可以层层套娃（第二次折叠的范围含第一次那条摘要），
     * 最外层那条才是当前窗口的起点 —— 取最旧会把套娃内层当成边界，把中间的对话又捞回来。
     */
    fun foldStartIndex(chain: List<ChatMessage>): Int {
        val idx = chain.indexOfLast { m -> m.parts.any { it is ChatMessagePart.Summary } }
        return if (idx < 0) 0 else idx
    }

    /**
     * **prompt 侧读取窗口** = 自[折叠缝][foldStartIndex]到链尾的那一段（= 模型这一轮真正能看到的历史）。
     * 无摘要 ⇒ **原链原样返回**（未压缩会话零行为变化）；有摘要 ⇒ 老行仍是完整的树、只是不再进 prompt。
     *
     * ⚠ 调用方（[com.mine.minechat.core.domain.prompt.pipeline.ChatInputMapper] 的上游 = `ChatPromptAssembler`）
     * 必须交**完整链**进来，别自己先切一刀——切两刀的地方就是边界算术漂移的地方。
     */
    fun promptWindow(chain: List<ChatMessage>): List<ChatMessage> {
        val start = foldStartIndex(chain)
        return if (start <= 0) chain else chain.subList(start, chain.size)
    }

    /**
     * 从 [fromIndex]（含）起沿链向后至多 [limit] 条。
     * [fromIndex] 越界或 [limit] <= 0 → **空表**（调用方给了错锚 = 拿不到窗口，不猜、不回退到链首）。
     */
    fun window(chain: List<ChatMessage>, fromIndex: Int, limit: Int): List<ChatMessage> {
        if (limit <= 0 || fromIndex !in chain.indices) return emptyList()
        return chain.subList(fromIndex, minOf(chain.size, fromIndex + limit))
    }

    /**
     * 锚 id 读取窗口：从 [fromMessageId]（含）起至多 [limit] 条。
     * [fromMessageId] 为空串 = 从链首起（「没有锚」的合法形态）；锚不在链上 → 空表。
     */
    fun readFrom(chain: List<ChatMessage>, fromMessageId: String, limit: Int): List<ChatMessage> {
        if (fromMessageId.isEmpty()) return window(chain, 0, limit)
        val idx = chain.indexOfFirst { it.id == fromMessageId }
        return if (idx < 0) emptyList() else window(chain, idx, limit)
    }
}