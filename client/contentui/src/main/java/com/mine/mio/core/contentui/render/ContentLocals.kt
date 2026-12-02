package com.mine.mio.core.contentui.render

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.input.pointer.PointerId
import com.mine.mio.core.designsystem.theme.CustomTextFonts

/** 协调代码块与外层消息气泡的长按归属：子块在 Main 阶段登记 down.id，父气泡同手势即让路。 */
class CodeLongPressOwnership {
    private var claimedId: Long = Long.MIN_VALUE

    fun claim(id: PointerId) {
        claimedId = id.value
    }

    fun isClaimed(id: PointerId): Boolean = claimedId == id.value
}

val LocalBodyStreaming = compositionLocalOf { false }
val LocalBodyFonts = compositionLocalOf { CustomTextFonts.System }
val LocalCodeLongPressEnabled = staticCompositionLocalOf { true }
val LocalCodeLongPressOwnership = staticCompositionLocalOf<CodeLongPressOwnership?> { null }
