package com.mine.mio.core.designsystem.component

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.DesignSystemFakeBootstrapRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Step 0-B (G02/G03 / T21/T22)：AppPopover 前台离场收口、SegmentTabRow 页签语义、CardGroup 折叠语义。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Step0PublicPrimitivesTest {

    private val bootstrap = DesignSystemFakeBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Test
    fun `AppPopover 展开时页面切离前台会自动回调 onDismiss 一次`() {
        var foreground by mutableStateOf(true)
        var expanded by mutableStateOf(true)
        var dismissCount = 0

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalNavForeground provides foreground) {
                    AppPopover(
                        expanded = expanded,
                        onDismiss = {
                            dismissCount += 1
                            expanded = false
                        },
                    ) {
                        Text("锚点")
                    }
                }
            }
        }
        compose.waitForIdle()
        assertEquals(0, dismissCount)

        compose.runOnIdle { foreground = false }
        compose.waitForIdle()
        assertEquals("切离前台应只收口一次", 1, dismissCount)
        assertTrue(!expanded)
    }

    @Test
    fun `SegmentTabRow 暴露 selectableGroup 与 Role_Tab 和选中态`() {
        var selected by mutableIntStateOf(1)
        compose.setContent {
            MioTheme {
                SegmentTabRow(
                    tabs = listOf("内容", "关键字", "激活"),
                    selected = selected,
                    onSelect = { selected = it },
                )
            }
        }
        compose.waitForIdle()

        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup)).assertExists()
        compose.onNodeWithText("内容")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .assertIsNotSelected()
        compose.onNodeWithText("关键字")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .assertIsSelected()
    }

    @Test
    fun `CardGroupExpandableListItem 暴露展开收起状态描述与无障碍动作`() {
        var expanded by mutableStateOf(false)
        compose.setContent {
            MioTheme {
                CardGroup {
                    expandableItem(
                        expanded = expanded,
                        onExpandedChange = { expanded = it },
                        headlineContent = { Text("高级设置") },
                        expandedContent = { Text("内部选项") },
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("高级设置")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "已收起"))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Expand))

        compose.runOnIdle { expanded = true }
        compose.waitForIdle()

        compose.onNodeWithText("高级设置")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "已展开"))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Collapse))
    }
}
