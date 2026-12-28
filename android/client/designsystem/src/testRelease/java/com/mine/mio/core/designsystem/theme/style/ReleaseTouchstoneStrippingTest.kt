package com.mine.mio.core.designsystem.theme.style

import com.mine.mio.core.designsystem.theme.style.packs.debug.DebugStylePackRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T16 真 Release 运行态 0 字节物理剥离验证（仅编译于 `testRelease`，纯 JUnit 4，零 Compose/Robolectric 依赖）。
 */
class ReleaseTouchstoneStrippingTest {

    @Test
    fun releaseStubIsDisabledAndTouchstoneClassesAreAbsentFromClasspath() {
        assertFalse("Release DebugStylePackRegistry.isAvailable must be false", DebugStylePackRegistry.isAvailable)
        assertTrue("Release touchstoneIds must be empty", DebugStylePackRegistry.touchstoneIds.isEmpty())

        DebugStylePackRegistry.setEnabled(true)
        assertFalse("Calling setEnabled(true) in Release must remain false", DebugStylePackRegistry.enabled.value)

        assertEquals(StylePackRegistry.ID_FLOATING, StylePackRegistry.resolve("dev_brutalist").id)
        assertEquals(StylePackRegistry.ID_FLOATING, StylePackRegistry.resolve("dev_eink").id)

        val builtInIds = StylePackRegistry.builtIn.map { it.id }
        assertEquals(builtInIds, StylePackRegistry.allVisible(includeDebug = true).map { it.id })
        assertEquals(builtInIds, StylePackRegistry.allVisible(includeDebug = false).map { it.id })

        assertThrows(ClassNotFoundException::class.java) {
            Class.forName("com.mine.mio.core.designsystem.theme.style.packs.debug.DevBrutalistPackKt")
        }
        assertThrows(ClassNotFoundException::class.java) {
            Class.forName("com.mine.mio.core.designsystem.theme.style.packs.debug.DevEinkPackKt")
        }
    }
}
