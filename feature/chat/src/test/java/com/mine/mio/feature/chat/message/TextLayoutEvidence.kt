package com.mine.mio.feature.chat.message

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import com.mine.mio.core.contentui.render.ProseRunGlyphBoundsLookupKey

/** Layout evidence only: a placed paragraph can contain text that is entirely outside its clip. */
internal data class TextLayoutEvidence(
    val present: Boolean,
    val fullyWithinClip: Boolean,
    val glyphBounds: Rect? = null,
    val clipBounds: Rect? = null,
)

internal fun placedSemantics(root: RootForTest): List<SemanticsNode> {
    fun flatten(node: SemanticsNode): Sequence<SemanticsNode> =
        sequenceOf(node) + node.children.asSequence().flatMap(::flatten)
    return flatten(root.semanticsOwner.unmergedRootSemanticsNode).filter { node ->
        generateSequence(node.layoutInfo) { it.parentInfo }.all { it.isPlaced } &&
            node.layoutInfo.coordinates.isAttached
    }.toList()
}

internal fun List<SemanticsNode>.textEvidence(marker: String): TextLayoutEvidence {
    require(marker.isNotEmpty())
    val matches = filter { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.any { marker in it.text } == true
    }
    var candidate = TextLayoutEvidence(matches.isNotEmpty(), false)
    for (node in matches) {
        val layouts = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        var coveredByLayout = false
        for (layout in layouts) {
            val start = layout.layoutInput.text.text.indexOf(marker)
            if (start < 0) continue
            coveredByLayout = true
            val coordinates = node.layoutInfo.coordinates
            val clip = node.boundsInRoot
            val boxes = (start until start + marker.length).filter { !marker[it - start].isWhitespace() }.map { offset ->
                val box = layout.getBoundingBox(offset)
                val topLeft = coordinates.localToRoot(box.topLeft)
                val bottomRight = coordinates.localToRoot(box.bottomRight)
                Rect(topLeft, bottomRight)
            }
            if (boxes.isEmpty()) continue
            val bounds = Rect(boxes.minOf { it.left }, boxes.minOf { it.top },
                boxes.maxOf { it.right }, boxes.maxOf { it.bottom })
            val visible = clip.width > 0 && clip.height > 0 && boxes.all { box ->
                box.width > 0 && box.height > 0 &&
                    box.left >= clip.left - 1 && box.right <= clip.right + 1 &&
                    box.top >= clip.top - 1 && box.bottom <= clip.bottom + 1
            }
            candidate = TextLayoutEvidence(true, visible, bounds, clip)
            if (visible) return candidate
        }
        // 多段 Canvas 直绘合批（SettledProseRunContent）通过每段翻译后字形框精确判定可见性，
        // 避免整块跨越视口顶边时把底端可见文字误判为被裁剪。
        if (!coveredByLayout) {
            val localGlyphs = node.config.getOrNull(ProseRunGlyphBoundsLookupKey)?.invoke(marker)
            if (localGlyphs != null) {
                coveredByLayout = true
                val coordinates = node.layoutInfo.coordinates
                val clip = node.boundsInRoot
                val bounds = Rect(
                    coordinates.localToRoot(localGlyphs.topLeft),
                    coordinates.localToRoot(localGlyphs.bottomRight),
                )
                val visible = clip.width > 0 && clip.height > 0 &&
                    bounds.width > 0 && bounds.height > 0 &&
                    bounds.left >= clip.left - 1 && bounds.right <= clip.right + 1 &&
                    bounds.top >= clip.top - 1 && bounds.bottom <= clip.bottom + 1
                candidate = TextLayoutEvidence(true, visible, bounds, clip)
                if (visible) return candidate
            }
        }
        // Canvas 直绘文本（StableText/MarkdownTable 快路径）只发布语义 Text、没有 GetTextLayoutResult；
        // 叶子节点上布局框 == 字形框，用「未裁剪布局框 ⊆ 裁剪后可见框」做几何等价判定。
        if (!coveredByLayout && node.children.isEmpty()) {
            val topLeft = node.layoutInfo.coordinates.localToRoot(Offset.Zero)
            val unclipped = Rect(topLeft, Size(node.size.width.toFloat(), node.size.height.toFloat()))
            val clip = node.boundsInRoot
            val visible = clip.width > 0 && clip.height > 0 &&
                unclipped.left >= clip.left - 1 && unclipped.right <= clip.right + 1 &&
                unclipped.top >= clip.top - 1 && unclipped.bottom <= clip.bottom + 1
            candidate = TextLayoutEvidence(true, visible, unclipped, clip)
            if (visible) return candidate
        }
    }
    if (candidate.present) return candidate
    // A real paragraph may consist of several stable Text nodes; search declared source continuations.
    val textNodes = filter { it.config.getOrNull(SemanticsProperties.Text) != null }
    for (group in textNodes.groupBy { it.layoutInfo.parentInfo }.values) {
        val parts = group.map { it to it.config[SemanticsProperties.Text].first() }
        if (parts.none { (_, text) -> text.getStringAnnotations("mio.reasoning.sourceSeparator", 0, text.length).isNotEmpty() }) continue
        val starts = ArrayList<Int>()
        val joined = buildString {
            parts.forEachIndexed { index, (_, text) ->
                if (index > 0) append(text.getStringAnnotations("mio.reasoning.sourceSeparator", 0, text.length).firstOrNull()?.item ?: "\n")
                starts += length
                append(text.text)
            }
        }
        val start = joined.indexOf(marker)
        if (start < 0) continue
        val evidence = parts.mapIndexedNotNull { index, (node, text) ->
            val from = maxOf(start, starts[index]) - starts[index]
            val to = minOf(start + marker.length, starts[index] + text.length) - starts[index]
            if (from >= to) null else listOf(node).textEvidence(text.text.substring(from, to))
        }
        val bounds = evidence.mapNotNull { it.glyphBounds }
        candidate = TextLayoutEvidence(true, evidence.isNotEmpty() && evidence.all { it.fullyWithinClip },
            bounds.takeIf { it.isNotEmpty() }?.let { Rect(it.minOf { r -> r.left }, it.minOf { r -> r.top },
                it.maxOf { r -> r.right }, it.maxOf { r -> r.bottom }) })
        if (candidate.fullyWithinClip) return candidate
    }
    return candidate
}
