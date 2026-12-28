package com.mine.mio.core.designsystem.theme

import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Shape
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MioStyleKits

@Composable
internal fun editorFieldShape(): Shape = LocalMioStyleKit.current.tokens.shapes.control

val AppShapes: Shapes = MioStyleKits.Default.shapes.toMaterialShapes()
