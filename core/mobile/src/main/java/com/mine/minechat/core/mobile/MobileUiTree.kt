package com.mine.minechat.core.mobile

// 瘦身 XML 序列化（纯 JVM 可单测；AccessibilityNodeInfo → MobileNode 映射在 MobileNodeFinder）。
// 裁剪口径（方案 D9）：非 full 模式只保留「可交互 或 带文本/描述」的节点——跳过的节点后代上提
// （屏幕坐标是绝对值，层级信息损失不影响定位）；深度帽 / 单节点文本帽 / 总产出帽（超限附截断标记）。

data class MobileNode(
    val text: String = "",
    val desc: String = "",
    val viewId: String = "",
    val className: String = "",
    val clickable: Boolean = false,
    val longClickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val bounds: List<Int> = emptyList(),
    val children: List<MobileNode> = emptyList(),
)

data class MobileTreeOptions(
    val full: Boolean = false,
    val maxDepth: Int = DEFAULT_MAX_DEPTH,
    val maxTextLength: Int = DEFAULT_MAX_TEXT_LENGTH,
    val maxOutputChars: Int = DEFAULT_MAX_OUTPUT_CHARS,
) {
    companion object {
        const val DEFAULT_MAX_DEPTH = 30
        const val DEFAULT_MAX_TEXT_LENGTH = 500
        const val DEFAULT_MAX_OUTPUT_CHARS = 30_000
    }
}

object MobileUiTree {

    fun serialize(root: MobileNode, options: MobileTreeOptions = MobileTreeOptions()): String {
        val ctx = Ctx(options)
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
        walk(sb, root, 0, ctx)
        if (ctx.depthTruncated) sb.append("\n<!-- 超过深度 ").append(options.maxDepth).append("，已截断 -->")
        if (ctx.overBudget) sb.append("\n<!-- 超过输出预算，已截断 -->")
        return sb.toString()
    }

    private fun walk(sb: StringBuilder, node: MobileNode, depth: Int, ctx: Ctx) {
        if (ctx.overBudget) return
        if (depth > ctx.options.maxDepth) {
            ctx.depthTruncated = true
            return
        }
        if (!ctx.options.full && !interesting(node)) {
            node.children.forEach { walk(sb, it, depth + 1, ctx) }
            return
        }
        val indent = "\n" + INDENT.repeat(depth.coerceAtMost(INDENT_CAP))
        sb.append(indent).append("<node")
        appendAttrs(sb, node, ctx)
        if (ctx.overBudget) return
        if (node.children.isEmpty()) {
            sb.append("/>")
            return
        }
        sb.append('>')
        node.children.forEach { walk(sb, it, depth + 1, ctx) }
        if (ctx.overBudget) return
        sb.append(indent).append("</node>")
    }

    private fun appendAttrs(sb: StringBuilder, node: MobileNode, ctx: Ctx) {
        fun attr(name: String, value: String) {
            sb.append(' ').append(name).append("=\"").append(escape(value)).append('"')
            if (sb.length > ctx.options.maxOutputChars) ctx.overBudget = true
        }

        if (node.text.isNotBlank()) attr("text", clip(node.text, ctx.options.maxTextLength))
        if (node.desc.isNotBlank()) attr("desc", clip(node.desc, ctx.options.maxTextLength))
        if (node.viewId.isNotBlank()) attr("id", node.viewId)
        if (node.className.isNotBlank()) attr("cls", node.className.substringAfterLast('.'))
        if (node.bounds.size == 4) {
            attr("bounds", "[${node.bounds[0]},${node.bounds[1]}][${node.bounds[2]},${node.bounds[3]}]")
        }
        if (node.clickable) attr("click", "1")
        if (node.longClickable) attr("longclick", "1")
        if (node.editable) attr("edit", "1")
        if (node.scrollable) attr("scroll", "1")
    }

    private fun interesting(node: MobileNode): Boolean =
        node.clickable || node.longClickable || node.editable || node.scrollable ||
            node.text.isNotBlank() || node.desc.isNotBlank()

    private fun clip(text: String, max: Int): String =
        if (text.length <= max) text else text.take(max) + "…"

    private fun escape(value: String): String = buildString {
        for (c in value) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            else -> append(c)
        }
    }

    private class Ctx(val options: MobileTreeOptions) {
        var overBudget = false
        var depthTruncated = false
    }

    private const val INDENT = "  "
    private const val INDENT_CAP = 24
}
