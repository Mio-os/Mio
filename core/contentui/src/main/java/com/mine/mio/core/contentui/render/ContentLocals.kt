package com.mine.mio.core.contentui.render

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import com.mine.mio.core.designsystem.theme.CustomTextFonts

val LocalBodyStreaming = compositionLocalOf { false }
val LocalBodyFonts = compositionLocalOf { CustomTextFonts.System }
val LocalMessageHandlesCodeLongPress = staticCompositionLocalOf { false }
