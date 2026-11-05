package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.runtime.staticCompositionLocalOf
import org.jsoup.nodes.Node
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicInteger

// 单份解析产物内的节点身份序号表：为段落记忆化提供「同产物内稳定、内容一变即变」的键
//（generation 跨产物单调递增，序号单产物内唯一；随 artifact 一起被 LRU 逐出）。
internal class RichNodeIndex {

    // 产物世代：进程内单调递增，避免碰撞与 ABA。
    val generation: Int = NEXT_GENERATION.getAndIncrement()

    private val ordinals = IdentityHashMap<Node, Int>()
    private var nextOrdinal = 1

    private fun ordinalOf(node: Node): Int = synchronized(this) {
        ordinals[node] ?: nextOrdinal++.also { ordinals[node] = it }
    }

    // 节点列表 → 折叠键（单产物内唯一；空列表恒 0）。
    fun foldOf(nodes: List<Node>): Long {
        if (nodes.isEmpty()) return 0L
        var h = 17L
        for (i in nodes.indices) h = h * 31 + ordinalOf(nodes[i])
        return h
    }

    private companion object {
        val NEXT_GENERATION = AtomicInteger(1)
    }
}

// 当前解析产物的序号表；默认为进程级共享实例（Preview/单测场景），生产路径由 MarkdownText 逐产物 provide。
internal val LocalRichNodeIndex = staticCompositionLocalOf { RichNodeIndex() }
