package com.mine.mio.core.designsystem.theme.style

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.styleColors
import org.junit.After
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * T-A14 Debug 变体 IDE 预览夹具边界测试（先红后绿）：
 * - `LocalInspectionMode == true` 时允许使用 Debug 预览夹具渲染 `MioTheme` / `ProvideMioStyleHost`；
 * - `LocalInspectionMode == false` 时即使在 Debug 变体也必须严格 Fail-Fast 抛 `IllegalStateException`。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class IdePreviewFixtureBoundaryTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
        StyleSystemBootstrap.resetForTest()
    }

    @After
    fun tearDown() {
        StyleSystemBootstrap.resetForTest()
    }

    @Test
    fun tA14_inspectionModeTrueRendersMioThemeAndHostWithDebugPreviewFixture() {
        var capturedPackId: String? = null
        var capturedPrimaryColor = Color.Unspecified
        var capturedEngineMatchesPack = false

        compose.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                MioTheme {
                    capturedPackId = LocalMioStyleKit.current.id
                    capturedPrimaryColor = MaterialTheme.styleColors.colorScheme.primary
                    capturedEngineMatchesPack = LocalSurfaceEngine.current.stylePack.id == capturedPackId
                    Text("IDE Preview MioTheme OK")
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("IDE Preview MioTheme OK").assertIsDisplayed()
        assertNotNull(capturedPackId)
        assertNotEquals(Color.Unspecified, capturedPrimaryColor)
        assertTrue(capturedEngineMatchesPack)
    }

    @Test
    fun tA14_inspectionModeTrueRendersProvideMioStyleHostWithDebugPreviewFixture() {
        compose.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                ProvideMioStyleHost {
                    Text("IDE Preview Host OK")
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("IDE Preview Host OK").assertIsDisplayed()
    }

    @Test
    fun tA14_inspectionModeFalseMioThemeStrictlyThrowsWithoutBootstrapInDebugBuild() {
        val ex = assertThrows(IllegalStateException::class.java) {
            compose.setContent {
                CompositionLocalProvider(LocalInspectionMode provides false) {
                    MioTheme {
                        Text("Should never render")
                    }
                }
            }
            compose.waitForIdle()
        }
        val msg = ex.message.orEmpty()
        assertTrue(
            "Expected uninitialized bootstrap/registry message (never Compose setContent error), got: $msg",
            !msg.contains("has already set content", ignoreCase = true) &&
                (msg.contains("StyleSystemBootstrap", ignoreCase = true) ||
                    msg.contains("StylePackRegistry", ignoreCase = true) ||
                    msg.contains("initialize", ignoreCase = true)),
        )
    }

    @Test
    fun tA14_inspectionModeFalseProvideMioStyleHostStrictlyThrowsWithoutBootstrapInDebugBuild() {
        val ex = assertThrows(IllegalStateException::class.java) {
            compose.setContent {
                CompositionLocalProvider(LocalInspectionMode provides false) {
                    ProvideMioStyleHost {
                        Text("Should never render")
                    }
                }
            }
            compose.waitForIdle()
        }
        val msg = ex.message.orEmpty()
        assertTrue(
            "Expected uninitialized bootstrap/registry message (never Compose setContent error), got: $msg",
            !msg.contains("has already set content", ignoreCase = true) &&
                (msg.contains("StyleSystemBootstrap", ignoreCase = true) ||
                    msg.contains("StylePackRegistry", ignoreCase = true) ||
                    msg.contains("initialize", ignoreCase = true)),
        )
    }
}
