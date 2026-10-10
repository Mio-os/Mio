package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import com.mine.minechat.feature.chat.message.parts.richtext.parseCssFontSize

/**
 * mini CSS 解析器（台账 T10，方案 §3.5 / D13）：`style` 属性声明串与 `<style>` 块规则表
 * → [RichCssStyle] / [MiniCssRule] 纯数据。
 *
 * **永不抛异常**（悬崖纪律）：认得的属性/值收下，认不得的静默丢弃——背景色没了字还在；
 * 解析不了的选择器（后代/复合/伪类非 :hover）、`@media` 嵌套块、`!important` 后缀、
 * 块注释一律剥掉或整条丢弃。px 直收、em 按 ×16 换算、% 只收 width（其余百分比无
 * 布局语义）、纯数字当 px。
 */
internal object MiniCss {

    /** 解析 style 属性（或规则体）声明串 → 样式子集；全不认识 = 默认实例（空样式）。 */
    fun parseDeclarations(raw: String): RichCssStyle {
        var s = RichCssStyle()
        declarations(raw).forEach { (prop, value) ->
            s = apply(s, prop, value) ?: s
        }
        return s
    }

    /** 解析 `<style>` 块全文 → 规则表（hover 规则标记 [MiniCssRule.hover]）。 */
    fun parseStylesheet(raw: String): List<MiniCssRule> {
        val rules = mutableListOf<MiniCssRule>()
        val cleaned = raw.replace(COMMENT, " ")
        var cursor = 0
        while (cursor < cleaned.length) {
            val brace = cleaned.indexOf('{', cursor)
            if (brace < 0) break
            // 跳过 @media 等嵌套 at-rule：找与其配对的右括号（深度计数）
            val selectorText = cleaned.substring(cursor, brace).trim()
            val ruleBody = if (selectorText.startsWith("@")) {
                val end = matchingClose(cleaned, brace) ?: cleaned.length
                cursor = end + 1
                ""
            } else {
                val end = cleaned.indexOf('}', brace + 1).let { if (it < 0) cleaned.length else it }
                cursor = end + 1
                cleaned.substring(brace + 1, end)
            }
            if (ruleBody.isNotEmpty() && !selectorText.startsWith("@")) {
                parseSelectorList(selectorText)?.forEach { (selector, hover) ->
                    val style = parseDeclarations(ruleBody)
                    if (style.hasVisuals()) rules += MiniCssRule(selector, style, hover)
                }
            }
        }
        return rules
    }

    /** 元素匹配规则表（按表序合并，后命中覆盖同字段）+ style 属性声明 → 生效块样式。 */
    fun resolve(
        rules: List<MiniCssRule>,
        tag: String,
        classes: Set<String>,
        id: String,
        styleAttr: String,
    ): RichCssBlockStyle? {
        var normal: RichCssStyle? = null
        var pressed: RichCssStyle? = null
        rules.forEach { rule ->
            if (rule.selector.matches(tag, classes, id)) {
                normal = if (rule.hover) normal else merge(normal, rule.style)
                pressed = if (rule.hover) merge(pressed, rule.style) else pressed
            }
        }
        if (styleAttr.isNotBlank()) {
            val own = parseDeclarations(styleAttr)
            normal = merge(normal, own)
        }
        val finalNormal = normal ?: return null
        if (!finalNormal.hasVisuals()) return null
        return RichCssBlockStyle(finalNormal, pressed?.takeIf { it.hasVisuals() })
    }

    /** 非空字段覆盖（样式属性 > 规则表 = 后写优先；布尔真值叠加）。 */
    internal fun merge(base: RichCssStyle?, overlay: RichCssStyle): RichCssStyle {
        if (base == null) return overlay
        return RichCssStyle(
            background = overlay.background ?: base.background,
            borderRadiusPx = overlay.borderRadiusPx ?: base.borderRadiusPx,
            paddingPx = overlay.paddingPx ?: base.paddingPx,
            widthPercent = overlay.widthPercent ?: base.widthPercent,
            flexDirection = overlay.flexDirection ?: base.flexDirection,
            gapPx = overlay.gapPx ?: base.gapPx,
            color = overlay.color ?: base.color,
            fontSizeEm = overlay.fontSizeEm ?: base.fontSizeEm,
            bold = base.bold || overlay.bold,
            italic = base.italic || overlay.italic,
            underline = base.underline || overlay.underline,
            lineThrough = base.lineThrough || overlay.lineThrough,
            align = overlay.align ?: base.align,
        )
    }

    // ── 内部 ─────────────────────────────────────────────────────────────

    private val COMMENT = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL)
    private val HOVER = Regex(":hover\\s*$", RegexOption.IGNORE_CASE)

    /** 拆声明：剥 !important/注释 → `prop: value` 对；无冒号的段丢弃。 */
    private fun declarations(raw: String): List<Pair<String, String>> =
        raw.replace(COMMENT, " ").split(";").mapNotNull { chunk ->
            val idx = chunk.indexOf(':')
            if (idx <= 0) return@mapNotNull null
            val prop = chunk.substring(0, idx).trim().lowercase()
            val value = chunk.substring(idx + 1).replace("!important", "", ignoreCase = true).trim()
            if (prop.isEmpty() || value.isEmpty()) null else prop to value.lowercase()
        }

    /** 单属性应用；不认识的属性/值返回 null（调用方保持原样 = 悬崖静默丢弃）。 */
    private fun apply(s: RichCssStyle, prop: String, value: String): RichCssStyle? = when (prop) {
        "display" -> if (value == "flex") s else null
        "flex-direction" -> when (value) {
            "row", "row-reverse" -> s.copy(flexDirection = CssFlexDirection.Row)
            "column", "column-reverse" -> s.copy(flexDirection = CssFlexDirection.Column)
            else -> null
        }
        "gap", "column-gap", "row-gap" -> s.copy(gapPx = lengthPx(value) ?: return null)
        "background-color", "background" -> parseBackground(value)?.let { s.copy(background = it) }
        "border-radius" -> lengthPx(value)?.let { s.copy(borderRadiusPx = it) }
        "padding" -> parseSides(value)?.let { s.copy(paddingPx = it) }
        "width" -> {
            if (value.endsWith("%")) {
                value.dropLast(1).toFloatOrNull()?.takeIf { it > 0f && it <= 100f }
                    ?.let { s.copy(widthPercent = it) }
            } else {
                null
            }
        }
        "color" -> if (looksLikeColor(value)) s.copy(color = value) else null
        "font-size" -> parseCssFontSize(value)?.let { s.copy(fontSizeEm = it) }
        "font-weight" -> if (value == "bold" || value == "bolder" || (value.toIntOrNull() ?: 0) >= 600) {
            s.copy(bold = true)
        } else {
            null
        }
        "font-style" -> if (value == "italic" || value == "oblique") s.copy(italic = true) else null
        "text-decoration" -> {
            // 双值并存（underline line-through）两旗都要
            var next = s
            if ("underline" in value) next = next.copy(underline = true)
            if ("line-through" in value) next = next.copy(lineThrough = true)
            if (next != s) next else null
        }
        "text-align" -> when (value) {
            "center" -> s.copy(align = CssAlign.Center)
            "right", "end" -> s.copy(align = CssAlign.End)
            "left", "start" -> s.copy(align = CssAlign.Start)
            else -> null
        }
        else -> null
    }

    /** 长度：px 直收、纯数当 px、em/rem ×16；其余（%/vw/pt/auto）= 悬崖 null。 */
    private fun lengthPx(value: String): Float? {
        val v = value.trim()
        if (v.endsWith("px")) return v.dropLast(2).trim().toFloatOrNull()
        if (v.endsWith("em") || v.endsWith("rem")) return v.dropLast(2).trim().toFloatOrNull()?.times(16f)
        return v.toFloatOrNull()
    }

    private fun parseSides(value: String): CssSides? {
        val parts = value.trim().split(Regex("\\s+"))
        if (parts.isEmpty() || parts.size > 4) return null
        val px = parts.map { lengthPx(it) ?: return null }
        return when (px.size) {
            1 -> CssSides(px[0], px[0], px[0], px[0])
            2 -> CssSides(px[1], px[0], px[1], px[0]) // 上下 左右
            3 -> CssSides(px[1], px[0], px[1], px[2])
            else -> CssSides(px[3], px[0], px[1], px[2]) // 上 右 下 左（左→start 右→end）
        }
    }

    /** 背景：linear-gradient(...) 或纯色（CSS 名色/#hex；非色值 = 悬崖 null）。 */
    private fun parseBackground(value: String): RichCssBackground? {
        val v = value.trim()
        if (v.startsWith("linear-gradient(") && v.endsWith(")")) {
            val args = v.substring("linear-gradient(".length, v.length - 1)
            val rawStops = args.split(",").map { it.trim() }
            // 首参若是方向（to x / 角度）则吃掉；色标里的位置百分比剥掉只留色
            val direction = rawStops.firstOrNull()?.takeIf { it.startsWith("to ") || it.endsWith("deg") }
            val stops = rawStops.drop(if (direction != null) 1 else 0)
                .map { stop -> stop.split(Regex("\\s+")).firstOrNull() ?: stop }
                .filter { looksLikeColor(it) }
            if (stops.size < 2) return null
            val vertical = direction == null || direction in setOf("to bottom", "to top", "180deg", "0deg")
            return RichCssBackground.Gradient(stops, vertical)
        }
        return if (looksLikeColor(v)) RichCssBackground.Solid(v) else null
    }

    /** 粗判「像个颜色」：#hex / 常用名色白名单交给渲染端 parseCssColor，此处拦明显非色值。 */
    private fun looksLikeColor(v: String): Boolean =
        v.startsWith("#") || v in CSS_COLOR_NAMES

    private val CSS_COLOR_NAMES = setOf(
        "black", "silver", "gray", "grey", "white", "maroon", "red", "purple", "fuchsia",
        "magenta", "green", "lime", "olive", "yellow", "navy", "blue", "teal", "aqua",
        "cyan", "orange", "gold", "pink", "brown", "violet", "indigo", "coral", "salmon",
        "crimson", "turquoise", "lavender", "khaki", "plum", "orchid", "chocolate",
        "tomato", "skyblue", "hotpink", "lightgreen", "beige", "ivory", "transparent",
    )

    /** 选择器列表：`a, .b:hover` → [(Selector, hover)]；单段只认 tag/.class/#id/`*`。 */
    private fun parseSelectorList(text: String): List<Pair<MiniCssSelector, Boolean>>? {
        return text.split(",").mapNotNull { part ->
            var raw = part.trim()
            if (raw.isEmpty()) return@mapNotNull null
            val hover = HOVER.containsMatchIn(raw)
            if (hover) raw = raw.replace(HOVER, "").trim()
            val selector = when {
                raw == "*" -> MiniCssSelector()
                raw.startsWith(".") -> raw.drop(1).takeIf { it.matches(WORD) }?.let { MiniCssSelector(className = it) }
                raw.startsWith("#") -> raw.drop(1).takeIf { it.matches(WORD) }?.let { MiniCssSelector(id = it) }
                raw.matches(WORD) -> MiniCssSelector(tag = raw)
                else -> null // 后代/复合/属性选择器 = 悬崖整条丢弃
            }
            selector?.let { it to hover }
        }.takeIf { it.isNotEmpty() }
    }

    private val WORD = Regex("[a-zA-Z0-9_-]+")

    /** 与 [openBrace] 配对的右括号下标（@media 嵌套深度计数；找不到 = null）。 */
    private fun matchingClose(text: String, openBrace: Int): Int? {
        var depth = 0
        for (i in openBrace until text.length) {
            when (text[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return null
    }
}
