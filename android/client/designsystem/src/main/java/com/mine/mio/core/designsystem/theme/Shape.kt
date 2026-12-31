package com.mine.mio.core.designsystem.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Shape
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

@Composable
internal fun editorFieldShape(): Shape = LocalMioStyleKit.current.tokens.shapes.control
