package com.mine.mio.core.designsystem.component

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * 冷启动首内容帧就绪回调：由 MainActivity 通过 SplashScreen.setKeepOnScreenCondition 持有启动屏，
 * 聊天壳在首帧内容真正挂载（非 Blank 空白态）时触发一次，彻底消除冷启动前 1–2 帧白屏/空屏一闪。
 */
val LocalColdStartReady = staticCompositionLocalOf<(() -> Unit)?> { null }
