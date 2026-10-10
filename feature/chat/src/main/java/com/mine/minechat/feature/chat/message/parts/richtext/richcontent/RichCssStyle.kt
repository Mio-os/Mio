package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

/**
 * ② mini CSS 子集模型（台账 T10，方案 §3.5 表全项 / D13）。
 *
 * 纯数据、零 Compose 依赖（JVM 可测）；**raw 字符串承载颜色**（#hex / CSS 名色 / 渐变色标），
 * 渲染端才经正文管线 [parseCssColor] + [readableTextColor] 解析与暗色修正——与
 * [RichHtmlStyle] 的 [RichHtmlStyle.color] 同一纪律。
 *
 * 子集面（§3.5 表）：
 *  - 布局：`display:flex` + `flex-direction` + `gap` → [flexDirection]/[gapPx]；
 *  - 盒子：`background(-color)`/`linear-gradient`/`border-radius`/`padding`/`width:%`；
 *  - 文本：`color`/`font-size`/`font-weight`/`font-style`/`text-decoration`/`text-align`；
 *  - 视图态：`:hover` 规则 → [RichCssBlockStyle.pressed]（D14：移动端无悬停 = 按压反馈）。
 *
 * **子集悬崖**（D13）：解析不了的属性/值/选择器一律**静默丢弃**——背景色没了字还在，
 * 永不因样式失败丢内容或整块报错。
 */
internal data class RichCssStyle(
    // ── 盒子 ──
    val background: RichCssBackground? = null,
    /** px；`border-radius` 百分比形态（50% 药丸）无布局宽度不可解 = 悬崖丢弃。 */
    val borderRadiusPx: Float? = null,
    val paddingPx: CssSides? = null,
    /** `width:NN%` 0..100（进度条族）；px 定宽在流式列里不可解 = 悬崖丢弃。 */
    val widthPercent: Float? = null,
    // ── 布局 ──
    /** `display:flex` + `flex-direction`；null = 普通块（Column 语义不变）。 */
    val flexDirection: CssFlexDirection? = null,
    val gapPx: Float? = null,
    // ── 文本 ──
    val color: String? = null,
    /** em 倍率（相对继承链，乘法语义 = CSS em 本义）。 */
    val fontSizeEm: Float? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val lineThrough: Boolean = false,
    val align: CssAlign? = null,
) {
    /** 有无任何可渲染效果（全空 = 不包修饰，免组合噪音）。 */
    fun hasVisuals(): Boolean =
        background != null || borderRadiusPx != null || paddingPx != null ||
            widthPercent != null || flexDirection != null || gapPx != null ||
            color != null || fontSizeEm != null || bold || italic ||
            underline || lineThrough || align != null
}

/** 块的生效样式：[normal] 常态 + [pressed] 按压态（`:hover` 规则，D14 二分法的视图态半边）。 */
internal data class RichCssBlockStyle(
    val normal: RichCssStyle,
    val pressed: RichCssStyle? = null,
)

/** 背景：纯色或线性渐变（色标原样串，渲染端解析）。 */
internal sealed interface RichCssBackground {
    data class Solid(val color: String) : RichCssBackground
    /**
     * 线性渐变（进度条族）：[stops] 色标（≥2 才有效）；[vertical] = to bottom/top，
     * 水平 to right/left 或 90deg/270deg；色标内百分比位置暂不消费（悬崖——均匀分布近似）。
     */
    data class Gradient(val stops: List<String>, val vertical: Boolean) : RichCssBackground
}

/** 四边内距（px）：1/2/4 值形态统一展开（2 值 = 上下/左右）。 */
internal data class CssSides(val start: Float, val top: Float, val end: Float, val bottom: Float)

internal enum class CssFlexDirection { Row, Column }

internal enum class CssAlign { Start, Center, End }

/** `<style>` 块的规则：选择器只收**单段**形态（tag / .class / #id / `*`），其余整条丢弃（悬崖）。 */
internal data class MiniCssRule(
    val selector: MiniCssSelector,
    val style: RichCssStyle,
    /** `:hover` 规则 → 折进目标块的按压态（D14）。 */
    val hover: Boolean = false,
)

internal data class MiniCssSelector(
    val tag: String? = null,
    val className: String? = null,
    val id: String? = null,
) {
    fun matches(tag: String, classes: Set<String>, id: String): Boolean {
        if (this.tag != null && this.tag != tag) return false
        if (className != null && className !in classes) return false
        if (this.id != null && this.id != id) return false
        return true
    }
}
