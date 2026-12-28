package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect

// 全屏阅读入口的挂载就是打开动作；同一挂载内不随重组重复进入阅读。
@Composable
internal fun ReadingOnEntry() {
    val anchor = LocalListAnchor.current
    LaunchedEffect(anchor) { anchor?.enterReading() }
}
