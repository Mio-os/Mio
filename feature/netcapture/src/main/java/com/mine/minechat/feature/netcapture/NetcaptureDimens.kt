package com.mine.minechat.feature.netcapture

import androidx.compose.ui.unit.dp

/**
 * netcapture feature 级共享尺寸（§7.7）：当前仅 JSON 树组件跨文件共用
 * （component/JsonTree.kt 容器节点 + component/JsonLeafNodes.kt 叶子节点）；
 * 单文件私有尺寸仍留在各自文件顶部 private val。
 */
internal object NetcaptureDimens {
    /** JSON 树：每层缩进步长（节点行 start padding = depth × 此值）。 */
    val jsonDepthIndent = 16.dp

    /** JSON 树：展开箭头图标尺寸（叶子行/闭括号行再额外偏移此值，与父级箭头后的 key 文本对齐）。 */
    val jsonArrowSize = 14.dp

    /** JSON 树：节点行垂直内边距。 */
    val jsonNodeVerticalPadding = 2.dp
}
