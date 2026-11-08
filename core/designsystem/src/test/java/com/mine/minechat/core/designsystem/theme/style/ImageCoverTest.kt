package com.mine.minechat.core.designsystem.theme.style

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// 图片覆盖铺法数学（Crop）：等比 max 缩放居中裁切，纯函数单测
class ImageCoverTest {

    @Test
    fun `宽图 - 高度撑满水平居中裁切`() {
        val (offset, dst) = coverPlacement(Size(100f, 40f), Size(200f, 40f))
        assertEquals(Offset(-50f, 0f), offset)
        assertEquals(Size(200f, 40f), dst)
    }

    @Test
    fun `高图 - 宽度撑满垂直居中裁切`() {
        val (offset, dst) = coverPlacement(Size(100f, 40f), Size(50f, 100f))
        assertEquals(Offset(0f, -80f), offset)
        assertEquals(Size(100f, 200f), dst)
    }

    @Test
    fun `等比图 - 原位铺满零偏移`() {
        val (offset, dst) = coverPlacement(Size(100f, 40f), Size(50f, 20f))
        assertEquals(Offset(0f, 0f), offset)
        assertEquals(Size(100f, 40f), dst)
    }
}
