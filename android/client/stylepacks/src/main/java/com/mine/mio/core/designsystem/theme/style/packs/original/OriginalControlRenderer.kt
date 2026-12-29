package com.mine.mio.core.designsystem.theme.style.packs.original

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Button as M3Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton as M3OutlinedButton
import androidx.compose.material3.TextButton as M3TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import com.mine.mio.core.designsystem.theme.style.DefaultControlRenderer

/** Mio 原风控件渲染器：保持经典 Material 3 按钮药丸廓形与分离拼合卡片分组。 */
object OriginalControlRenderer : DefaultControlRenderer() {
    @Composable
    override fun Button(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        shape: Shape?,
        colors: ButtonColors?,
        contentPadding: PaddingValues,
        content: @Composable RowScope.() -> Unit,
    ) {
        M3Button(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: ButtonDefaults.shape,
            colors = colors ?: ButtonDefaults.buttonColors(),
            contentPadding = contentPadding,
            content = content,
        )
    }

    @Composable
    override fun TonalButton(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        shape: Shape?,
        colors: ButtonColors?,
        contentPadding: PaddingValues,
        content: @Composable RowScope.() -> Unit,
    ) {
        FilledTonalButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: ButtonDefaults.filledTonalShape,
            colors = colors ?: ButtonDefaults.filledTonalButtonColors(),
            contentPadding = contentPadding,
            content = content,
        )
    }

    @Composable
    override fun OutlinedButton(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        shape: Shape?,
        colors: ButtonColors?,
        border: BorderStroke?,
        contentPadding: PaddingValues,
        content: @Composable RowScope.() -> Unit,
    ) {
        M3OutlinedButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: ButtonDefaults.outlinedShape,
            colors = colors ?: ButtonDefaults.outlinedButtonColors(),
            border = border ?: ButtonDefaults.outlinedButtonBorder(enabled),
            contentPadding = contentPadding,
            content = content,
        )
    }

    @Composable
    override fun TextButton(
        onClick: () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        shape: Shape?,
        colors: ButtonColors?,
        contentPadding: PaddingValues,
        content: @Composable RowScope.() -> Unit,
    ) {
        M3TextButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            shape = shape ?: ButtonDefaults.textShape,
            colors = colors ?: ButtonDefaults.textButtonColors(),
            contentPadding = contentPadding,
            content = content,
        )
    }
}
