package com.mine.minechat.core.designsystem.component

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf

// 「本 Nav 页是否为回退栈顶」信号（app 壳 → feature 页面下发）：BackHandler.enabled 必须以本值为门，未提供默认 true
val LocalNavForeground: ProvidableCompositionLocal<Boolean> = compositionLocalOf { true }
