package com.mine.mio.feature.chat.message.run

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateMeasurement
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import com.mine.mio.feature.chat.message.MessageScrollController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 尾项首帧零高落位（守 ui-rules.md §3.9 第 2–3 条 / §3.9.1）：
 * 前台新追加的尾部气泡（发送的用户气泡 / 首 token 到达的新 Run 气泡）在 Frame 0 测为 0 高，
 * 下一帧在 MessageScrollController.placeAtTail 同一次滚动+测量 pass 内现身并对齐底锚，
 * 杜绝新气泡先冲进输入栏下方 1 帧、下一帧再暴力拽回的「冲底—回弹」闪烁。
 */
internal data class RunStreamEntryScope(
    val placement: RunTailPlacement,
    val itemKey: String,
    val foreground: State<Any?>,
    val epoch: Any,
    val ownsTail: (Any) -> Boolean,
) {
    val isCurrent: Boolean get() = foreground.value === epoch
}

@Composable
internal fun Modifier.runStreamBlockEntry(scope: RunStreamEntryScope?): Modifier {
    // 仅新组合出的尾项槽位生效；可见项重组绝不重新武装。
    val entry = remember { scope }
    return if (entry == null) this else then(RunStreamBlockElement(entry))
}

private data class RunStreamBlockElement(val scope: RunStreamEntryScope) : ModifierNodeElement<RunStreamBlockNode>() {
    override fun create() = RunStreamBlockNode(scope)
    override fun update(node: RunStreamBlockNode) { node.entry = scope }
}

internal class RunStreamBlockNode(var entry: RunStreamEntryScope) : Modifier.Node(), LayoutModifierNode {
    private var presented = false

    override fun onReset() {
        entry.placement.remove(this)
        presented = true
    }

    override fun onDetach() {
        entry.placement.remove(this)
    }

    fun present() {
        if (presented || !isAttached) return
        presented = true
        invalidateMeasurement()
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val child = measurable.measure(constraints)
        if (!presented && !entry.isCurrent) presented = true
        if (presented) return layout(child.width, child.height) { child.placeRelative(0, 0) }
        if (!isLookingAhead && child.height > 0) entry.placement.stage(this@RunStreamBlockNode)
        return layout(constraints.constrainWidth(0), constraints.constrainHeight(0)) {}
    }
}

internal class RunTailPlacement(
    private val scroll: MessageScrollController,
    private val scope: CoroutineScope,
) {
    private val pending = linkedSetOf<RunStreamBlockNode>()
    private var job: Job? = null

    fun stage(block: RunStreamBlockNode) {
        pending.add(block)
        if (job?.isActive == true) return
        job = scope.launch {
            do {
                withFrameNanos {}
                val batch = pending.toList()
                pending.clear()
                place(batch)
            } while (pending.isNotEmpty())
        }
    }

    fun remove(block: RunStreamBlockNode) {
        pending.remove(block)
    }

    private suspend fun place(batch: List<RunStreamBlockNode>) {
        scroll.placeAtTail(
            ownsTail = { key -> batch.any { it.isAttached && it.entry.isCurrent && it.entry.ownsTail(key) } },
            present = { batch.forEach(RunStreamBlockNode::present) },
        )
    }
}
