package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import org.jsoup.Jsoup
import org.jsoup.nodes.Node

/**
 * B 类**资源帽卫兵**（D10 逐条：源码体积帽 + DOM 深度帽——首帧超时帽归协调器 deadline）：
 * 直载前静态检查，超帽 = 明确错误 ⇒ 协调器 Failed ⇒ 降级源码卡（护栏在 WebView 之前，恶意/病态
 * 文档不进渲染管线）。**不预清洗**（坑点 #11：渲染即原样文档语义——本卫兵只量不洗）；jsoup
 * 解析失败**不拦**（HTML5 纠错容错是特性，WebView 自会渲染）。
 */
internal object RichHtmlGuard {

    /** 源码体积帽（UTF-8 字节）：512 KB。 */
    const val MAX_SOURCE_BYTES = 512 * 1024

    /** DOM 深度帽：64（嵌套病态文档防御）。 */
    const val MAX_DOM_DEPTH = 64

    /** 超帽原因（null = 放行）。 */
    fun rejectReason(source: String): String? {
        val bytes = source.toByteArray(Charsets.UTF_8).size
        if (bytes > MAX_SOURCE_BYTES) return "源码超帽（$bytes B > $MAX_SOURCE_BYTES B）"
        val document = runCatching { Jsoup.parse(source) }.getOrNull() ?: return null // 解析失败不拦（见类 KDoc）
        val depth = maxDepth(document)
        if (depth > MAX_DOM_DEPTH) return "DOM 深度超帽（$depth > $MAX_DOM_DEPTH）"
        return null
    }

    /** 迭代遍历求最大深度（显式栈——病态深嵌套不递归爆栈）。 */
    private fun maxDepth(root: Node): Int {
        var max = 0
        var stack = ArrayDeque<Pair<Node, Int>>()
        stack.addLast(root to 0)
        while (stack.isNotEmpty()) {
            val (node, depth) = stack.removeLast()
            if (depth > max) max = depth
            for (child in node.childNodes()) stack.addLast(child to depth + 1)
        }
        return max
    }
}
