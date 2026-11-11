package com.mine.minechat.core.mobile

import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo

// 节点查找/命中/快照（AccessibilityNodeInfo 侧；纯序列化见 MobileUiTree，JVM 单测在彼处）。
// M3 起全部多根签名：弹窗/菜单/对话框是独立 window，查找与感知都要遍历全窗口根（bridge.allRoots()）。
object MobileNodeFinder {

    // BFS 多根全树查找；text/viewId/desc 任意组合（缺省 contains 不区分大小写、exact=true 全等）；limit 截断
    fun find(
        roots: List<AccessibilityNodeInfo>,
        text: String?,
        viewId: String?,
        desc: String?,
        exact: Boolean,
        limit: Int,
    ): List<AccessibilityNodeInfo> {
        if (roots.isEmpty() || limit <= 0) return emptyList()
        if (text == null && viewId == null && desc == null) return emptyList()
        val out = ArrayList<AccessibilityNodeInfo>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        roots.forEach(queue::add)
        while (queue.isNotEmpty() && out.size < limit) {
            val node = queue.removeFirst()
            if (matches(node, text, viewId, desc, exact)) out.add(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
        }
        return out
    }

    // 未命中时给模型的自纠错线索：带文本节点按「与查询文本的最长公共前缀」就近排序取前 N
    fun nearestTextHits(roots: List<AccessibilityNodeInfo>, query: String, limit: Int): List<MobileHit> {
        if (roots.isEmpty() || limit <= 0) return emptyList()
        val all = ArrayList<Pair<Int, AccessibilityNodeInfo>>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        roots.forEach(queue::add)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val t = node.text?.toString().orEmpty()
            if (t.isNotBlank()) all.add(commonPrefixLen(t, query) to node)
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
        }
        return all.sortedByDescending { it.first }
            .take(limit)
            .mapIndexed { i, pair -> toHit(pair.second, i) }
    }

    fun toHit(node: AccessibilityNodeInfo, index: Int): MobileHit {
        val r = Rect()
        node.getBoundsInScreen(r)
        return MobileHit(
            index = index,
            text = node.text?.toString().orEmpty(),
            desc = node.contentDescription?.toString().orEmpty(),
            viewId = node.viewIdResourceName.orEmpty(),
            className = node.className?.toString().orEmpty(),
            clickable = node.isClickable,
            editable = node.isEditable,
            scrollable = node.isScrollable,
            bounds = listOf(r.left, r.top, r.right, r.bottom),
        )
    }

    // 语义点击：本节点可点直接点；否则向上找最近可点祖先（点标签文本时常见）
    fun click(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var hops = 0
        while (current != null && hops < ANCESTOR_CAP) {
            if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            current = current.parent
            hops++
        }
        return false
    }

    fun setText(node: AccessibilityNodeInfo, text: String): Boolean = node.performAction(
        AccessibilityNodeInfo.ACTION_SET_TEXT,
        Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        },
    )

    // 当前聚焦的输入框：每窗口根先试输入焦点，再全树找第一个可编辑节点
    fun focusedEditable(roots: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        roots.forEach { root ->
            root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { if (it.isEditable) return it }
        }
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        roots.forEach(queue::add)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isEditable) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
        }
        return null
    }

    // 全窗口根 → 合成快照树（MobileUiTree.serialize 的输入；深度帽前置避免无谓遍历）
    fun snapshotWindows(roots: List<AccessibilityNodeInfo>, maxDepth: Int): MobileNode = MobileNode(
        className = "windows",
        children = roots.map { snapshot(it, 0, maxDepth) },
    )

    // AccessibilityNodeInfo 树 → 纯快照树
    fun snapshot(node: AccessibilityNodeInfo, depth: Int, maxDepth: Int): MobileNode {
        val r = Rect()
        node.getBoundsInScreen(r)
        val children = if (depth >= maxDepth) emptyList() else buildList {
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { add(snapshot(it, depth + 1, maxDepth)) }
            }
        }
        return MobileNode(
            text = node.text?.toString().orEmpty(),
            desc = node.contentDescription?.toString().orEmpty(),
            viewId = node.viewIdResourceName.orEmpty(),
            className = node.className?.toString().orEmpty(),
            clickable = node.isClickable,
            longClickable = node.isLongClickable,
            editable = node.isEditable,
            scrollable = node.isScrollable,
            bounds = listOf(r.left, r.top, r.right, r.bottom),
            children = children,
        )
    }

    private fun matches(
        node: AccessibilityNodeInfo,
        text: String?,
        viewId: String?,
        desc: String?,
        exact: Boolean,
    ): Boolean {
        if (text != null && !matchField(node.text?.toString(), text, exact)) return false
        if (viewId != null && !matchField(node.viewIdResourceName, viewId, exact)) return false
        if (desc != null && !matchField(node.contentDescription?.toString(), desc, exact)) return false
        return true
    }

    private fun matchField(actual: String?, query: String, exact: Boolean): Boolean {
        val a = actual ?: return false
        return if (exact) a == query else a.contains(query, ignoreCase = true)
    }

    private fun commonPrefixLen(a: String, b: String): Int {
        var i = 0
        while (i < a.length && i < b.length && a[i] == b[i]) i++
        return i
    }

    private const val ANCESTOR_CAP = 5
}

// 命中条目（mobile_find_element 与 click_element miss 候选共用；bounds = 屏幕坐标 l,t,r,b）
data class MobileHit(
    val index: Int,
    val text: String,
    val desc: String,
    val viewId: String,
    val className: String,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val bounds: List<Int>,
) {
    val centerX: Int get() = (bounds[0] + bounds[2]) / 2
    val centerY: Int get() = (bounds[1] + bounds[3]) / 2
}
