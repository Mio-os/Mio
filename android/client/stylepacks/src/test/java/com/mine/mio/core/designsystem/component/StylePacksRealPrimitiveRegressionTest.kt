package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StylePacksTestBootstrapRule
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPack
import com.mine.mio.core.designsystem.theme.style.packs.m3e.M3ePack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoot
import com.mine.mio.core.model.HostDirectoryRoots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 真实生产风格包（`MioOriginalPack` / `M3ePack` / `LiquidGlassPack`）基础原语交互与视觉语义回归测试：
 * 覆盖从 `:client:designsystem` 迁出的 4 项真实渲染行为断言（避免 L2A 假渲染器自测）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class StylePacksRealPrimitiveRegressionTest {

    private val bootstrap = StylePacksTestBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Test
    fun filledIconButtonSeparatesEnabledAndActiveContentColorSemanticsAcrossRealPacks() {
        val packs = listOf(MioOriginalPack, M3ePack, LiquidGlassPack)
        var activePack by mutableStateOf<StylePack>(packs.first())
        var disabledTextColor: Color? = null
        var onPrimaryColor: Color? = null
        var enabledInactiveContentColor: Color? = null
        var disabledActiveContentColor: Color? = null
        var enabledActiveContentColor: Color? = null

        compose.setContent {
            MioTheme(styleKit = activePack, allowGlass = false) {
                disabledTextColor = MaterialTheme.textColors.disabled
                onPrimaryColor = MaterialTheme.styleColors.colorScheme.onPrimary
                MioFilledIconButton(onClick = {}, enabled = true, active = false) {
                    enabledInactiveContentColor = LocalContentColor.current
                }
                MioFilledIconButton(onClick = {}, enabled = false, active = true) {
                    disabledActiveContentColor = LocalContentColor.current
                }
                MioFilledIconButton(onClick = {}, enabled = true, active = true) {
                    enabledActiveContentColor = LocalContentColor.current
                }
            }
        }

        for (pack in packs) {
            compose.runOnIdle { activePack = pack }
            compose.waitForIdle()

            val resolvedDisabledText = requireNotNull(disabledTextColor)
            val resolvedOnPrimary = requireNotNull(onPrimaryColor)
            val resolvedEnabledInactive = requireNotNull(enabledInactiveContentColor)
            val resolvedDisabledActive = requireNotNull(disabledActiveContentColor)
            val resolvedEnabledActive = requireNotNull(enabledActiveContentColor)

            assertNotEquals(
                "[${pack.id}] 可点击未激活态 (enabled=true, active=false) 内容色不得等于禁用态 textColors.disabled",
                resolvedDisabledText,
                resolvedEnabledInactive,
            )
            assertNotEquals(
                "[${pack.id}] 禁用态 (enabled=false, active=true) 内容色不得保持全亮激活态 colorScheme.onPrimary",
                resolvedOnPrimary,
                resolvedDisabledActive,
            )
            assertNotEquals(
                "[${pack.id}] 激活可用态与禁用态内容色必须明确区分",
                resolvedEnabledActive,
                resolvedDisabledActive,
            )
        }
    }

    @Test
    fun mioDropdownMenuRendersOverlaySurfaceAndHandlesItemClicksOnRealPacks() {
        val packs = listOf(MioOriginalPack, M3ePack)
        var activePack by mutableStateOf<StylePack>(packs.first())
        var foreground by mutableStateOf(false)
        var enabledClicks = 0
        var disabledClicks = 0

        compose.setContent {
            CompositionLocalProvider(LocalNavForeground provides foreground) {
                MioTheme(styleKit = activePack) {
                    AppPopover(expanded = true, onDismiss = {}) {
                        Box(Modifier.size(24.dp))
                        MioDropdownMenu(
                            expanded = true,
                            onDismissRequest = {},
                            modifier = Modifier.testTag("real_dropdown_surface").width(200.dp),
                        ) {
                            MioDropdownMenuItem(
                                text = { Text("可用菜单项_${activePack.id}") },
                                onClick = { enabledClicks += 1 },
                            )
                            MioDropdownMenuItem(
                                text = { Text("禁用菜单项_${activePack.id}") },
                                enabled = false,
                                onClick = { disabledClicks += 1 },
                            )
                        }
                    }
                }
            }
        }

        for ((index, pack) in packs.withIndex()) {
            compose.runOnIdle {
                activePack = pack
                foreground = false
            }
            compose.waitForIdle()
            assertTrue(
                "[${pack.id}] LocalNavForeground=false 时下拉菜单不得挂载",
                compose.onAllNodesWithText("可用菜单项_${pack.id}").fetchSemanticsNodes().isEmpty(),
            )

            compose.runOnIdle { foreground = true }
            compose.waitForIdle()
            compose.onNodeWithText("可用菜单项_${pack.id}").assertIsDisplayed()
            compose.onNodeWithText("禁用菜单项_${pack.id}").assertIsDisplayed()
            val surfaceBounds = compose.onNodeWithTag("real_dropdown_surface").getUnclippedBoundsInRoot()
            assertTrue(
                "[${pack.id}] 下拉菜单表面必须正常测量 (w=${surfaceBounds.width}, h=${surfaceBounds.height})",
                surfaceBounds.width >= 180.dp && surfaceBounds.height > 40.dp,
            )

            compose.onNodeWithText("可用菜单项_${pack.id}").performClick()
            compose.onNodeWithText("禁用菜单项_${pack.id}").performClick()
            compose.waitForIdle()

            assertEquals("[${pack.id}] 可用菜单项点击应生效", index + 1, enabledClicks)
            assertEquals("[${pack.id}] 禁用菜单项点击应被拦截", 0, disabledClicks)
        }
    }

    @Test
    fun swipeDeleteCardSupportsSingleAndDualSecondaryActionOnRealPacks() {
        val packs = listOf(MioOriginalPack, M3ePack)
        var activePack by mutableStateOf<StylePack>(packs.first())
        var singleDeleteClicks = 0
        var dualDeleteClicks = 0
        var unmountClicks = 0

        compose.setContent {
            CompositionLocalProvider(LocalReducedMotion provides true) {
                MioTheme(styleKit = activePack) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SwipeDeleteCard(
                            onDelete = { singleDeleteClicks += 1 },
                            deleteContentDescription = "单动作删除",
                            modifier = Modifier.fillMaxWidth().testTag("real_single_swipe"),
                        ) {
                            Box(modifier = Modifier.fillMaxWidth().height(64.dp)) {
                                Text("单动作条目_${activePack.id}")
                            }
                        }
                        SwipeDeleteCard(
                            onDelete = { dualDeleteClicks += 1 },
                            secondaryAction = SwipeCardAction(
                                iconKey = MioIconKey.Collapse,
                                contentDescription = "取消挂载条目",
                                onClick = { unmountClicks += 1 },
                            ),
                            deleteContentDescription = "双动作删除",
                            modifier = Modifier.fillMaxWidth().testTag("real_dual_swipe"),
                        ) {
                            Box(modifier = Modifier.fillMaxWidth().height(64.dp)) {
                                Text("双动作条目_${activePack.id}")
                            }
                        }
                    }
                }
            }
        }

        for ((index, pack) in packs.withIndex()) {
            compose.runOnIdle { activePack = pack }
            compose.waitForIdle()

            compose.onNodeWithText("单动作条目_${pack.id}").assertIsDisplayed()
            compose.onNodeWithText("双动作条目_${pack.id}").assertIsDisplayed()
            assertEquals(1, compose.onAllNodesWithContentDescription("取消挂载条目").fetchSemanticsNodes().size)

            compose.onNodeWithTag("real_dual_swipe").performTouchInput { swipeLeft() }
            compose.waitForIdle()
            compose.onNodeWithContentDescription("取消挂载条目").performClick()
            compose.waitForIdle()
            assertEquals("[${pack.id}] 次级动作应触发", index + 1, unmountClicks)
            assertEquals("[${pack.id}] 点击次级动作不应触发删除", index, dualDeleteClicks)

            compose.onNodeWithTag("real_dual_swipe").performTouchInput { swipeLeft() }
            compose.waitForIdle()
            compose.onNodeWithContentDescription("双动作删除").performClick()
            compose.waitForIdle()
            assertEquals("[${pack.id}] 双动作删除应触发", index + 1, dualDeleteClicks)

            compose.onNodeWithTag("real_single_swipe").performTouchInput { swipeLeft() }
            compose.waitForIdle()
            compose.onNodeWithContentDescription("单动作删除").performClick()
            compose.waitForIdle()
            assertEquals("[${pack.id}] 单动作删除应触发", index + 1, singleDeleteClicks)
        }
    }

    @Test
    fun mioBadgeBannerAndRemotePermissionBannerWrapMultiLineWithoutTruncationOnRealPacks() {
        val packs = listOf(MioOriginalPack, M3ePack)
        var activePack by mutableStateOf<StylePack>(packs.first())
        val multiLineBanner = "横幅告警第一行：工作区外部目录访问受限。\n横幅告警第二行：请在宿主机授权后重新尝试加载。"
        val multiLineHint = "远端宿主机未授予完整存储权限。\n请在远端桌面端设置中开启目录访问后重试。"

        compose.setContent {
            MioTheme(styleKit = activePack) {
                Column(modifier = Modifier.width(340.dp)) {
                    MioBadge(
                        text = multiLineBanner,
                        banner = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    HostDirectoryBrowserPanel(
                        title = "远端工作目录",
                        loaded = true,
                        loading = false,
                        creating = false,
                        roots = HostDirectoryRoots(
                            osName = "Linux",
                            defaultPath = "/srv",
                            roots = listOf(HostDirectoryRoot("r1", "srv", "/srv", isDefault = true)),
                            hostAccessGranted = false,
                            permissionHint = multiLineHint,
                        ),
                        listing = HostDirectoryListing(
                            currentPath = "/srv",
                            entries = emptyList(),
                        ),
                        errorText = null,
                        onBrowse = {},
                        onRefresh = {},
                        onCreateDirectory = { _, _ -> },
                        isRemoteHost = true,
                    )
                }
            }
        }

        for (pack in packs) {
            compose.runOnIdle { activePack = pack }
            compose.waitForIdle()

            for ((label, expectedText) in listOf("MioBadge(banner=true)" to multiLineBanner, "RemotePermissionBanner" to multiLineHint)) {
                val node = compose.onNodeWithText(expectedText)
                node.assertIsDisplayed()
                val layoutResults = mutableListOf<TextLayoutResult>()
                node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
                    .action?.invoke(layoutResults)
                assertTrue("[${pack.id}] $label 必须返回 TextLayoutResult", layoutResults.isNotEmpty())
                val layout = layoutResults.first()
                assertTrue(
                    "[${pack.id}] $label 必须多行换行展示 (lineCount=${layout.lineCount})",
                    layout.lineCount > 1,
                )
                assertTrue(
                    "[${pack.id}] $label 不得产生视觉截断溢出",
                    !layout.hasVisualOverflow,
                )
            }
            assertTrue(
                "[${pack.id}] 远端宿主机权限横幅无 onGrant 时不得显示授权按钮",
                compose.onAllNodesWithText("去授权").fetchSemanticsNodes().isEmpty(),
            )
        }
    }
}
