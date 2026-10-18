package com.mine.minechat.feature.chat.message

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import com.mine.minechat.core.designsystem.component.AppSnackbarState

/**
 * 提示条通道（二十拍 2026-10-18）：ChatScaffoldContent provide（宿主 = 内容区顶部 [AppSnackbarHost]），
 * 消息树深处（代码卡长按复制等）直接 `current?.show(msg)`。未 provide（@Preview / 弹层内）= null
 * 静默空转——动作照做、不弹条（弹窗有自己的窗，顶部提示条与其无涉）。
 */
internal val LocalSnackbarState: ProvidableCompositionLocal<AppSnackbarState?> =
    compositionLocalOf { null }
