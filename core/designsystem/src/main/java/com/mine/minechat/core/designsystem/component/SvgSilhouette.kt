package com.mine.minechat.core.designsystem.component

// SVG 文本 → 是否「剪影稿」（颜色由外部给），品牌 logo 着色分流判据（BrandIcon 消费）：
// 无有色相颜色且灰不超过一种 → 剪影，写死颜色或边界情况一律保守判真彩
internal fun isSilhouetteSvg(text: String): Boolean {
    val grays = HashSet<String>()
    for (match in PaintValuePattern.findAll(text)) {
        val value = match.groupValues[1].trim().lowercase()
        // 不是颜色值：none / transparent / currentColor（正是"等外部喂色"）、url(#渐变)（颜色在 stop-color 里，已另收）
        if (value in NonColorValues || value.startsWith("url(")) continue
        val gray = grayKey(value) ?: return false // 有色相 / 认不出的颜色名 → 真彩稿
        grays += gray
        if (grays.size > 1) return false // 两种灰 = 黑白双色画稿，按保守当真彩
    }
    return true
}

// 无色相颜色 → 归一 key（#000 与 black 同 key）；有色相或无法解析 → null
private fun grayKey(value: String): String? = when {
    value.startsWith("#") -> hexGrayKey(value)
    value.startsWith("rgb") -> rgbGrayKey(value)
    else -> NamedGrays[value]
}

// `#rgb` / `#rgba` / `#rrggbb` / `#rrggbbaa` → 三通道相等的才无色相
private fun hexGrayKey(value: String): String? {
    val digits = value.removePrefix("#")
    val expanded = when (digits.length) {
        3, 4 -> digits.take(3).map { "$it$it" }.joinToString("")
        6, 8 -> digits.take(6)
        else -> return null
    }
    val r = expanded.substring(0, 2).toIntOrNull(16) ?: return null
    val g = expanded.substring(2, 4).toIntOrNull(16) ?: return null
    val b = expanded.substring(4, 6).toIntOrNull(16) ?: return null
    return if (r == g && g == b) "$r,$g,$b" else null
}

// `rgb(...)` / `rgba(...)` → 取前三数比相等
private fun rgbGrayKey(value: String): String? {
    val channels = NumberPattern.findAll(value).mapNotNull { it.value.toIntOrNull() }.take(3).toList()
    if (channels.size < 3) return null
    val (r, g, b) = channels
    return if (r == g && g == b) "$r,$g,$b" else null
}

// 取 fill / stroke / stop-color 的值：属性写法与样式写法都收；fill-opacity 等天然不命中
private val PaintValuePattern =
    Regex("""(?:fill|stroke|stop-color)\s*[:=]\s*["']?\s*([^"';)}]+)""", RegexOption.IGNORE_CASE)

private val NumberPattern = Regex("""\d+(?:\.\d+)?""")

// 非颜色值（currentColor 是「等外部喂色」，跳过而非当颜色）
private val NonColorValues = setOf(
    "none", "transparent", "currentcolor", "inherit", "unset", "initial", "context-fill", "context-stroke",
)

// 中性灰阶颜色名 → 归一 key；只收真中性的（带色相的灰不收）
private val NamedGrays = mapOf(
    "black" to "0,0,0", "white" to "255,255,255", "gray" to "128,128,128", "grey" to "128,128,128",
    "silver" to "192,192,192", "gainsboro" to "220,220,220", "whitesmoke" to "245,245,245",
    "dimgray" to "105,105,105", "dimgrey" to "105,105,105",
    "darkgray" to "169,169,169", "darkgrey" to "169,169,169",
    "lightgray" to "211,211,211", "lightgrey" to "211,211,211",
)