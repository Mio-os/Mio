package com.mine.mio.core.websandbox

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

// Material 3 主题色 → 沙箱页面标准 CSS 变量（--mio-*），供插件独立页、MCP Apps 与富内容 HTML 统一贴合明暗皮肤。
object SandboxThemeCss {

    fun variables(scheme: ColorScheme, dark: Boolean): Map<String, String> = linkedMapOf(
        "--mio-color-scheme" to if (dark) "dark" else "light",
        "--mio-bg" to scheme.background.toCssHex(),
        "--mio-on-bg" to scheme.onBackground.toCssHex(),
        "--mio-surface" to scheme.surface.toCssHex(),
        "--mio-on-surface" to scheme.onSurface.toCssHex(),
        "--mio-surface-variant" to scheme.surfaceContainer.toCssHex(),
        "--mio-on-surface-variant" to scheme.onSurfaceVariant.toCssHex(),
        "--mio-primary" to scheme.primary.toCssHex(),
        "--mio-on-primary" to scheme.onPrimary.toCssHex(),
        "--mio-primary-container" to scheme.primaryContainer.toCssHex(),
        "--mio-on-primary-container" to scheme.onPrimaryContainer.toCssHex(),
        "--mio-outline" to scheme.outlineVariant.toCssHex(),
        "--mio-error" to scheme.error.toCssHex(),
        "--mio-on-error" to scheme.onError.toCssHex(),
    )

    fun styleTag(scheme: ColorScheme, dark: Boolean): String {
        val decls = variables(scheme, dark).entries.joinToString(";") { (k, v) -> "$k:$v" }
        val colorScheme = if (dark) "dark" else "light"
        return "<style id=\"mio-theme-vars\">:root{color-scheme:$colorScheme;$decls;}</style>"
    }

    // 供已加载文档热切换主题时经 evaluateJavascript 注入更新。
    fun applyScript(scheme: ColorScheme, dark: Boolean): String {
        val entries = variables(scheme, dark).entries.joinToString(";") { (k, v) ->
            "r.setProperty('$k','$v')"
        }
        val colorScheme = if (dark) "dark" else "light"
        return "(function(){var r=document.documentElement.style;r.colorScheme='$colorScheme';$entries;})()"
    }

    internal fun Color.toCssHex(): String = String.format("#%06X", 0xFFFFFF and toArgb())
}
