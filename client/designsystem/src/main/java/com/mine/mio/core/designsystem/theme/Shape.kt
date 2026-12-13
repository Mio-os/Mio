package com.mine.mio.core.designsystem.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Shape
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MioStyleKits

@Composable
internal fun editorFieldShape(): Shape =
    RoundedCornerShape(LocalMioStyleKit.current.shapes.mediumCorner)

val AppShapes: Shapes = MioStyleKits.Default.shapes.toMaterialShapes()
