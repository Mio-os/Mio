package com.mine.minechat.feature.netcapture

import androidx.compose.ui.unit.dp

// netcapture feature 级共享尺寸：JSON 树组件跨文件共用；单文件私有尺寸留在各自文件顶部
internal object NetcaptureDimens {
    // JSON 树：每层缩进步长
    val jsonDepthIndent = 16.dp

    // JSON 树：展开箭头图标尺寸
    val jsonArrowSize = 14.dp

    // JSON 树：节点行垂直内边距
    val jsonNodeVerticalPadding = 2.dp
}
