package com.mine.minechat.core.designsystem.component

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 翻页器 ⇄ 页签「同步闸」契约（纯逻辑，无 Compose）：2026-10-27 用户报「快速连点卡手」的病根就在这几条判定上。
 *
 * 值得钉的原因：这三条语义只有「谁有权回写页签」一句话，写错**不会崩、只会手感变怪**
 * （药丸反向弹、页面被拽回），人眼极难定位；而它恰好是纯布尔逻辑，用表钉死最省事。
 */
class SwipeTabSyncTest {

    @Test
    fun `程序化翻页的落定不回写（用户点的意图不被反转）`() {
        val sync = SwipeTabSync()
        // 药丸点击：作废悬挂标记，随后 Pager 的过路落定不产生任何回写
        sync.invalidate()
        assertFalse(sync.consume(), "点击后的落定必须静默")
    }

    @Test
    fun `手势落定回写一次且只一次`() {
        val sync = SwipeTabSync()
        sync.onDragEnd()
        assertTrue(sync.consume(), "拖拽结束后的落定必须回写")
        assertFalse(sync.consume(), "同一次落定不得消费第二遍")
    }

    @Test
    fun `点击作废此前悬挂的手势标记`() {
        val sync = SwipeTabSync()
        // 拖拽结束，但落定动作被紧随其后的药丸点击打断（旧实现即在此把过路落定当用户意图）
        sync.onDragEnd()
        sync.invalidate()
        assertFalse(sync.consume(), "被点击作废的手势不得再回写")
    }

    @Test
    fun `作废之后的新手势照常回写`() {
        val sync = SwipeTabSync()
        sync.onDragEnd()
        sync.invalidate()
        // 点击之后用户又拖了一次：这一手是新的意图，必须照常回写
        sync.onDragEnd()
        assertTrue(sync.consume())
        assertFalse(sync.consume())
    }

    @Test
    fun `连击多次点击全程零回写`() {
        val sync = SwipeTabSync()
        repeat(8) {
            sync.invalidate()
            assertFalse(sync.consume(), "第 ${it + 1} 击都不许回写")
        }
    }
}
