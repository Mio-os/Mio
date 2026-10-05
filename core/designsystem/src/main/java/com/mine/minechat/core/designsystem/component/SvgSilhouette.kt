package com.mine.minechat.core.designsystem.component

/**
 * SVG 文本 → 是不是「剪影稿」（颜色由外部给）——品牌 logo 的着色分流判据（[BrandIcon] 消费）：
 *
 * 判据 = 文件里**没有写死任何有色相的颜色**，且出现过的无色相颜色不超过一种：
 *  - 全文 `currentColor`（现存单色 logo 全是这个写法）、或压根没有 `fill`（SVG 默认黑）→ 剪影 → 按主题前景色着色；
 *  - 写死了颜色（哪怕只有一色，如 `ai21.svg` 的 `#F0529C`）→ 真彩 → 原样固色，一个像素不改。
 *
 * 判的是**文件自己的声明**，不靠文件名后缀、也不靠人工登记表：写 `currentColor` 的稿子本来就等外部喂色，
 * 写死颜色的稿子就是要那个颜色。判错方向不对称——漏着色只是暗色下看不见（=旧行为），错着色是把品牌色抹成一片
 * 主题色（不可逆），所以边界一律往保守偏：两种灰度（黑白双色画稿）、`url(#渐变)`、认不出的颜色名（`gold` 之类）
 * 都判真彩、原样渲染。
 */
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

/** 无色相颜色 → 归一 key（`#000` 与 `black` 同 key，避免同一个黑被当成两种灰）；有色相或无法解析 → null。 */
private fun grayKey(value: String): String? = when {
    value.startsWith("#") -> hexGrayKey(value)
    value.startsWith("rgb") -> rgbGrayKey(value)
    else -> NamedGrays[value]
}

/** `#rgb` / `#rgba` / `#rrggbb` / `#rrggbbaa` → 三通道相等的才无色相。 */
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

/** `rgb(0,0,0)` / `rgb(0 0 0)` / `rgba(...)` → 取前三数比相等（`hsl()` 之类不在其列，落进 else 当认不出 → 真彩）。 */
private fun rgbGrayKey(value: String): String? {
    val channels = NumberPattern.findAll(value).mapNotNull { it.value.toIntOrNull() }.take(3).toList()
    if (channels.size < 3) return null
    val (r, g, b) = channels
    return if (r == g && g == b) "$r,$g,$b" else null
}

/** 取 `fill` / `stroke` / `stop-color` 的值：属性写法 `fill="…"` 与样式写法 `fill:…` 都收。
 *  `fill-opacity` / `stroke-width` 天然不命中——名字后必须紧跟 `=` 或 `:`。 */
private val PaintValuePattern =
    Regex("""(?:fill|stroke|stop-color)\s*[:=]\s*["']?\s*([^"';)}]+)""", RegexOption.IGNORE_CASE)

private val NumberPattern = Regex("""\d+(?:\.\d+)?""")

/** 非颜色值（`currentColor` 是"等外部喂色"，最该判剪影，故跳过而非当颜色）。 */
private val NonColorValues = setOf(
    "none", "transparent", "currentcolor", "inherit", "unset", "initial", "context-fill", "context-stroke",
)

/** 中性灰阶颜色名 → 归一 key；**只收真中性**的（带色相的灰如 ghostwhite 不收，落 else 当认不出 → 真彩）。 */
private val NamedGrays = mapOf(
    "black" to "0,0,0", "white" to "255,255,255", "gray" to "128,128,128", "grey" to "128,128,128",
    "silver" to "192,192,192", "gainsboro" to "220,220,220", "whitesmoke" to "245,245,245",
    "dimgray" to "105,105,105", "dimgrey" to "105,105,105",
    "darkgray" to "169,169,169", "darkgrey" to "169,169,169",
    "lightgray" to "211,211,211", "lightgrey" to "211,211,211",
)