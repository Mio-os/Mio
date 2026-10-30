package com.mine.minechat.feature.chat.message

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * [CollapseSlack] 契约单测（纯 JVM，零 Android 依赖）。
 *
 * 口径来源：2026-10-29 用户令「思考框闭合期间顶边一格都不许动，只能从底部向上闭合」——
 * 实现方式是给末条气泡一个**高度下限**（闭合前多高，闭合期间仍报多高），
 * 使内容总高不缩 ⇒ LazyList 无从夹回 ⇒ 框顶与上文历史零位移。
 */
class CollapseSlackTest {

    /** 未起手 ⇒ 无下限（常态：布局按内容自然高度，钉底/落底一切照旧）。 */
    @Test
    fun `未起手时无高度下限`() {
        val s = CollapseSlack()
        s.onBubbleHeight(800f)
        assertEquals(0f, s.floorPx, 0f)
    }

    /** 无实测高度就起手 = 静默不设限（首帧/弹窗内），不得写入垃圾下限。 */
    @Test
    fun `无实测高度时起手是空转`() {
        val s = CollapseSlack()
        s.arm()
        assertEquals(0f, s.floorPx, 0f)
    }

    /**
     * 核心：闭合那拍起手 ⇒ 下限定格为**闭合前**的高度。
     * 之后气泡内容再怎么变矮，报告高度都不低于 800 ⇒ 总高不变 ⇒ 顶边不动。
     */
    @Test
    fun `起手把下限定格为闭合前高度`() {
        val s = CollapseSlack()
        s.onBubbleHeight(800f)
        s.arm()
        assertEquals(800f, s.floorPx, 0f)

        // 后续实测（闭合变矮）只用于取样，不改下限——下限就是「闭合前多高」
        s.onBubbleHeight(500f)
        assertEquals(800f, s.floorPx, 0f)
    }

    /** 正文长回来：下限保持不动，直至内容自身高过它（此后 max 自然取内容高，下限失效）。 */
    @Test
    fun `正文长回时下限保持而由 max 自然失效`() {
        val s = CollapseSlack()
        s.onBubbleHeight(800f)
        s.arm()

        listOf(560f, 640f, 750f).forEach { h ->
            s.onBubbleHeight(h)
            assertEquals(800f, s.floorPx, 0f)
            // 屏上实际高度 = max(内容, 下限)——内容未过线时恒为下限 = 总高守恒
            assertEquals(800f, maxOf(h, s.floorPx), 0f)
        }

        // 长过上限后，max 取内容高（下限在物理上已无作用，无需清零）
        assertEquals(900f, maxOf(900f, s.floorPx), 0f)
    }

    /** 气泡换代（新消息 / 换会话）⇒ 硬复位，旧下限绝不串到新气泡。 */
    @Test
    fun `换代复位后旧下限不残留`() {
        val s = CollapseSlack()
        s.onBubbleHeight(800f)
        s.arm()
        assertEquals(800f, s.floorPx, 0f)

        s.reset()
        assertEquals(0f, s.floorPx, 0f)

        // 复位后新气泡的高度变化不得凭空产生下限
        s.onBubbleHeight(700f)
        assertEquals(0f, s.floorPx, 0f)
    }

    /** 同一条消息内二次闭合：以**最新**实测高为新下限，不沿用上一轮。 */
    @Test
    fun `二次起手以最新高度为新下限`() {
        val s = CollapseSlack()
        s.onBubbleHeight(800f)
        s.arm()
        assertEquals(800f, s.floorPx, 0f)

        s.onBubbleHeight(1000f)
        s.arm()
        assertEquals(1000f, s.floorPx, 0f)
    }
}
