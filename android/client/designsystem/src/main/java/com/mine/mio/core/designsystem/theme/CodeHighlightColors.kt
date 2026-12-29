package com.mine.mio.core.designsystem.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color

// 代码语法高亮色板契约（15 槽）：基线归属 L1 `:client:color`，经 `StylePack.resolveColors` 统一产出。
@Immutable
data class CodeHighlightColors(
    val keyword: Color,
    val string: Color,
    val number: Color,
    val comment: Color,
    val function: Color,
    val operator: Color,
    val punctuation: Color,
    val className: Color,
    val property: Color,
    val boolean: Color,
    val variable: Color,
    val tag: Color,
    val attrName: Color,
    val attrValue: Color,
    val fallback: Color,
)

// 读取代码高亮色板：单源委托至唯一 `LocalStyleColors`（零独立默认值兜底）
val MaterialTheme.codeHighlightColors: CodeHighlightColors
    @Composable
    @ReadOnlyComposable
    get() = LocalStyleColors.current.codeHighlightColors
