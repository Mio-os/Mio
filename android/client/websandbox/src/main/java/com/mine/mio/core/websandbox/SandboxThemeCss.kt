package com.mine.mio.core.websandbox

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

// Material 3 主题色 → 官方 MCP Apps（SEP-1865 / McpUiStyleVariableKey）标准 CSS 变量表，
// 供 MCP Apps 握手（hostContext.styles.variables）、插件独立页与富内容 HTML 统一消费，零双套映射。
object SandboxThemeCss {

    // 所有键严格限定在官方 McpUiStyleVariableKey 枚举白名单内，确保通过 @modelcontextprotocol/ext-apps 严格 Zod 校验。
    fun variables(scheme: ColorScheme, sharpGeometry: Boolean = false): Map<String, String> = linkedMapOf(
        "--color-background-primary" to scheme.background.toCssHex(),
        "--color-background-secondary" to scheme.surfaceContainer.toCssHex(),
        "--color-background-tertiary" to scheme.surfaceContainerHigh.toCssHex(),
        "--color-background-inverse" to scheme.inverseSurface.toCssHex(),
        "--color-background-info" to scheme.primaryContainer.toCssHex(),
        "--color-background-danger" to scheme.errorContainer.toCssHex(),
        "--color-text-primary" to scheme.onBackground.toCssHex(),
        "--color-text-secondary" to scheme.onSurfaceVariant.toCssHex(),
        "--color-text-tertiary" to scheme.outline.toCssHex(),
        "--color-text-inverse" to scheme.inverseOnSurface.toCssHex(),
        "--color-text-info" to scheme.onPrimaryContainer.toCssHex(),
        "--color-text-danger" to scheme.onErrorContainer.toCssHex(),
        "--color-border-primary" to scheme.outlineVariant.toCssHex(),
        "--color-border-secondary" to scheme.outline.toCssHex(),
        "--color-border-info" to scheme.primary.toCssHex(),
        "--color-border-danger" to scheme.error.toCssHex(),
        "--color-ring-primary" to scheme.primary.toCssHex(),
        "--color-ring-secondary" to scheme.secondary.toCssHex(),
        "--color-ring-info" to scheme.primary.toCssHex(),
        "--color-ring-danger" to scheme.error.toCssHex(),
        "--border-radius-xs" to if (sharpGeometry) "0px" else "4px",
        "--border-radius-sm" to if (sharpGeometry) "0px" else "8px",
        "--border-radius-md" to if (sharpGeometry) "0px" else "12px",
        "--border-radius-lg" to if (sharpGeometry) "0px" else "16px",
        "--border-radius-full" to if (sharpGeometry) "0px" else "9999px",
    )

    fun styleTag(scheme: ColorScheme, dark: Boolean, sharpGeometry: Boolean = false): String {
        val decls = variables(scheme, sharpGeometry).entries.joinToString(";") { (k, v) -> "$k:$v" }
        val colorScheme = if (dark) "dark" else "light"
        return "<style id=\"mio-theme-vars\">:root{color-scheme:$colorScheme;$decls;}</style>"
    }

    // 供已加载文档热切换主题时经 evaluateJavascript 注入更新。
    fun applyScript(scheme: ColorScheme, dark: Boolean, sharpGeometry: Boolean = false): String {
        val entries = variables(scheme, sharpGeometry).entries.joinToString(";") { (k, v) ->
            "r.setProperty('$k','$v')"
        }
        val colorScheme = if (dark) "dark" else "light"
        return "(function(){var r=document.documentElement.style;r.colorScheme='$colorScheme';$entries;})()"
    }

    internal fun Color.toCssHex(): String = String.format("#%06X", 0xFFFFFF and toArgb())
}
