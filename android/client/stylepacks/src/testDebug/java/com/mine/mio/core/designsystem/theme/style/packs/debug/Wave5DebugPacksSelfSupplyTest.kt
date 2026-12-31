package com.mine.mio.core.designsystem.theme.style.packs.debug

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.mine.mio.core.color.PresetThemes
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.component.AppSnackbarHost
import com.mine.mio.core.designsystem.component.AppSnackbarState
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.BrandIconType
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.CardGroupSkeleton
import com.mine.mio.core.designsystem.component.ConfirmDialog
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.LOADABLE_SKELETON_TAG
import com.mine.mio.core.designsystem.component.MioBadge
import com.mine.mio.core.designsystem.component.MioCheckbox
import com.mine.mio.core.designsystem.component.MioRadioButton
import com.mine.mio.core.designsystem.component.SegmentTabRow
import com.mine.mio.core.designsystem.component.TextInputDialog
import com.mine.mio.core.designsystem.component.providerBrandIconSpec
import com.mine.mio.core.designsystem.component.settingsEntryItem
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioChatStageRenderer
import com.mine.mio.core.designsystem.theme.style.MioCompositeRenderer
import com.mine.mio.core.designsystem.theme.style.MioControlRenderer
import com.mine.mio.core.designsystem.theme.style.MioPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StylePacksTestBootstrapRule
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistCompositeRenderer
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistIconPack
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.devBrutalistFieldColors
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.devBrutalistReadOnlyFieldColors
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkCompositeRenderer
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkIconPack
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.devEinkFieldColors
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.devEinkReadOnlyFieldColors
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.ThemeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Wave 5 Android Debug 双试金石包（`DevBrutalistPack` + `DevEinkPack`）100% 独立原生自供验证（T1、T2、T5）：
 * 严格隔离在 `src/testDebug/`，确保 Release 类路径 0 字节污染（S7b）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h1400dp-xhdpi")
class Wave5DebugPacksSelfSupplyTest {

    private val bootstrap = StylePacksTestBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Test
    fun t1_bothDebugPacksWireDirectNativeFiveSocketsWithZeroFallbackAndZeroCrossSharing() {
        assertSame(DevBrutalistIconPack, DevBrutalistPack.iconPack)
        assertSame(DevBrutalistControlRenderer, DevBrutalistPack.controlRenderer)
        assertSame(DevBrutalistCompositeRenderer, DevBrutalistPack.compositeRenderer)
        assertSame(DevBrutalistPageChromeRenderer, DevBrutalistPack.chromeRenderer)
        assertSame(DevBrutalistChatStageRenderer, DevBrutalistPack.chatStageRenderer)

        assertSame(DevEinkIconPack, DevEinkPack.iconPack)
        assertSame(DevEinkControlRenderer, DevEinkPack.controlRenderer)
        assertSame(DevEinkCompositeRenderer, DevEinkPack.compositeRenderer)
        assertSame(DevEinkPageChromeRenderer, DevEinkPack.chromeRenderer)
        assertSame(DevEinkChatStageRenderer, DevEinkPack.chatStageRenderer)

        val retiredL2aClasses = listOf(
            "com.mine.mio.core.designsystem.theme.Dimens",
            "com.mine.mio.core.designsystem.icon.AppIcons",
            "com.mine.mio.core.designsystem.icon.DefaultMioIconPack",
            "com.mine.mio.core.designsystem.icon.DelegatingMioIconPack",
            "com.mine.mio.core.designsystem.theme.style.DefaultControlRenderer",
            "com.mine.mio.core.designsystem.theme.style.MaterialControlRenderer",
            "com.mine.mio.core.designsystem.theme.style.DefaultCompositeRenderer",
            "com.mine.mio.core.designsystem.theme.style.ClassicPageChromeRenderer",
            "com.mine.mio.core.designsystem.theme.style.FloatingPageChromeRenderer",
            "com.mine.mio.core.designsystem.theme.style.DelegatingPageChromeRenderer",
            "com.mine.mio.core.designsystem.theme.style.DefaultChatStageRenderer",
            "com.mine.mio.core.designsystem.theme.style.StandardChatStageRenderer",
            "com.mine.mio.core.designsystem.theme.style.DelegatingChatStageRenderer",
            "com.mine.mio.core.designsystem.theme.style.DefaultControlRendererSocketsKt",
        )
        for (fqcn in retiredL2aClasses) {
            assertThrows("Wave 6 T1: retired L2A class must be deleted: $fqcn", ClassNotFoundException::class.java) {
                Class.forName(fqcn)
            }
        }

        val debugPacks: List<StylePack> = listOf(DevBrutalistPack, DevEinkPack)
        for (pack in debugPacks) {
            assertEquals(Any::class.java, pack.iconPack::class.java.superclass)
            assertEquals(Any::class.java, pack.controlRenderer::class.java.superclass)
            assertEquals(Any::class.java, pack.compositeRenderer::class.java.superclass)
            assertEquals(Any::class.java, pack.chromeRenderer::class.java.superclass)
            assertEquals(Any::class.java, pack.chatStageRenderer::class.java.superclass)

            assertAllInterfaceMethodsDeclared(MioControlRenderer::class.java, pack.controlRenderer::class.java, 37)
            assertAllInterfaceMethodsDeclared(MioCompositeRenderer::class.java, pack.compositeRenderer::class.java, 26)
            assertAllInterfaceMethodsDeclared(MioPageChromeRenderer::class.java, pack.chromeRenderer::class.java, 8)
            assertAllInterfaceMethodsDeclared(MioChatStageRenderer::class.java, pack.chatStageRenderer::class.java, 6)
        }

        // Strict cross-isolation between Brutalist and E-Ink
        assertTrue(DevBrutalistPack.iconPack !== DevEinkPack.iconPack)
        assertTrue(DevBrutalistPack.controlRenderer !== DevEinkPack.controlRenderer)
        assertTrue(DevBrutalistPack.compositeRenderer !== DevEinkPack.compositeRenderer)
        assertTrue(DevBrutalistPack.chromeRenderer !== DevEinkPack.chromeRenderer)
        assertTrue(DevBrutalistPack.chatStageRenderer !== DevEinkPack.chatStageRenderer)
    }

    @Test
    fun t2_debugIconPacksSupply200UniqueVectorsWithZeroSharedPaths() {
        val entries = MioIconKey.entries
        assertEquals(100, entries.size)
        val formerlyAliasedPairs = listOf(
            MioIconKey.ChevronDown to MioIconKey.ChevronRight,
            MioIconKey.Clear to MioIconKey.Close,
            MioIconKey.Visibility to MioIconKey.SettingsRender,
            MioIconKey.VisibilityOff to MioIconKey.Close,
            MioIconKey.Visibility to MioIconKey.VisibilityOff,
            MioIconKey.Warning to MioIconKey.Security,
            MioIconKey.Font to MioIconKey.SettingsRender,
            MioIconKey.Wallpaper to MioIconKey.AttachImage,
        )

        val brutMap = LinkedHashMap<MioIconKey, ImageVector>(entries.size)
        val einkMap = LinkedHashMap<MioIconKey, ImageVector>(entries.size)
        for (key in entries) {
            val bVec = DevBrutalistIconPack.resolve(key)
            val eVec = DevEinkIconPack.resolve(key)
            assertTrue(bVec !== eVec)
            assertSame(bVec, DevBrutalistIconPack.resolve(key))
            assertSame(eVec, DevEinkIconPack.resolve(key))
            assertEquals(24.dp, bVec.defaultWidth)
            assertEquals(24.dp, eVec.defaultWidth)
            val bSig = extractPathSignatures(bVec.root)
            val eSig = extractPathSignatures(eVec.root)
            assertTrue("Brutalist.$key non-empty", bSig.isNotEmpty())
            assertTrue("Eink.$key non-empty", eSig.isNotEmpty())
            assertNotEquals("Brutalist.$key and Eink.$key must not share identical path geometry", bSig, eSig)
            brutMap[key] = bVec
            einkMap[key] = eVec
        }

        for ((a, b) in formerlyAliasedPairs) {
            assertNotEquals(extractPathSignatures(brutMap.getValue(b).root), extractPathSignatures(brutMap.getValue(a).root))
            assertNotEquals(extractPathSignatures(einkMap.getValue(b).root), extractPathSignatures(einkMap.getValue(a).root))
        }
    }

    @Test
    fun t5a_brutalistPackRendersThroughTrueEntrypointsWithExtremeInvariants() {
        DebugStylePackController.setEnabled(true)
        try {
            assertEquals(0.dp, DevBrutalistPack.tokens.shapes.mediumCorner)
            exerciseDebugPack(DevBrutalistId, DevBrutalistIconPack)
        } finally {
            DebugStylePackController.setEnabled(false)
        }
    }

    @Test
    fun t5b_einkPackRendersThroughTrueEntrypointsWithExtremeInvariants() {
        DebugStylePackController.setEnabled(true)
        try {
            assertEquals(MotionParadigm.Instant, DevEinkPack.tokens.motion.paradigm)
            assertEquals(0, DevEinkPack.tokens.motion.colorTransitionMs)
            assertEquals(0.dp, DevEinkPack.tokens.shapes.mediumCorner)
            exerciseDebugPack(DevEinkId, DevEinkIconPack)
        } finally {
            DebugStylePackController.setEnabled(false)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun t3_bothDebugPacksResolveReadOnlyEditorTextFieldAndUnspecifiedEntityIcon() {
        DebugStylePackController.setEnabled(true)
        try {
            val debugPacks = listOf(DevBrutalistPack, DevEinkPack)
            var activePack by mutableStateOf(debugPacks.first())
            var observedReadOnlyBorder: Color? = null
            var observedEditableColors: TextFieldColors? = null
            var observedReadOnlyColors: TextFieldColors? = null
            compose.setContent {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(colorMode = ColorMode.Light, themeId = PresetThemes.first().id),
                    effectSettings = EffectSettings(styleKitId = activePack.id),
                    isDark = false,
                    allowGlass = false,
                ) {
                    observedReadOnlyBorder = LocalSurfaceEngine.current.fieldReadOnlyBorderColor()
                    when (activePack.id) {
                        DevBrutalistId -> {
                            observedEditableColors = devBrutalistFieldColors()
                            observedReadOnlyColors = devBrutalistReadOnlyFieldColors()
                        }
                        DevEinkId -> {
                            observedEditableColors = devEinkFieldColors()
                            observedReadOnlyColors = devEinkReadOnlyFieldColors()
                        }
                    }
                    Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                        EditorTextField(
                            label = "调试对比字段",
                            value = "调试只读对比_${activePack.id}",
                            onValueChange = {},
                            readOnly = false,
                            modifier = Modifier.fillMaxWidth().testTag("t3_debug_ed_field"),
                        )
                        EditorTextField(
                            label = "调试对比字段",
                            value = "调试只读对比_${activePack.id}",
                            onValueChange = {},
                            readOnly = true,
                            modifier = Modifier.fillMaxWidth().testTag("t3_debug_ro_field"),
                        )
                        EntityIcon(
                            name = "Mio",
                            modifier = Modifier.testTag("t3_debug_default_entity_icon"),
                        )
                        EntityIcon(
                            name = "openai",
                            type = BrandIconType.Provider,
                            contentDescription = "t3_debug_brand_inner_${activePack.id}",
                            modifier = Modifier.testTag("t3_debug_brand_entity_icon"),
                        )
                        val providerSpec = providerBrandIconSpec("DeepSeek")
                        EntityIcon(
                            name = providerSpec.name,
                            type = BrandIconType.Provider,
                            style = providerSpec.style,
                            contentDescription = "t3_debug_provider_inner_${activePack.id}",
                            modifier = Modifier.testTag("t3_debug_provider_entity_icon"),
                        )
                    }
                }
            }
            for (pack in debugPacks) {
                compose.runOnIdle { activePack = pack }
                compose.waitForIdle()
                val expectedRoBorder = requireNotNull(observedReadOnlyBorder)
                val edColors = requireNotNull(observedEditableColors)
                val roColors = requireNotNull(observedReadOnlyColors)
                assertEquals("T3 (${pack.id}): readOnly unfocusedIndicatorColor", expectedRoBorder, roColors.unfocusedIndicatorColor)
                assertEquals("T3 (${pack.id}): readOnly focusedIndicatorColor", expectedRoBorder, roColors.focusedIndicatorColor)
                assertEquals("T3 (${pack.id}): readOnly cursorColor must be Transparent", Color.Transparent, roColors.cursorColor)
                assertNotEquals("T3 (${pack.id}): readOnly cursorColor must differ from editable", edColors.cursorColor, roColors.cursorColor)
                assertNotEquals("T3 (${pack.id}): readOnly focusedIndicatorColor must differ from editable", edColors.focusedIndicatorColor, roColors.focusedIndicatorColor)
                assertNotEquals("T3 (${pack.id}): readOnly unfocusedTextColor must differ from editable", edColors.unfocusedTextColor, roColors.unfocusedTextColor)

                val edPixels = compose.onNodeWithTag("t3_debug_ed_field").captureToImage().toPixelMap()
                val roPixels = compose.onNodeWithTag("t3_debug_ro_field").captureToImage().toPixelMap()
                assertEquals("T3 (${pack.id}): editable & readOnly field width", edPixels.width, roPixels.width)
                assertEquals("T3 (${pack.id}): editable & readOnly field height", edPixels.height, roPixels.height)
                var diffPixels = 0
                for (y in 0 until edPixels.height) {
                    for (x in 0 until edPixels.width) {
                        if (edPixels[x, y] != roPixels[x, y]) diffPixels += 1
                    }
                }
                assertTrue(
                    "T3 (${pack.id}): EditorTextField(readOnly=true, colors=null) must visually differ from readOnly=false (diffPixels=$diffPixels)",
                    diffPixels > 50,
                )

                val expectedAvatar = pack.tokens.baselines.avatarCompactSize
                val expectedInnerIcon = pack.tokens.icons.lg
                assertNotEquals("T3 (${pack.id}): precondition avatarCompactSize != mioIcons.lg", expectedAvatar, expectedInnerIcon)

                val defaultBounds = compose.onNodeWithTag("t3_debug_default_entity_icon").getUnclippedBoundsInRoot()
                assertEquals("T3 (${pack.id}): no-arg EntityIcon width", expectedAvatar.value, defaultBounds.width.value, 1.5f)
                assertEquals("T3 (${pack.id}): no-arg EntityIcon height", expectedAvatar.value, defaultBounds.height.value, 1.5f)

                val brandOuterBounds = compose.onNodeWithTag("t3_debug_brand_entity_icon").getUnclippedBoundsInRoot()
                assertEquals("T3 (${pack.id}): Brand EntityIcon outer width == avatarCompactSize", expectedAvatar.value, brandOuterBounds.width.value, 1.5f)
                assertEquals("T3 (${pack.id}): Brand EntityIcon outer height == avatarCompactSize", expectedAvatar.value, brandOuterBounds.height.value, 1.5f)
                val brandInnerBounds = compose.onNodeWithContentDescription("t3_debug_brand_inner_${pack.id}").getUnclippedBoundsInRoot()
                assertEquals("T3 (${pack.id}): Brand EntityIcon inner width == mioIcons.lg", expectedInnerIcon.value, brandInnerBounds.width.value, 1.5f)
                assertEquals("T3 (${pack.id}): Brand EntityIcon inner height == mioIcons.lg", expectedInnerIcon.value, brandInnerBounds.height.value, 1.5f)

                val providerBounds = compose.onNodeWithTag("t3_debug_provider_entity_icon").getUnclippedBoundsInRoot()
                assertEquals("T3 (${pack.id}): providerBrandIconSpec outer width", expectedAvatar.value, providerBounds.width.value, 1.5f)
                assertEquals("T3 (${pack.id}): providerBrandIconSpec outer height", expectedAvatar.value, providerBounds.height.value, 1.5f)
                val providerInnerBounds = compose.onNodeWithContentDescription("t3_debug_provider_inner_${pack.id}").getUnclippedBoundsInRoot()
                assertEquals("T3 (${pack.id}): providerBrandIconSpec inner width == mioIcons.lg", expectedInnerIcon.value, providerInnerBounds.width.value, 1.5f)
                assertEquals("T3 (${pack.id}): providerBrandIconSpec inner height == mioIcons.lg", expectedInnerIcon.value, providerInnerBounds.height.value, 1.5f)
            }
        } finally {
            DebugStylePackController.setEnabled(false)
        }
    }

    private fun exerciseDebugPack(packId: String, expectedIconPack: Any) {
        var segIndex by mutableIntStateOf(0)
        var checked by mutableStateOf(false)
        var showConfirm by mutableStateOf(false)
        var showInput by mutableStateOf(false)
        var confirmClicks = 0
        val snackbarState = AppSnackbarState()

        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(colorMode = ColorMode.Light, themeId = PresetThemes.first().id),
                    effectSettings = EffectSettings(styleKitId = packId),
                    isDark = false,
                    allowGlass = false,
                ) {
                    assertSame(expectedIconPack, LocalMioIconPack.current)
                    val iconPack = LocalMioIconPack.current
                    Box(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(8.dp),
                        ) {
                            SegmentTabRow(
                                tabs = listOf("甲", "乙"),
                                selected = segIndex,
                                onSelect = { segIndex = it },
                            )
                            CardGroup {
                                settingsEntryItem(
                                    icon = iconPack.resolve(MioIconKey.SettingsConfig),
                                    headlineRes = R.string.common_more,
                                    supportingRes = R.string.common_cancel,
                                    onClick = {},
                                )
                            }
                            EntityCard(title = "调试实体", subtitle = "描述", onClick = {})
                            MioCheckbox(checked = checked, onCheckedChange = { checked = it })
                            MioRadioButton(selected = true, onClick = {})
                            MioBadge(text = "调试横幅", banner = true, actionLabel = "查看", onAction = {})
                            CardGroupSkeleton(groups = 1, rowsPerGroup = 1)
                            if (showConfirm) {
                                ConfirmDialog(
                                    title = "调试确认",
                                    message = "内容",
                                    confirmLabel = "继续",
                                    onConfirm = { confirmClicks += 1; showConfirm = false },
                                    onDismiss = { showConfirm = false },
                                )
                            }
                            if (showInput) {
                                TextInputDialog(
                                    title = "调试输入",
                                    value = "v",
                                    onValueChange = {},
                                    confirmLabel = "写入",
                                    onConfirm = { showInput = false },
                                    onDismiss = { showInput = false },
                                )
                            }
                        }
                        AppSnackbarHost(state = snackbarState)
                    }
                }
            }

            compose.mainClock.advanceTimeBy(150L)
            compose.onNodeWithText("乙").performClick()
            assertEquals(1, segIndex)
            assertTrue(compose.onAllNodesWithTag(LOADABLE_SKELETON_TAG).fetchSemanticsNodes().isNotEmpty())

            compose.runOnIdle { snackbarState.show("调试提示", AppSnackbarType.Success) }
            compose.mainClock.advanceTimeBy(150L)
            assertTrue(compose.onAllNodesWithText("调试提示", substring = true).fetchSemanticsNodes().isNotEmpty())

            compose.runOnIdle { showConfirm = true }
            compose.mainClock.advanceTimeBy(100L)
            compose.onNodeWithText("继续").performClick()
            assertEquals(1, confirmClicks)

            compose.runOnIdle { showInput = true }
            compose.mainClock.advanceTimeBy(100L)
            assertTrue(compose.onAllNodesWithText("写入").fetchSemanticsNodes().isNotEmpty())
            compose.runOnIdle { showInput = false }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun assertAllInterfaceMethodsDeclared(
        iface: Class<*>,
        impl: Class<*>,
        expectedCount: Int,
    ) {
        val ifaceMethods = iface.declaredMethods
            .filterNot { it.isSynthetic || it.name.endsWith("\$default") }
            .map { it.name.substringBefore('-') }
            .toSet()
        assertEquals("${iface.simpleName} slot count mismatch: $ifaceMethods", expectedCount, ifaceMethods.size)
        val implMethods = impl.declaredMethods
            .filterNot { it.isSynthetic || it.name.endsWith("\$default") }
            .map { it.name.substringBefore('-') }
            .toSet()
        val missing = ifaceMethods - implMethods
        assertTrue("${impl.simpleName} missing direct native overrides: $missing", missing.isEmpty())
    }

    private fun extractPathSignatures(group: VectorGroup): List<String> = buildList {
        for (i in 0 until group.size) {
            when (val node = group[i]) {
                is VectorPath -> add(node.pathData.joinToString(",") { it.toString() })
                is VectorGroup -> addAll(extractPathSignatures(node))
            }
        }
    }
}
