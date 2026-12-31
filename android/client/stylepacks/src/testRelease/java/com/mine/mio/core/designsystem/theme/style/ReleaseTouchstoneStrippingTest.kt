package com.mine.mio.core.designsystem.theme.style

import com.mine.mio.core.color.AndroidColorCatalogFacade
import com.mine.mio.core.color.AndroidColorSource
import com.mine.mio.core.designsystem.theme.style.packs.MioBuiltInStylePacks
import com.mine.mio.core.designsystem.theme.style.packs.debug.ReleaseDevStylePackController
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * T-A13(stylepacks)：真 Release 运行态 0 字节物理剥离验证（仅编译于 `testRelease`，纯 JUnit 4，零 Compose/Robolectric 依赖）。
 */
class ReleaseTouchstoneStrippingTest {

    @Before
    fun setUp() {
        StyleSystemBootstrap.resetForTest()
        StyleSystemBootstrap.initialize(
            colorSource = AndroidColorSource,
            colorCatalog = AndroidColorCatalogFacade,
            devController = MioBuiltInStylePacks.devController(),
            primaryPackId = MioBuiltInStylePacks.PRIMARY_PACK_ID,
            builtInPacks = MioBuiltInStylePacks.builtIn,
        )
    }

    @After
    fun tearDown() {
        StyleSystemBootstrap.resetForTest()
    }

    @Test
    fun tA13_releaseStubIsDisabledAndTouchstoneClassesAreAbsentFromClasspath() {
        val controller = StyleSystemBootstrap.devController
        assertFalse("ReleaseDevStylePackController.isAvailable must be false", ReleaseDevStylePackController.isAvailable)
        assertFalse("StyleSystemBootstrap.devController.isAvailable must be false", controller.isAvailable)
        assertTrue("Release touchstoneIds must be empty", ReleaseDevStylePackController.touchstoneIds.isEmpty())

        ReleaseDevStylePackController.setEnabled(true)
        assertFalse("Calling setEnabled(true) in Release must remain false", ReleaseDevStylePackController.enabled.value)
        controller.setEnabled(true)
        assertFalse("Calling devController.setEnabled(true) in Release must remain false", controller.enabled.value)

        assertEquals(MioBuiltInStylePacks.PRIMARY_PACK_ID, StylePackRegistry.resolve("dev_brutalist").id)
        assertEquals(MioBuiltInStylePacks.PRIMARY_PACK_ID, StylePackRegistry.resolve("dev_eink").id)

        val builtInIds = StylePackRegistry.builtIn.map { it.id }
        assertEquals(builtInIds, StylePackRegistry.allVisible(includeDebug = true).map { it.id })
        assertEquals(builtInIds, StylePackRegistry.allVisible(includeDebug = false).map { it.id })

        assertThrows(ClassNotFoundException::class.java) {
            Class.forName("com.mine.mio.core.designsystem.theme.style.packs.debug.DevBrutalistPackKt")
        }
        assertThrows(ClassNotFoundException::class.java) {
            Class.forName("com.mine.mio.core.designsystem.theme.style.packs.debug.DevEinkPackKt")
        }
        assertThrows(ClassNotFoundException::class.java) {
            Class.forName("com.mine.mio.core.designsystem.theme.style.packs.debug.DebugStylePackController")
        }
        assertThrows(ClassNotFoundException::class.java) {
            Class.forName("com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistIconPack")
        }
        assertThrows(ClassNotFoundException::class.java) {
            Class.forName("com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistCompositeRenderer")
        }
        assertThrows(ClassNotFoundException::class.java) {
            Class.forName("com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkIconPack")
        }
        assertThrows(ClassNotFoundException::class.java) {
            Class.forName("com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkCompositeRenderer")
        }
    }
}
