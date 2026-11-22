package com.mine.minechat.core.designsystem.component

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 剪影判定单测（isSilhouetteSvg，品牌 logo 着色分流）：currentColor / 无 fill / 黑白灰单色 → 剪影，
// 写死有色相颜色 → 真彩；用例取值全部来自 assets/icons 的真实文件
class SvgSilhouetteTest {

    @Test
    fun `currentColor 与无 fill 的稿子判剪影`() {
        // provider/anthropic.svg：根节点 fill="currentColor"，颜色等外部喂
        assertTrue(
            isSilhouetteSvg(
                """<svg fill="currentColor" viewBox="0 0 24 24"><path d="M13.827 3.52h3.603L24 20"/></svg>""",
            ),
        )
        // 样式写法同义
        assertTrue(isSilhouetteSvg("""<svg style="fill:currentColor"><path d="M0 0h24"/></svg>"""))
        // 压根没写 fill = SVG 默认黑，同样该随主题（暗色下否则看不见）
        assertTrue(isSilhouetteSvg("""<svg viewBox="0 0 24 24"><path d="M0 0h24"/></svg>"""))
    }

    @Test
    fun `写死单色的剪影仍判剪影`() {
        assertTrue(isSilhouetteSvg("""<path d="M0 0h24" fill="#000"/>"""))
        assertTrue(isSilhouetteSvg("""<path d="M0 0h24" fill="black"/>"""))
        assertTrue(isSilhouetteSvg("""<path d="M0 0h24" fill="#FFFFFF"/>"""))
        // `#000` 与 `black` 是同一个黑，不得算成两种颜色
        assertTrue(isSilhouetteSvg("""<path fill="#000"/><path fill="black"/>"""))
    }

    @Test
    fun `写死品牌色的单色稿不得判剪影`() {
        // provider/ai21.svg：无 -color 后缀但写死了品牌粉——着色会把品牌色抹掉
        assertFalse(isSilhouetteSvg("""<path d="M0 0h24" fill="#F0529C"/>"""))
        // 认不出的颜色名一律按有色相处理（保守）
        assertFalse(isSilhouetteSvg("""<path d="M0 0h24" fill="gold"/>"""))
        assertFalse(isSilhouetteSvg("""<path d="M0 0h24" fill="rgb(0,204,112)"/>"""))
    }

    @Test
    fun `真彩稿不得判剪影`() {
        // provider/deepseek-color.svg
        assertFalse(isSilhouetteSvg("""<path d="M23.748 4.482" fill="#4D6BFE"></path>"""))
        // provider/gemini-color.svg 片段：多色 + 其中一个才是白
        assertFalse(
            isSilhouetteSvg(
                """<path fill="#08B962"/><path fill="#3186FF"/><path fill="#F94543"/><path fill="#FABC12"/>""",
            ),
        )
        // 描边线稿：stroke 拿来判断，一样生效
        assertFalse(isSilhouetteSvg("""<path d="M0 0h24" fill="none" stroke="#4D6BFE"/>"""))
    }

    @Test
    fun `黑白双色画稿按保守判真彩`() {
        assertFalse(isSilhouetteSvg("""<path fill="#000"/><path fill="#fff"/>"""))
    }

    @Test
    fun `opacity 与其它属性不得当颜色`() {
        // fill-opacity / stroke-width 名字后不是 `=`/`:` 紧跟，不该命中
        assertTrue(
            isSilhouetteSvg(
                """<svg fill-opacity="0.5" style="flex:none;line-height:1"><path stroke-width="2" fill="currentColor"/></svg>""",
            ),
        )
        // fill-rule 同理（现存 anthropic.svg 就带 fill-rule="evenodd"）
        assertTrue(isSilhouetteSvg("""<svg fill-rule="evenodd" fill="currentColor"><path d="M0 0h24"/></svg>"""))
        // path 级透明度（如 provider/fishaudio.svg 的倒影层 opacity=".35"）仍属单色剪影
        assertTrue(
            isSilhouetteSvg(
                """<svg fill="currentColor" fill-rule="evenodd" viewBox="0 0 24 24"><path d="M0 0h24" opacity=".35"/><path d="M0 0h24"/></svg>""",
            ),
        )
    }

    @Test
    fun `渐变与 none、transparent 不影响判定`() {
        // 渐变本身跳过，颜色看 stop-color：全 currentColor → 剪影
        assertTrue(
            isSilhouetteSvg(
                """<linearGradient id="g"><stop stop-color="currentColor"/></linearGradient><path fill="url(#g)"/>""",
            ),
        )
        // 渐变里写死品牌色 → 真彩
        assertFalse(
            isSilhouetteSvg(
                """<linearGradient id="g"><stop stop-color="#4D6BFE"/></linearGradient><path fill="url(#g)"/>""",
            ),
        )
        assertTrue(isSilhouetteSvg("""<path fill="none" stroke="transparent"/>"""))
    }
}