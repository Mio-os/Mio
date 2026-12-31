package com.mine.mio.core.designsystem.theme.style.packs.m3e

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.mine.mio.core.color.PresetThemes
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.component.AppPopover
import com.mine.mio.core.designsystem.component.AppSnackbarHost
import com.mine.mio.core.designsystem.component.AppSnackbarState
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.CardGroupSkeleton
import com.mine.mio.core.designsystem.component.CompactTextField
import com.mine.mio.core.designsystem.component.ConfirmDialog
import com.mine.mio.core.designsystem.component.CornerCountBadge
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.EntityCardSkeletonList
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.EntityOptionRow
import com.mine.mio.core.designsystem.component.EntitySelectCircle
import com.mine.mio.core.designsystem.component.LOADABLE_SKELETON_TAG
import com.mine.mio.core.designsystem.component.MioAlertDialog
import com.mine.mio.core.designsystem.component.MioBadge
import com.mine.mio.core.designsystem.component.MioCheckbox
import com.mine.mio.core.designsystem.component.MioDatePickerDialog
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.component.MioDropdownMenu
import com.mine.mio.core.designsystem.component.MioDropdownMenuItem
import com.mine.mio.core.designsystem.component.MioInsetCapsule
import com.mine.mio.core.designsystem.component.MioModalNavigationDrawer
import com.mine.mio.core.designsystem.component.MioRadioButton
import com.mine.mio.core.designsystem.component.MioScaffold
import com.mine.mio.core.designsystem.component.MioScrollableTabRow
import com.mine.mio.core.designsystem.component.MioTab
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.MioTimePickerDialog
import com.mine.mio.core.designsystem.component.ModelSelectMenu
import com.mine.mio.core.designsystem.component.MorphOverlayHost
import com.mine.mio.core.designsystem.component.MorphPopup
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.SegmentTabRow
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.component.SheetDetailSection
import com.mine.mio.core.designsystem.component.ShimmerBox
import com.mine.mio.core.designsystem.component.SingleOptionPickerDialog
import com.mine.mio.core.designsystem.component.StyleTuningPanel
import com.mine.mio.core.designsystem.component.SwipeDeleteCard
import com.mine.mio.core.designsystem.component.TextInputDialog
import com.mine.mio.core.designsystem.component.WheelSheet
import com.mine.mio.core.designsystem.component.settingsEntryItem
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MioChatStageRenderer
import com.mine.mio.core.designsystem.theme.style.MioCompositeRenderer
import com.mine.mio.core.designsystem.theme.style.MioControlRenderer
import com.mine.mio.core.designsystem.theme.style.MioPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.StylePacksTestBootstrapRule
import com.mine.mio.core.designsystem.theme.style.StyleSettingSections
import com.mine.mio.core.designsystem.theme.style.StyleTuningParam
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.designsystem.theme.style.packs.m3e.composite.M3eCompositeRenderer
import com.mine.mio.core.designsystem.theme.style.packs.m3e.icon.M3eIconPack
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

/**
 * Wave 4 Android M3E 100% 原生自供契约验证（T1–T4）：
 * - T1：5 槽身份与反射零回落契约（37 + 26 + 8 + 5 + 100 = 176 / 176）；
 * - T2：`M3eIconPack` 100 / 100 图标穷举与 7 枚原借用别名键独立矢量验证；
 * - T3：`ProvideMioStyleHost(M3ePack)` 下 15 项新增原生 M3E 控件真入口交互回归；
 * - T4：`ProvideMioStyleHost(M3ePack)` 下 26 复合组件 + 8 Chrome 槽位真入口渲染与交互回归。
 */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h1400dp-xhdpi")
class Wave4M3eNativeSelfSupplyTest {

    private val bootstrap = StylePacksTestBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Test
    fun t1_m3ePackFiveSocketsAreDirectNativeImplementationsWithZeroFallbackInheritance() {
        assertSame(M3eIconPack, M3ePack.iconPack)
        assertSame(M3eControlRenderer, M3ePack.controlRenderer)
        assertSame(M3eCompositeRenderer, M3ePack.compositeRenderer)
        assertSame(M3ePageChromeRenderer, M3ePack.chromeRenderer)
        assertSame(M3eChatStageRenderer, M3ePack.chatStageRenderer)

        // Wave 6 T1: all 14 retired L2A fallback classes must be physically absent from classpath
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

        assertEquals(Any::class.java, M3eIconPack::class.java.superclass)
        assertEquals(Any::class.java, M3eControlRenderer::class.java.superclass)
        assertEquals(Any::class.java, M3eCompositeRenderer::class.java.superclass)
        assertEquals(Any::class.java, M3ePageChromeRenderer::class.java.superclass)
        assertEquals(Any::class.java, M3eChatStageRenderer::class.java.superclass)

        // Reflection: every single interface method must be declared directly on the M3E object
        assertAllInterfaceMethodsDeclared(MioControlRenderer::class.java, M3eControlRenderer::class.java, expectedCount = 37)
        assertAllInterfaceMethodsDeclared(MioCompositeRenderer::class.java, M3eCompositeRenderer::class.java, expectedCount = 26)
        assertAllInterfaceMethodsDeclared(MioPageChromeRenderer::class.java, M3ePageChromeRenderer::class.java, expectedCount = 8)
        assertAllInterfaceMethodsDeclared(MioChatStageRenderer::class.java, M3eChatStageRenderer::class.java, expectedCount = 6)
    }

    @Test
    fun t2_m3eIconPackSupplies100NativeVectorsAndDistinctGlyphsForSevenPreviouslyAliasedKeys() {
        val entries = MioIconKey.entries
        assertEquals("MioIconKey must have exact 100 entries", 100, entries.size)

        val resolvedByKey = LinkedHashMap<MioIconKey, ImageVector>(entries.size)
        for (key in entries) {
            val m3eVec = M3eIconPack.resolve(key)
            assertSame("M3eIconPack.resolve($key) must return cached instance", m3eVec, M3eIconPack.resolve(key))
            assertEquals("M3eIconPack($key) defaultWidth must be 24.dp", 24.dp, m3eVec.defaultWidth)
            assertEquals("M3eIconPack($key) defaultHeight must be 24.dp", 24.dp, m3eVec.defaultHeight)
            val pathNodes = extractPathSignatures(m3eVec.root)
            assertTrue("M3eIconPack($key) must contain non-empty vector path geometry", pathNodes.isNotEmpty())
            resolvedByKey[key] = m3eVec
        }

        // All 7 keys that DefaultMioIconPack aliased MUST have dedicated distinct glyphs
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
        for ((aliasedKey, oldTarget) in formerlyAliasedPairs) {
            val sigA = extractPathSignatures(resolvedByKey.getValue(aliasedKey).root)
            val sigB = extractPathSignatures(resolvedByKey.getValue(oldTarget).root)
            assertNotEquals(
                "T2: M3eIconPack.$aliasedKey must have dedicated geometry distinct from $oldTarget",
                sigB,
                sigA,
            )
        }
    }

    @Test
    fun t3_m3eControlRendererRendersAndInteractsWithAll15NewlyNativizedControls() {
        var cardItemClicks = 0
        var expandedCard by mutableStateOf(false)
        var segmentSelected by mutableIntStateOf(0)
        var scrollableTabSelected by mutableIntStateOf(0)
        var editorText by mutableStateOf("init")
        var dropdownSelection by mutableStateOf("opt_a")
        var checked by mutableStateOf(false)
        var radioSelected by mutableStateOf(false)
        var showAlert by mutableStateOf(false)
        var alertConfirmed = 0
        var showDropdown by mutableStateOf(false)
        var menuClicks = 0
        var showPickers by mutableStateOf(false)
        lateinit var capturedTextState: androidx.compose.foundation.text.input.TextFieldState

        compose.setContent {
            ProvideMioStyleHost(
                themeSettings = ThemeSettings(colorMode = ColorMode.Light, themeId = PresetThemes.first().id),
                effectSettings = EffectSettings(styleKitId = M3ePackId),
                isDark = false,
            ) {
                assertSame(M3eControlRenderer, LocalMioStyleKit.current.controlRenderer)
                assertSame(M3eIconPack, LocalMioIconPack.current)
                val renderer = LocalMioStyleKit.current.controlRenderer
                val tfState = rememberTextFieldState("hello")
                capturedTextState = tfState
                val swipeState = rememberSwipeToDismissBoxState()

                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
                    CardGroup(title = { Text("M3E卡片组") }) {
                        header { Text("分组子标题") }
                        item(onClick = { cardItemClicks++ }, headlineContent = { Text("M3E卡片项") })
                        expandableItem(
                            expanded = expandedCard,
                            onExpandedChange = { expandedCard = it },
                            headlineContent = { Text("M3E展开项") },
                        ) { Text("M3E展开正文") }
                    }
                    SegmentTabRow(
                        tabs = listOf("分段甲", "分段乙", "分段丙"),
                        selected = segmentSelected,
                        onSelect = { segmentSelected = it },
                    )
                    MioScrollableTabRow(selectedTabIndex = scrollableTabSelected) {
                        MioTab(selected = scrollableTabSelected == 0, onClick = { scrollableTabSelected = 0 }, text = { Text("滚签一") })
                        MioTab(selected = scrollableTabSelected == 1, onClick = { scrollableTabSelected = 1 }, text = { Text("滚签二") })
                    }
                    renderer.OutlinedTextField(
                        state = tfState,
                        modifier = Modifier.fillMaxWidth().testTag("t3_outlined_tf"),
                        label = { Text("原生输入框") },
                    )
                    EditorTextField(
                        label = "框架字段",
                        value = editorText,
                        onValueChange = { editorText = it },
                    )
                    renderer.ExposedDropdownField(
                        label = "下拉选项",
                        valueKey = dropdownSelection,
                        options = listOf("opt_a" to "选项A", "opt_b" to "选项B"),
                        onValueChange = { dropdownSelection = it },
                        modifier = Modifier.testTag("t3_exposed_dd"),
                    )
                    MioCheckbox(checked = checked, onCheckedChange = { checked = it }, modifier = Modifier.testTag("t3_cb"))
                    MioRadioButton(selected = radioSelected, onClick = { radioSelected = true }, modifier = Modifier.testTag("t3_rb"))
                    MioDivider(modifier = Modifier.fillMaxWidth().testTag("t3_div"))
                    renderer.SwipeToDismissBox(
                        state = swipeState,
                        backgroundContent = { Text("背景") },
                    ) { Text("可滑条目") }
                    AppPopover(expanded = showDropdown, onDismiss = { showDropdown = false }) {
                        MioDropdownMenu(expanded = showDropdown, onDismissRequest = { showDropdown = false }) {
                            MioDropdownMenuItem(text = { Text("下拉项一") }, onClick = { menuClicks++; showDropdown = false })
                        }
                    }
                    if (showAlert) {
                        MioAlertDialog(
                            onDismissRequest = { showAlert = false },
                            title = { Text("原生警告框") },
                            text = { Text("警告框正文") },
                            confirmButton = {
                                MioTextButton(onClick = { alertConfirmed++; showAlert = false }) { Text("确认警告") }
                            },
                        )
                    }
                    if (showPickers) {
                        renderer.DatePicker(state = rememberDatePickerState(), modifier = Modifier.testTag("t3_date_picker"))
                        renderer.TimePicker(state = rememberTimePickerState(), modifier = Modifier.testTag("t3_time_picker"))
                    }
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("M3E卡片项").performScrollTo().performClick()
        assertEquals(1, cardItemClicks)
        compose.onNodeWithText("M3E展开项").performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue(expandedCard)
        compose.onNodeWithText("M3E展开正文").assertIsDisplayed()

        compose.onNodeWithText("分段乙").performScrollTo().performClick()
        assertEquals(1, segmentSelected)

        compose.onNodeWithText("滚签二").performScrollTo().performClick()
        assertEquals(1, scrollableTabSelected)

        compose.onNodeWithTag("t3_outlined_tf").performScrollTo().performTextInput("!")
        assertTrue(capturedTextState.text.toString().contains("!"))

        compose.onNodeWithTag("t3_exposed_dd").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("选项B").performClick()
        compose.waitForIdle()
        assertEquals("T3: ExposedDropdownField must mutate selection to opt_b", "opt_b", dropdownSelection)

        compose.onNodeWithTag("t3_cb").performScrollTo().performClick()
        compose.onNodeWithTag("t3_rb").performScrollTo().performClick()
        assertTrue(checked)
        assertTrue(radioSelected)
        compose.onNodeWithTag("t3_div").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("可滑条目").performScrollTo().assertIsDisplayed()

        compose.runOnIdle { showDropdown = true }
        compose.waitForIdle()
        compose.onNodeWithText("下拉项一").performClick()
        assertEquals(1, menuClicks)

        compose.runOnIdle { showAlert = true }
        compose.waitForIdle()
        compose.onNodeWithText("确认警告").performClick()
        assertEquals(1, alertConfirmed)

        compose.runOnIdle { showPickers = true }
        compose.waitForIdle()
        compose.onNodeWithTag("t3_date_picker").assertExists()
        compose.onNodeWithTag("t3_time_picker").assertExists()
    }

    @Test
    fun t4_m3eCompositeRendererAndChromeRenderAll26CompositesAndNativeChromeSlots() {
        var entityClicks = 0
        var optionClicks = 0
        var circleClicks = 0
        var bannerActionClicks = 0
        var detailActionClicks = 0
        var tuningChangedKey: String? = null
        var tuningResets = 0
        var compactText by mutableStateOf("")
        var overlayMode by mutableIntStateOf(0)
        var confirmClicks = 0
        val snackbarState = AppSnackbarState()
        val testSchema = StyleTuningSchema(
            listOf(
                StyleTuningParam.BooleanToggle(
                    key = "m3e_test_toggle",
                    label = "测试开关",
                    defaultValue = false,
                    section = StyleSettingSections.MOTION,
                ),
                StyleTuningParam.FloatRange(
                    key = "m3e_test_float",
                    label = "测试滑杆",
                    min = 0f,
                    max = 1f,
                    step = 0.1f,
                    defaultValue = 0.5f,
                    section = StyleSettingSections.SURFACE,
                ),
                StyleTuningParam.EnumChoice(
                    key = "m3e_test_enum",
                    label = "测试枚举",
                    options = mapOf("a" to "甲", "b" to "乙"),
                    defaultValue = "a",
                    section = StyleSettingSections.DISPLAY,
                ),
            ),
        )
        var tuningValues by mutableStateOf<Map<String, StyleTuningValue>>(
            mapOf("m3e_test_toggle" to StyleTuningValue.BoolVal(true)),
        )

        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(colorMode = ColorMode.Light, themeId = PresetThemes.first().id),
                    effectSettings = EffectSettings(styleKitId = M3ePackId),
                    isDark = false,
                ) {
                    assertSame(M3eCompositeRenderer, LocalMioStyleKit.current.compositeRenderer)
                    assertSame(M3ePageChromeRenderer, LocalMioStyleKit.current.chromeRenderer)
                    val chrome = LocalMioStyleKit.current.chromeRenderer
                    val iconPack = LocalMioIconPack.current

                    MorphOverlayHost {
                        MioModalNavigationDrawer(drawerContent = { Text("抽屉内容") }) {
                            MioScaffold(
                                topBar = {
                                    chrome.TopAppBar(title = { Text("M3E原生顶栏") })
                                },
                                snackbarHost = { AppSnackbarHost(state = snackbarState) },
                            ) { inner ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(inner)
                                        .verticalScroll(rememberScrollState())
                                        .padding(12.dp),
                                ) {
                                    EntityCard(
                                        title = "实体卡标题",
                                        subtitle = "实体卡副标题",
                                        badge = "标签",
                                        onClick = { entityClicks++ },
                                    )
                                    EntityOptionRow(name = "选项行名称", selected = true, onClick = { optionClicks++ })
                                    EntitySelectCircle(
                                        selected = false,
                                        unselectedIcon = iconPack.resolve(MioIconKey.AiAgent),
                                        contentDescription = "选择圆圈",
                                        onSelect = { circleClicks++ },
                                        modifier = Modifier.testTag("t4_select_circle"),
                                    )
                                    EntityIcon(name = "Mio", modifier = Modifier.testTag("t4_entity_icon"))
                                    CardGroup {
                                        settingsEntryItem(
                                            icon = iconPack.resolve(MioIconKey.SettingsConfig),
                                            headlineRes = R.string.common_more,
                                            supportingRes = R.string.common_cancel,
                                            onClick = {},
                                        )
                                    }
                                    SwipeDeleteCard(onDelete = {}) { Text("滑动删除内容") }
                                    MioBadge(text = "普通徽章")
                                    MioBadge(text = "胶囊徽章", pill = true)
                                    MioBadge(
                                        text = "多行横幅提醒文本用于验证 M3eBadge 在 banner=true 模式下完整展示且支持右侧操作按钮",
                                        banner = true,
                                        actionLabel = "横幅操作",
                                        onAction = { bannerActionClicks++ },
                                    )
                                    MioBadge(
                                        text = "Banner line one wraps cleanly\nBanner line two stays fully visible",
                                        banner = true,
                                        modifier = Modifier.width(140.dp).testTag("t4_banner_multiline"),
                                    )
                                    Box(modifier = Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                                        CornerCountBadge(count = 7)
                                    }
                                    ShimmerBox(modifier = Modifier.fillMaxWidth().height(16.dp).testTag("t4_shimmer"))
                                    EntityCardSkeletonList(count = 1)
                                    CardGroupSkeleton(groups = 1, rowsPerGroup = 1)
                                    MioInsetCapsule { Text("内嵌胶囊文本") }
                                    CompactTextField(
                                        value = compactText,
                                        onValueChange = { compactText = it },
                                        placeholder = "紧凑占位",
                                        modifier = Modifier.fillMaxWidth().testTag("t4_compact_tf"),
                                    )
                                    SheetDetailSection(
                                        title = "详情分区",
                                        actionLabel = "分区动作",
                                        onAction = { detailActionClicks++ },
                                    ) { Text("详情分区正文") }
                                    StyleTuningPanel(
                                        schema = testSchema,
                                        values = tuningValues,
                                        onValueChange = { k, v ->
                                            tuningChangedKey = k
                                            tuningValues = tuningValues + (k to v)
                                        },
                                        onReset = {
                                            tuningResets++
                                            tuningValues = emptyMap()
                                        },
                                    )
                                    MorphPopup(
                                        expanded = overlayMode == 7,
                                        onDismiss = { overlayMode = 0 },
                                        anchor = { Text("变形锚点") },
                                    ) { Text("变形浮层项") }
                                }
                            }
                        }

                        when (overlayMode) {
                            1 -> ConfirmDialog(
                                title = "确认标题",
                                message = "确认消息",
                                confirmLabel = "执行确认",
                                onDismiss = { overlayMode = 0 },
                                onConfirm = { confirmClicks++; overlayMode = 0 },
                            )
                            2 -> TextInputDialog(
                                title = "输入弹窗",
                                value = "abc",
                                onValueChange = {},
                                confirmLabel = "保存输入",
                                onConfirm = { overlayMode = 0 },
                                onDismiss = { overlayMode = 0 },
                            )
                            3 -> SingleOptionPickerDialog(
                                title = "单选弹窗",
                                options = listOf(OptionPickerItem("1", "候选一")),
                                selectedId = "1",
                                onSelect = {},
                                onDismiss = { overlayMode = 0 },
                            )
                            4 -> WheelSheet(
                                title = "滚轮标题",
                                entries = listOf("档位1", "档位2"),
                                initialIndex = 0,
                                onConfirm = {},
                                onDismiss = { overlayMode = 0 },
                            )
                            5 -> EntityActionSheet(
                                title = "动作表标题",
                                actions = listOf(SheetAction(icon = iconPack.resolve(MioIconKey.Edit), label = "操作一", onClick = {})),
                                onDismiss = { overlayMode = 0 },
                                avatarText = "A",
                            )
                            6 -> {
                                Box(modifier = Modifier.fillMaxWidth().padding(top = 48.dp)) {
                                    AppPopover(expanded = true, onDismiss = { overlayMode = 0 }) {
                                        Box(
                                            modifier = Modifier
                                                .size(width = 160.dp, height = 60.dp)
                                                .testTag("t4_anchored_trigger"),
                                        ) { Text("锚点按钮") }
                                        ModelSelectMenu(
                                            models = listOf(ModelInfo("m1", "gpt-4o", "GPT-4o", "p1", "OpenAI")),
                                            currentModelId = "m1",
                                            onSelect = {},
                                            onDismissRequest = { overlayMode = 0 },
                                        )
                                    }
                                }
                            }
                            8 -> MioDatePickerDialog(
                                state = rememberDatePickerState(),
                                onDismissRequest = { overlayMode = 0 },
                                onConfirm = {},
                            )
                            9 -> MioTimePickerDialog(
                                state = rememberTimePickerState(),
                                onDismissRequest = { overlayMode = 0 },
                                onConfirm = { _, _ -> },
                                title = "时间选择",
                            )
                        }
                    }
                }
            }
            compose.mainClock.advanceTimeByFrame()

            // Verify Chrome + Cards + Badges + Skeletons + Forms + Tuning tags
            compose.onNodeWithText("M3E原生顶栏").assertIsDisplayed()
            compose.onNodeWithText("实体卡标题").performScrollTo().performClick()
            compose.onNodeWithText("选项行名称").performScrollTo().performClick()
            compose.onNodeWithTag("t4_select_circle").performScrollTo().performClick()
            compose.onNodeWithText("更多").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("横幅操作").performScrollTo().performClick()
            val bannerLayouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText("Banner line one", substring = true)
                .performScrollTo()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(bannerLayouts) }
            assertTrue("T4: Expected TextLayoutResult for banner badge", bannerLayouts.isNotEmpty())
            assertTrue(
                "T4: MioBadge(banner=true) without action must wrap multi-line (lineCount=${bannerLayouts.first().lineCount})",
                bannerLayouts.first().lineCount >= 2,
            )
            assertFalse(
                "T4: MioBadge(banner=true) without action must not truncate with visual overflow",
                bannerLayouts.first().hasVisualOverflow,
            )
            compose.onNodeWithTag("t4_compact_tf").performScrollTo().performTextInput("hello")
            compose.mainClock.advanceTimeByFrame()
            assertEquals("T4: CompactTextField must propagate typed text to onValueChange", "hello", compactText)
            compose.onNodeWithText("分区动作").performScrollTo().performClick()
            assertEquals(1, entityClicks)
            assertEquals(1, optionClicks)
            assertEquals(1, circleClicks)
            assertEquals(1, bannerActionClicks)
            assertEquals(1, detailActionClicks)

            assertEquals(
                "LOADABLE_SKELETON_TAG must be preserved on both EntityCardSkeletonList and CardGroupSkeleton",
                2,
                compose.onAllNodesWithTag(LOADABLE_SKELETON_TAG).fetchSemanticsNodes().size,
            )
            compose.onNodeWithTag("style_tuning_panel").assertExists()
            compose.onNodeWithTag("style_tuning_section_motion").assertExists()
            compose.onNodeWithTag("style_tuning_slider_m3e_test_float").assertExists()
            compose.onNodeWithTag("style_tuning_enum_m3e_test_enum_b").performScrollTo().performClick()
            assertEquals("m3e_test_enum", tuningChangedKey)
            compose.onNodeWithTag("style_tuning_reset").performScrollTo().performClick()
            assertEquals(1, tuningResets)

            // Snackbar enqueue & display
            compose.runOnIdle { snackbarState.show("M3E提示消息", AppSnackbarType.Success) }
            compose.mainClock.advanceTimeBy(300L)
            compose.onNodeWithText("M3E提示消息").assertIsDisplayed()
            compose.runOnIdle { snackbarState.current?.let { snackbarState.dismiss(it) } }
            compose.mainClock.advanceTimeBy(300L)

            // Exercise all dialogs, sheets, AnchoredMenuPanel, MorphPopup, DatePickerDialog, TimePickerDialog
            compose.runOnIdle { overlayMode = 1 }
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithText("执行确认").performClick()
            assertEquals(1, confirmClicks)

            for ((mode, expectedText) in listOf(
                2 to "保存输入",
                3 to "单选弹窗",
                4 to "滚轮标题",
                5 to "动作表标题",
                6 to "GPT-4o",
                7 to "变形浮层项",
                8 to "确定",
                9 to "时间选择",
            )) {
                compose.runOnIdle { overlayMode = mode }
                compose.mainClock.advanceTimeBy(200L)
                assertTrue(
                    "Overlay mode $mode should display '$expectedText'",
                    compose.onAllNodesWithText(expectedText, substring = true).fetchSemanticsNodes().isNotEmpty(),
                )
                if (mode == 6) {
                    val triggerCoords = compose.onNodeWithTag("t4_anchored_trigger").fetchSemanticsNode().layoutInfo.coordinates
                    val menuCoords = compose.onNodeWithText("GPT-4o").fetchSemanticsNode().layoutInfo.coordinates
                    val triggerBottomOnScreen = triggerCoords.localToScreen(Offset.Zero).y + triggerCoords.size.height
                    val menuTopOnScreen = menuCoords.localToScreen(Offset.Zero).y
                    assertTrue(
                        "P1 #1: AnchoredMenuPanel must attach to outer AppPopover anchorBounds and open below trigger (triggerBottomScreen=$triggerBottomOnScreen, menuTopScreen=$menuTopOnScreen)",
                        menuTopOnScreen >= triggerBottomOnScreen - 2f,
                    )
                }
            }
            compose.runOnIdle { overlayMode = 0 }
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
