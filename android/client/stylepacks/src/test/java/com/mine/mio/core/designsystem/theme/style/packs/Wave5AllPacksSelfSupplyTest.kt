package com.mine.mio.core.designsystem.theme.style.packs

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.toPixelMap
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
import com.mine.mio.core.designsystem.component.AppPopover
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
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.ModelSelectMenu
import com.mine.mio.core.designsystem.component.SegmentTabRow
import com.mine.mio.core.designsystem.component.StyleTuningPanel
import com.mine.mio.core.designsystem.component.TextInputDialog
import com.mine.mio.core.designsystem.component.providerBrandIconSpec
import com.mine.mio.core.designsystem.component.settingsEntryItem
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioChatStageRenderer
import com.mine.mio.core.designsystem.theme.style.MioCompositeRenderer
import com.mine.mio.core.designsystem.theme.style.MioControlRenderer
import com.mine.mio.core.designsystem.theme.style.MioHomeNavCenterAction
import com.mine.mio.core.designsystem.theme.style.MioHomeNavTabItem
import com.mine.mio.core.designsystem.theme.style.MioPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StylePacksTestBootstrapRule
import com.mine.mio.core.designsystem.theme.style.StyleSettingSections
import com.mine.mio.core.designsystem.theme.style.StyleTuningParam
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LIQUID_GLASS_SEGMENT_TRACK_TAG
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassChatStageRenderer
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassControlRenderer
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPack
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPackId
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.composite.LiquidGlassCompositeRenderer
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.icon.LiquidGlassIconPack
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.liquidGlassEditorFieldColors
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.liquidGlassReadOnlyEditorFieldColors
import com.mine.mio.core.designsystem.theme.style.packs.m3e.M3ePack
import com.mine.mio.core.designsystem.theme.style.packs.m3e.icon.M3eIconPack
import com.mine.mio.core.designsystem.theme.style.packs.m3e.m3eEditorFieldColors
import com.mine.mio.core.designsystem.theme.style.packs.m3e.m3eReadOnlyEditorFieldColors
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismChatStageRenderer
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismControlRenderer
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPack
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPackId
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.composite.NeumorphismCompositeRenderer
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.icon.NeumorphismIconPack
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.neumorphismEditorFieldColors
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.neumorphismReadOnlyEditorFieldColors
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPackId
import com.mine.mio.core.designsystem.theme.style.packs.original.OriginalChatStageRenderer
import com.mine.mio.core.designsystem.theme.style.packs.original.OriginalControlRenderer
import com.mine.mio.core.designsystem.theme.style.packs.original.OriginalPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.packs.original.composite.OriginalCompositeRenderer
import com.mine.mio.core.designsystem.theme.style.packs.original.icon.OriginalIconPack
import com.mine.mio.core.designsystem.theme.style.packs.original.originalEditorFieldColors
import com.mine.mio.core.designsystem.theme.style.packs.original.originalReadOnlyEditorFieldColors
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.StyleTuningValue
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
 * Wave 5 Android 生产 4 包 100% 独立原生自供验证（T1–T4）：
 * - T1：4 套生产包 5 槽全量反射（每包 37+26+8+6 = 77 方法 + 100 图标），零默认实例、零默认基类、零跨包共享；
 * - T2：300/300 新包图标矢量几何/描边规格/包内零重路径/含 M3E 全 4 包跨包互异 + 7 枚原别名独立字形；
 * - T3：`MioOriginalPack` 与 `NeumorphismPack` 控件、复合、Chrome 与 ChatStage 全槽真入口渲染与交互；
 * - T4：`LiquidGlassPack` 控件、复合、Chrome 与 ChatStage 真入口渲染 + `allowGlass=false` 零玻璃/零轨道标签验证。
 */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h1400dp-xhdpi")
class Wave5AllPacksSelfSupplyTest {

    private val bootstrap = StylePacksTestBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    private val prodPacks: List<StylePack> = listOf(
        MioOriginalPack,
        NeumorphismPack,
        LiquidGlassPack,
        M3ePack,
    )

    @Test
    fun t1_allFourProdPacksWireDirectNativeFiveSocketsWithZeroFallbackAndZeroSharing() {
        assertSame(OriginalIconPack, MioOriginalPack.iconPack)
        assertSame(OriginalControlRenderer, MioOriginalPack.controlRenderer)
        assertSame(OriginalCompositeRenderer, MioOriginalPack.compositeRenderer)
        assertSame(OriginalPageChromeRenderer, MioOriginalPack.chromeRenderer)
        assertSame(OriginalChatStageRenderer, MioOriginalPack.chatStageRenderer)

        assertSame(NeumorphismIconPack, NeumorphismPack.iconPack)
        assertSame(NeumorphismControlRenderer, NeumorphismPack.controlRenderer)
        assertSame(NeumorphismCompositeRenderer, NeumorphismPack.compositeRenderer)
        assertSame(NeumorphismPageChromeRenderer, NeumorphismPack.chromeRenderer)
        assertSame(NeumorphismChatStageRenderer, NeumorphismPack.chatStageRenderer)

        assertSame(LiquidGlassIconPack, LiquidGlassPack.iconPack)
        assertSame(LiquidGlassControlRenderer, LiquidGlassPack.controlRenderer)
        assertSame(LiquidGlassCompositeRenderer, LiquidGlassPack.compositeRenderer)
        assertSame(LiquidGlassPageChromeRenderer, LiquidGlassPack.chromeRenderer)
        assertSame(LiquidGlassChatStageRenderer, LiquidGlassPack.chatStageRenderer)

        val iconSet = mutableSetOf<Any>()
        val ctrlSet = mutableSetOf<Any>()
        val compSet = mutableSetOf<Any>()
        val chromeSet = mutableSetOf<Any>()
        val stageSet = mutableSetOf<Any>()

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

        for (pack in prodPacks) {
            assertEquals("${pack.id}.iconPack direct superclass", Any::class.java, pack.iconPack::class.java.superclass)
            assertEquals("${pack.id}.controlRenderer direct superclass", Any::class.java, pack.controlRenderer::class.java.superclass)
            assertEquals("${pack.id}.compositeRenderer direct superclass", Any::class.java, pack.compositeRenderer::class.java.superclass)
            assertEquals("${pack.id}.chromeRenderer direct superclass", Any::class.java, pack.chromeRenderer::class.java.superclass)
            assertEquals("${pack.id}.chatStageRenderer direct superclass", Any::class.java, pack.chatStageRenderer::class.java.superclass)

            assertAllInterfaceMethodsDeclared(MioControlRenderer::class.java, pack.controlRenderer::class.java, 37)
            assertAllInterfaceMethodsDeclared(MioCompositeRenderer::class.java, pack.compositeRenderer::class.java, 26)
            assertAllInterfaceMethodsDeclared(MioPageChromeRenderer::class.java, pack.chromeRenderer::class.java, 8)
            assertAllInterfaceMethodsDeclared(MioChatStageRenderer::class.java, pack.chatStageRenderer::class.java, 6)

            assertTrue("${pack.id} iconPack must be unique", iconSet.add(pack.iconPack))
            assertTrue("${pack.id} controlRenderer must be unique", ctrlSet.add(pack.controlRenderer))
            assertTrue("${pack.id} compositeRenderer must be unique", compSet.add(pack.compositeRenderer))
            assertTrue("${pack.id} chromeRenderer must be unique", chromeSet.add(pack.chromeRenderer))
            assertTrue("${pack.id} chatStageRenderer must be unique", stageSet.add(pack.chatStageRenderer))
        }
    }

    @Test
    fun t2_threeNewProdIconPacksSupply300DistinctStyledVectorsAgainstEachOtherAndM3e() {
        val entries = MioIconKey.entries
        assertEquals(100, entries.size)
        val strokeSpecs = listOf(
            Triple("original", OriginalIconPack, 1.8f),
            Triple("neumorphism", NeumorphismIconPack, 2.0f),
            Triple("liquidglass", LiquidGlassIconPack, 1.6f),
        )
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

        val signaturesByKey = mutableMapOf<MioIconKey, MutableSet<List<String>>>()
        for (key in entries) {
            signaturesByKey.getOrPut(key) { mutableSetOf() }.add(extractStyledPathSignatures(M3eIconPack.resolve(key).root))
        }

        for ((name, iconPack, expectedStrokeWidth) in strokeSpecs) {
            val rawPathSigsInPack = mutableSetOf<List<String>>()
            val resolvedRaw = LinkedHashMap<MioIconKey, List<String>>(entries.size)
            for (key in entries) {
                val vec = iconPack.resolve(key)
                assertSame("$name.$key must cache instance", vec, iconPack.resolve(key))
                assertEquals("$name.$key defaultWidth", 24.dp, vec.defaultWidth)
                assertEquals("$name.$key defaultHeight", 24.dp, vec.defaultHeight)

                val paths = collectVectorPaths(vec.root)
                assertTrue("$name.$key must contain >= 1 non-empty VectorPath", paths.isNotEmpty() && paths.all { it.pathData.isNotEmpty() })
                for (vp in paths) {
                    if (vp.stroke != null) {
                        assertEquals("$name.$key strokeLineWidth", expectedStrokeWidth, vp.strokeLineWidth, 0.01f)
                        assertEquals("$name.$key strokeLineCap", StrokeCap.Round, vp.strokeLineCap)
                        assertEquals("$name.$key strokeLineJoin", StrokeJoin.Round, vp.strokeLineJoin)
                    }
                }
                val rawSig = paths.map { it.pathData.joinToString(",") { n -> n.toString() } }
                val styledSig = extractStyledPathSignatures(vec.root)
                assertTrue("$name.$key must not duplicate another key's path inside $name", rawPathSigsInPack.add(rawSig))
                assertTrue(
                    "$name.$key styled vector signature must be distinct across all 4 production packs (incl. M3e)",
                    signaturesByKey.getValue(key).add(styledSig),
                )
                resolvedRaw[key] = rawSig
            }
            for ((a, b) in formerlyAliasedPairs) {
                assertNotEquals("$name.$a must have distinct path from $b", resolvedRaw.getValue(b), resolvedRaw.getValue(a))
            }
        }
    }

    @Test
    fun t3a_originalPackRendersControlsCompositesChromeAndChatStageThroughTrueEntrypoints() {
        verifyPackInteractiveRendering(MioOriginalPackId, OriginalIconPack, allowGlass = true)
    }

    @Test
    fun t3b_neumorphismPackRendersControlsCompositesChromeAndChatStageThroughTrueEntrypoints() {
        verifyPackInteractiveRendering(NeumorphismPackId, NeumorphismIconPack, allowGlass = false)
    }

    @Test
    fun t4_liquidGlassPackRendersFullSlotsAndOmitsGlassAndTrackTagWhenAllowGlassIsFalse() {
        verifyPackInteractiveRendering(LiquidGlassPackId, LiquidGlassIconPack, allowGlass = false, expectGlass = false)
        assertTrue(
            "T4: LiquidGlassPack with allowGlass=false must NEVER mount LIQUID_GLASS_SEGMENT_TRACK_TAG",
            compose.onAllNodesWithTag(LIQUID_GLASS_SEGMENT_TRACK_TAG).fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun t3_allFourProdPacksResolveReadOnlyEditorTextFieldAndUnspecifiedEntityIcon() {
        var activePack by mutableStateOf(prodPacks.first())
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
                    MioOriginalPackId -> {
                        observedEditableColors = originalEditorFieldColors()
                        observedReadOnlyColors = originalReadOnlyEditorFieldColors()
                    }
                    M3ePack.id -> {
                        observedEditableColors = m3eEditorFieldColors()
                        observedReadOnlyColors = m3eReadOnlyEditorFieldColors()
                    }
                    NeumorphismPackId -> {
                        observedEditableColors = neumorphismEditorFieldColors()
                        observedReadOnlyColors = neumorphismReadOnlyEditorFieldColors()
                    }
                    LiquidGlassPackId -> {
                        observedEditableColors = liquidGlassEditorFieldColors()
                        observedReadOnlyColors = liquidGlassReadOnlyEditorFieldColors()
                    }
                }
                Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                    EditorTextField(
                        label = "对比字段",
                        value = "只读语义对比样本_${activePack.id}",
                        onValueChange = {},
                        readOnly = false,
                        modifier = Modifier.fillMaxWidth().testTag("t3_editable_field"),
                    )
                    EditorTextField(
                        label = "对比字段",
                        value = "只读语义对比样本_${activePack.id}",
                        onValueChange = {},
                        readOnly = true,
                        modifier = Modifier.fillMaxWidth().testTag("t3_ro_field"),
                    )
                    EntityIcon(
                        name = "Mio",
                        modifier = Modifier.testTag("t3_default_entity_icon"),
                    )
                    EntityIcon(
                        name = "openai",
                        type = BrandIconType.Provider,
                        contentDescription = "t3_brand_inner_${activePack.id}",
                        modifier = Modifier.testTag("t3_brand_entity_icon"),
                    )
                    val providerSpec = providerBrandIconSpec("DeepSeek")
                    EntityIcon(
                        name = providerSpec.name,
                        type = BrandIconType.Provider,
                        style = providerSpec.style,
                        contentDescription = "t3_provider_inner_${activePack.id}",
                        modifier = Modifier.testTag("t3_provider_entity_icon"),
                    )
                }
            }
        }
        for (pack in prodPacks) {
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

            // Real rendered pixel proof: removing `if (readOnly)` in *OutlinedTextFieldImpl makes both fields identical
            val edPixels = compose.onNodeWithTag("t3_editable_field").captureToImage().toPixelMap()
            val roPixels = compose.onNodeWithTag("t3_ro_field").captureToImage().toPixelMap()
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

            val defaultBounds = compose.onNodeWithTag("t3_default_entity_icon").getUnclippedBoundsInRoot()
            assertEquals("T3 (${pack.id}): no-arg EntityIcon width must resolve to avatarCompactSize", expectedAvatar.value, defaultBounds.width.value, 1.5f)
            assertEquals("T3 (${pack.id}): no-arg EntityIcon height must resolve to avatarCompactSize", expectedAvatar.value, defaultBounds.height.value, 1.5f)

            val brandOuterBounds = compose.onNodeWithTag("t3_brand_entity_icon").getUnclippedBoundsInRoot()
            assertEquals("T3 (${pack.id}): Brand EntityIcon outer width == avatarCompactSize", expectedAvatar.value, brandOuterBounds.width.value, 1.5f)
            assertEquals("T3 (${pack.id}): Brand EntityIcon outer height == avatarCompactSize", expectedAvatar.value, brandOuterBounds.height.value, 1.5f)
            val brandInnerBounds = compose.onNodeWithContentDescription("t3_brand_inner_${pack.id}").getUnclippedBoundsInRoot()
            assertEquals("T3 (${pack.id}): Brand EntityIcon inner width == mioIcons.lg", expectedInnerIcon.value, brandInnerBounds.width.value, 1.5f)
            assertEquals("T3 (${pack.id}): Brand EntityIcon inner height == mioIcons.lg", expectedInnerIcon.value, brandInnerBounds.height.value, 1.5f)

            val providerBounds = compose.onNodeWithTag("t3_provider_entity_icon").getUnclippedBoundsInRoot()
            assertEquals("T3 (${pack.id}): providerBrandIconSpec outer width == avatarCompactSize", expectedAvatar.value, providerBounds.width.value, 1.5f)
            assertEquals("T3 (${pack.id}): providerBrandIconSpec outer height == avatarCompactSize", expectedAvatar.value, providerBounds.height.value, 1.5f)
            val providerInnerBounds = compose.onNodeWithContentDescription("t3_provider_inner_${pack.id}").getUnclippedBoundsInRoot()
            assertEquals("T3 (${pack.id}): providerBrandIconSpec inner width == mioIcons.lg", expectedInnerIcon.value, providerInnerBounds.width.value, 1.5f)
            assertEquals("T3 (${pack.id}): providerBrandIconSpec inner height == mioIcons.lg", expectedInnerIcon.value, providerInnerBounds.height.value, 1.5f)
        }
    }

    private fun verifyPackInteractiveRendering(
        packId: String,
        expectedIconPack: Any,
        allowGlass: Boolean,
        expectGlass: Boolean? = null,
    ) {
        var checked by mutableStateOf(false)
        var radioSelected by mutableStateOf(false)
        var segIndex by mutableIntStateOf(0)
        var showConfirm by mutableStateOf(false)
        var showInput by mutableStateOf(false)
        var showAnchored by mutableStateOf(false)
        var confirmClicks = 0
        var turnPillClicks = 0
        var tuningVal by mutableStateOf<Map<String, StyleTuningValue>>(mapOf("b" to StyleTuningValue.BoolVal(false)))
        val snackbarState = AppSnackbarState()

        val tuningSchema = StyleTuningSchema(
            listOf(
                StyleTuningParam.BooleanToggle(
                    key = "b",
                    label = "调参开关",
                    defaultValue = false,
                    section = StyleSettingSections.SURFACE,
                ),
            ),
        )

        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(colorMode = ColorMode.Light, themeId = PresetThemes.first().id),
                    effectSettings = EffectSettings(styleKitId = packId),
                    isDark = false,
                    allowGlass = allowGlass,
                ) {
                    val kit = LocalMioStyleKit.current
                    val engine = LocalSurfaceEngine.current
                    assertSame(expectedIconPack, LocalMioIconPack.current)
                    if (expectGlass != null) {
                        assertEquals("SurfaceEngine.isGlass must match allowGlass=$expectGlass", expectGlass, engine.isGlass)
                    }
                    val iconPack = LocalMioIconPack.current
                    Box(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(8.dp),
                        ) {
                            // 1) PageChrome: SettingsPage + HomeBottomBar
                            Box(modifier = Modifier.fillMaxWidth().height(110.dp)) {
                                kit.chromeRenderer.SettingsPage(
                                    title = "页眉_$packId",
                                    onBack = {},
                                    contentScrollable = false,
                                ) {
                                    Text("设置页正文_$packId")
                                }
                            }
                            kit.chromeRenderer.HomeBottomBar(
                                tabs = listOf(
                                    MioHomeNavTabItem("c", MioIconKey.ChatText, "对话", "w5_tab_chat_$packId") {},
                                    MioHomeNavTabItem("s", MioIconKey.SettingsConfig, "设置", "w5_tab_set_$packId") {},
                                ),
                                selectedTabIndex = 0,
                                centerAction = MioHomeNavCenterAction(MioIconKey.Add, "新建", "w5_tab_add_$packId") {},
                                defaultContent = {},
                            )

                            // 2) ChatStage: all 5 slots (TopBar / MessageFrame / ComposerChrome / DrawerChrome / TurnProcessPill)
                            kit.chatStageRenderer.TopBar(
                                topInsetHeight = 0.dp,
                                hazeState = null,
                                leadingSlot = { Text("顶左_$packId") },
                                titleSlot = { Text("聊天标题_$packId") },
                                trailingSlot = { Text("顶右") },
                            )
                            kit.chatStageRenderer.MessageFrame(
                                isUser = false,
                                openTop = false,
                                openBottom = false,
                                isSliced = false,
                                surfaceVisible = true,
                                hazeState = null,
                                shape = kit.tokens.shapes.bubble,
                            ) {
                                Text("助手气泡_$packId")
                            }
                            kit.chatStageRenderer.ComposerChrome(
                                hazeState = null,
                                hasFocusedInput = false,
                                imeProgress = 0f,
                                attachmentsSlot = {},
                                inputSlot = { Text("输入槽_$packId") },
                                bottomRowSlot = { Text("发送") },
                            )
                            kit.chatStageRenderer.DrawerChrome(modifier = Modifier.fillMaxWidth().height(48.dp)) {
                                Text("抽屉会话_$packId")
                            }
                            kit.chatStageRenderer.TurnProcessPill(
                                label = "思考过程_$packId",
                                running = false,
                                expanded = false,
                                onClick = { turnPillClicks += 1 },
                            )

                            // 3) Controls + Composites
                            SegmentTabRow(
                                tabs = listOf("首项", "次项"),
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
                            EntityCard(title = "实体卡", subtitle = "副标题", onClick = {})
                            MioCheckbox(checked = checked, onCheckedChange = { checked = it })
                            MioRadioButton(selected = radioSelected, onClick = { radioSelected = true })
                            MioBadge(text = "横幅测试长文案多行验证", banner = true, actionLabel = "详情", onAction = {})
                            CardGroupSkeleton(groups = 1, rowsPerGroup = 1)
                            StyleTuningPanel(
                                schema = tuningSchema,
                                values = tuningVal,
                                onValueChange = { k, v -> tuningVal = tuningVal + (k to v) },
                                onReset = {},
                            )
                            Box(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                                AppPopover(
                                    expanded = showAnchored,
                                    onDismiss = { showAnchored = false },
                                ) {
                                    MioTextButton(
                                        onClick = { showAnchored = true },
                                        modifier = Modifier.size(width = 160.dp, height = 48.dp).testTag("w5_anchor_$packId"),
                                    ) { Text("锚点触发") }
                                    ModelSelectMenu(
                                        models = listOf(ModelInfo("m1", "mio-pro", "Mio-Pro", "p1", "Mio")),
                                        currentModelId = "m1",
                                        onSelect = { showAnchored = false },
                                        onDismissRequest = { showAnchored = false },
                                    )
                                }
                            }
                            if (showConfirm) {
                                ConfirmDialog(
                                    title = "确认框",
                                    message = "消息正文",
                                    confirmLabel = "确认执行",
                                    onConfirm = { confirmClicks += 1; showConfirm = false },
                                    onDismiss = { showConfirm = false },
                                )
                            }
                            if (showInput) {
                                TextInputDialog(
                                    title = "输入弹窗",
                                    value = "abc",
                                    onValueChange = {},
                                    confirmLabel = "保存",
                                    onConfirm = { showInput = false },
                                    onDismiss = { showInput = false },
                                )
                            }
                        }
                        AppSnackbarHost(state = snackbarState)
                    }
                }
            }

            compose.mainClock.advanceTimeBy(200L)
            assertTrue(compose.onAllNodesWithText("设置页正文_$packId").fetchSemanticsNodes().isNotEmpty())
            assertTrue(compose.onAllNodesWithText("助手气泡_$packId").fetchSemanticsNodes().isNotEmpty())
            assertTrue(compose.onAllNodesWithText("输入槽_$packId").fetchSemanticsNodes().isNotEmpty())
            assertTrue(compose.onAllNodesWithText("抽屉会话_$packId").fetchSemanticsNodes().isNotEmpty())
            compose.onNodeWithText("思考过程_$packId").performClick()
            assertEquals(1, turnPillClicks)

            compose.onNodeWithText("次项").performClick()
            assertEquals(1, segIndex)
            assertTrue(compose.onAllNodesWithTag(LOADABLE_SKELETON_TAG).fetchSemanticsNodes().isNotEmpty())

            compose.runOnIdle { snackbarState.show("操作成功", AppSnackbarType.Success) }
            compose.mainClock.advanceTimeBy(250L)
            assertTrue(compose.onAllNodesWithText("操作成功", substring = true).fetchSemanticsNodes().isNotEmpty())

            compose.runOnIdle { showConfirm = true }
            compose.mainClock.advanceTimeBy(200L)
            compose.onNodeWithText("确认执行").performClick()
            assertEquals(1, confirmClicks)

            compose.runOnIdle { showInput = true }
            compose.mainClock.advanceTimeBy(200L)
            assertTrue(compose.onAllNodesWithText("保存").fetchSemanticsNodes().isNotEmpty())
            compose.runOnIdle { showInput = false }

            compose.runOnIdle { showAnchored = true }
            compose.mainClock.advanceTimeBy(200L)
            assertTrue(compose.onAllNodesWithText("Mio-Pro").fetchSemanticsNodes().isNotEmpty())
            val anchorBox = compose.onNodeWithTag("w5_anchor_$packId").getUnclippedBoundsInRoot()
            val menuCoords = compose.onNodeWithText("Mio-Pro").fetchSemanticsNode().layoutInfo.coordinates
            assertTrue("AnchoredMenuPanel must render non-zero bounds", menuCoords.size.height > 0 && anchorBox.bottom > 0.dp)
            compose.runOnIdle { showAnchored = false }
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

    private fun collectVectorPaths(group: VectorGroup): List<VectorPath> = buildList {
        for (i in 0 until group.size) {
            when (val node = group[i]) {
                is VectorPath -> add(node)
                is VectorGroup -> addAll(collectVectorPaths(node))
            }
        }
    }

    private fun extractStyledPathSignatures(group: VectorGroup): List<String> =
        collectVectorPaths(group).map { vp ->
            "${vp.strokeLineWidth}|${vp.strokeLineCap}|${vp.strokeLineJoin}|${vp.fill != null}|" +
                vp.pathData.joinToString(",") { it.toString() }
        }
}
