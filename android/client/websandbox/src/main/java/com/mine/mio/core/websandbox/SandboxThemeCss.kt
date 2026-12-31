package com.mine.mio.core.websandbox

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import java.util.Locale

// Material 3 主题色 → 官方 MCP Apps（SEP-1865 / McpUiStyleVariableKey）标准 CSS 变量表，
// 供 MCP Apps 握手（hostContext.styles.variables）、插件独立页与富内容 HTML 统一消费，零双套映射。
object SandboxThemeCss {

    // 所有键严格限定在官方 McpUiStyleVariableKey 枚举白名单内，确保通过 @modelcontextprotocol/ext-apps 严格 Zod 校验。
    fun variables(
        scheme: ColorScheme,
        sharpGeometry: Boolean = false,
        fontFamilyCss: String? = null,
        codeFontFamilyCss: String? = null,
        borderWidthDp: Float? = null,
    ): Map<String, String> = linkedMapOf<String, String>().apply {
        put("--color-background-primary", scheme.background.toCssHex())
        put("--color-background-secondary", scheme.surfaceContainer.toCssHex())
        put("--color-background-tertiary", scheme.surfaceContainerHigh.toCssHex())
        put("--color-background-inverse", scheme.inverseSurface.toCssHex())
        put("--color-background-info", scheme.primaryContainer.toCssHex())
        put("--color-background-danger", scheme.errorContainer.toCssHex())
        put("--color-text-primary", scheme.onBackground.toCssHex())
        put("--color-text-secondary", scheme.onSurfaceVariant.toCssHex())
        put("--color-text-tertiary", scheme.outline.toCssHex())
        put("--color-text-inverse", scheme.inverseOnSurface.toCssHex())
        put("--color-text-info", scheme.onPrimaryContainer.toCssHex())
        put("--color-text-danger", scheme.onErrorContainer.toCssHex())
        put("--color-border-primary", scheme.outlineVariant.toCssHex())
        put("--color-border-secondary", scheme.outline.toCssHex())
        put("--color-border-info", scheme.primary.toCssHex())
        put("--color-border-danger", scheme.error.toCssHex())
        put("--color-ring-primary", scheme.primary.toCssHex())
        put("--color-ring-secondary", scheme.secondary.toCssHex())
        put("--color-ring-info", scheme.primary.toCssHex())
        put("--color-ring-danger", scheme.error.toCssHex())
        put("--border-radius-xs", if (sharpGeometry) "0px" else "4px")
        put("--border-radius-sm", if (sharpGeometry) "0px" else "8px")
        put("--border-radius-md", if (sharpGeometry) "0px" else "12px")
        put("--border-radius-lg", if (sharpGeometry) "0px" else "16px")
        put("--border-radius-full", if (sharpGeometry) "0px" else "9999px")
        if (!fontFamilyCss.isNullOrBlank()) {
            put("--font-sans", sanitizeCssFontFamily(fontFamilyCss, SAFE_FALLBACK_SANS))
        }
        if (!codeFontFamilyCss.isNullOrBlank()) {
            put("--font-mono", sanitizeCssFontFamily(codeFontFamilyCss, SAFE_FALLBACK_MONO))
        }
        if (borderWidthDp != null && borderWidthDp.isFinite() && borderWidthDp > 0f) {
            put("--border-width-regular", formatCssPx(borderWidthDp))
        }
    }

    fun styleTag(
        scheme: ColorScheme,
        dark: Boolean,
        sharpGeometry: Boolean = false,
        fontFamilyCss: String? = null,
        codeFontFamilyCss: String? = null,
        borderWidthDp: Float? = null,
    ): String {
        val decls = variables(
            scheme = scheme,
            sharpGeometry = sharpGeometry,
            fontFamilyCss = fontFamilyCss,
            codeFontFamilyCss = codeFontFamilyCss,
            borderWidthDp = borderWidthDp,
        ).entries.joinToString(";") { (k, v) -> "$k:$v" }
        val colorScheme = if (dark) "dark" else "light"
        return "<style id=\"mio-theme-vars\">:root{color-scheme:$colorScheme;$decls;}</style>"
    }

    // 供已加载文档热切换主题时经 evaluateJavascript 注入更新。
    fun applyScript(
        scheme: ColorScheme,
        dark: Boolean,
        sharpGeometry: Boolean = false,
        fontFamilyCss: String? = null,
        codeFontFamilyCss: String? = null,
        borderWidthDp: Float? = null,
    ): String {
        val entries = variables(
            scheme = scheme,
            sharpGeometry = sharpGeometry,
            fontFamilyCss = fontFamilyCss,
            codeFontFamilyCss = codeFontFamilyCss,
            borderWidthDp = borderWidthDp,
        ).entries.joinToString(";") { (k, v) ->
            "r.setProperty('$k','${escapeJsSingleQuoted(v)}')"
        }
        val colorScheme = if (dark) "dark" else "light"
        return "(function(){var r=document.documentElement.style;r.colorScheme='$colorScheme';$entries;})()"
    }

    private val SafeCssFontFamilyRegex = Regex("""\A[A-Za-z0-9 ,"'_-]+\z""")
    private const val SAFE_FALLBACK_SANS = "sans-serif"
    private const val SAFE_FALLBACK_MONO = "monospace"

    internal fun sanitizeCssFontFamily(raw: String?, fallback: String): String {
        if (raw == null || raw.any { it == '\n' || it == '\r' || it == '\u2028' || it == '\u2029' }) {
            return fallback
        }
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return fallback
        return if (SafeCssFontFamilyRegex.matches(trimmed)) trimmed else fallback
    }

    internal fun escapeJsSingleQuoted(value: String): String =
        value
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\u2028", "\\u2028")
            .replace("\u2029", "\\u2029")

    private fun formatCssPx(dp: Float): String {
        val rounded = dp.toInt()
        return if (dp == rounded.toFloat()) "${rounded}px" else String.format(Locale.US, "%.2fpx", dp)
    }

    internal fun Color.toCssHex(): String = String.format("#%06X", 0xFFFFFF and toArgb())
}
