package com.mine.mio.core.designsystem.theme.style

import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * T-A13（designsystem 部分）Release 变体 IDE 预览夹具物理 0 字节剥离实证（仅编译于 `testRelease`）。
 */
class ReleasePreviewFixtureStrippingTest {

    @Test
    fun tA13_releasePreviewFixtureIsStrippedAndStubAlwaysThrows() {
        assertThrows(ClassNotFoundException::class.java) {
            Class.forName("com.mine.mio.core.designsystem.theme.style.DebugIdePreviewFixtureImpl")
        }
        assertThrows(IllegalStateException::class.java) {
            IdePreviewStyleFixture.resolveBaseColorInput(isDark = false, inspectionMode = true)
        }
        assertThrows(IllegalStateException::class.java) {
            IdePreviewStyleFixture.previewStylePack(inspectionMode = true)
        }
    }
}
