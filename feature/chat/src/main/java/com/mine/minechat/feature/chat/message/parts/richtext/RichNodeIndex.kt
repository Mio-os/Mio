package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.runtime.staticCompositionLocalOf
import org.jsoup.nodes.Node
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * 单份解析产物内的**节点身份序号表**（段落记忆化键的承重件，2026-11-01）。
 *
 * ## 为什么需要它
 * 段落文本构建（`buildAnnotatedString`）需要记忆化，而记忆化需要「**同一份 DOM 内稳定、内容一变即变**」的键：
 * - jsoup `childNodes()` 每次返回**新的包装 List** ⇒ 列表实例不能直接当"产物代次"用；
 * - `Node` 是可变外部类、不覆写 equals ⇒ 不能拿节点本身当哈希键（只能身份比较）；
 * - 全局 `IdentityHashMap<Node, _>` 会随 `MarkdownParseCache` 逐出产物而泄漏。
 *
 * 于是序号表**住在产物里**（`MarkdownArtifact.nodeIndex`，随 artifact 一起被 LRU 逐出）：
 * 序号按需分配、单产物内唯一；`generation` 进程内单调递增、每个产物一个。
 *
 * ## 键为什么不会串
 * 键 =（`generation`, 序号折叠 Long, …样式），且 `formulas`/样式同入键：
 * - **跨产物**：generation 必不同 ⇒ 流式每 delta 新产物必重建（绝不吃到上一帧的文本）；
 * - **同产物内**：序号唯一 ⇒ 同一个折叠值只能来自同一批节点（输入同 ⇒ 输出同，复用恒正确）。
 * 两段 keys 分开比较（不压在同一个 long 里），故不需要担心位宽不够。
 *
 * 线程：产物可能在 `Dispatchers.Default`（流式）创建，序号表只会在组合期（主线程）被实际填充；
 * 读取方仍加锁，成本可忽略（无竞争）。
 */
internal class RichNodeIndex {

    /** 产物世代：进程内单调递增（不复用 identityHashCode，杜绝碰撞与 ABA）。 */
    val generation: Int = NEXT_GENERATION.getAndIncrement()

    private val ordinals = IdentityHashMap<Node, Int>()
    private var nextOrdinal = 1

    private fun ordinalOf(node: Node): Int = synchronized(this) {
        ordinals[node] ?: nextOrdinal++.also { ordinals[node] = it }
    }

    /** 节点列表 → 折叠键（单产物内唯一；空列表恒 0）。 */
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

/**
 * 当前解析产物的序号表。
 *
 * 默认值 = 一个进程级共享实例（Preview / 单测 / 直接被使用的场景）：它们没有产物界线，
 * 序号只随被渲染的节点增长，规模等同于预览内容，不构成泄漏。生产路径由 `MarkdownText`
 * 逐产物 provide，故真实键空间的代次语义不受影响。
 */
internal val LocalRichNodeIndex = staticCompositionLocalOf { RichNodeIndex() }
