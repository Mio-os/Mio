package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.DesignSystemFakeBootstrapRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AnchoredAppPopoverTest {

    private val bootstrap = DesignSystemFakeBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Test
    fun `锚点 AppPopover 关闭态零挂载，展开态绑定父锚点完整尺寸而非 0x0，退后台自动收口`() {
        var expanded by mutableStateOf(false)
        var foreground by mutableStateOf(true)
        var dismissCount = 0

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalDensity provides Density(1f),
                    LocalNavForeground provides foreground,
                ) {
                    Box(modifier = Modifier.size(200.dp, 40.dp).testTag("anchor_box")) {
                        Text("1req · 42.0tok/s")
                        AppPopover(
                            expanded = expanded,
                            onDismiss = {
                                dismissCount += 1
                                expanded = false
                            },
                            alignment = Alignment.BottomEnd,
                            offset = IntOffset(0, -48),
                            modifier = Modifier.testTag("anchored_popover_host"),
                            interceptOutsideTouch = false,
                        ) {
                            Text("模型用时", modifier = Modifier.testTag("anchored_popover_content"))
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        // 关闭态：零 Box / 零 Popup 内容挂载
        assertTrue(
            "expanded=false 时不应挂载 anchored_popover_host",
            compose.onAllNodesWithTag("anchored_popover_host", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "expanded=false 时不应挂载 anchored_popover_content",
            compose.onAllNodesWithTag("anchored_popover_content", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        )

        // 展开态：Popup 父 Box 必须匹配完整锚点尺寸 200x40（绝非 0x0），且内容成功挂载
        compose.runOnIdle { expanded = true }
        compose.waitForIdle()

        val anchorBounds = compose.onNodeWithTag("anchor_box", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val hostBounds = compose.onNodeWithTag("anchored_popover_host", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertEquals("锚点宽应为 200px", 200f, anchorBounds.width, 0.5f)
        assertEquals("锚点高应为 40px", 40f, anchorBounds.height, 0.5f)
        assertEquals("Popup 父 Box 宽度必须匹配父锚点而非 0", anchorBounds.width, hostBounds.width, 0.5f)
        assertEquals("Popup 父 Box 高度必须匹配父锚点而非 0", anchorBounds.height, hostBounds.height, 0.5f)
        assertTrue(
            "expanded=true 时应挂载浮窗内容",
            compose.onAllNodesWithTag("anchored_popover_content", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(),
        )

        // 退后台：自动触发 onDismiss 并立刻卸载
        compose.runOnIdle { foreground = false }
        compose.waitForIdle()
        assertEquals(1, dismissCount)
        assertTrue(
            "退后台后 anchored_popover_host 必须立刻卸载",
            compose.onAllNodesWithTag("anchored_popover_host", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        )
    }
}
