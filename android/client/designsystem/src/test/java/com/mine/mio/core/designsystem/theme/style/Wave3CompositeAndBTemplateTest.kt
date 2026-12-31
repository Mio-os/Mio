package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TimePickerState
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.DialogProperties
import com.mine.mio.core.designsystem.component.AnchoredMenuPanel
import com.mine.mio.core.designsystem.component.AppPopover
import com.mine.mio.core.designsystem.component.AppSnackbarHost
import com.mine.mio.core.designsystem.component.AppSnackbarPlacement
import com.mine.mio.core.designsystem.component.AppSnackbarState
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.BrandIconType
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.CardGroupSkeleton
import com.mine.mio.core.designsystem.component.CompactTextField
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.ConfirmDialog
import com.mine.mio.core.designsystem.component.CornerCountBadge
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.EntityCardSkeletonList
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.EntityIconSpec
import com.mine.mio.core.designsystem.component.EntityIconStyle
import com.mine.mio.core.designsystem.component.EntityOptionRow
import com.mine.mio.core.designsystem.component.EntitySelectCircle
import com.mine.mio.core.designsystem.component.HostDirectoryBrowserPanel
import com.mine.mio.core.designsystem.component.LOADABLE_SKELETON_TAG
import com.mine.mio.core.designsystem.component.LoadableListContent
import com.mine.mio.core.designsystem.component.MioBadge
import com.mine.mio.core.designsystem.component.MioDatePickerDialog
import com.mine.mio.core.designsystem.component.MioInsetCapsule
import com.mine.mio.core.designsystem.component.MioTimePickerDialog
import com.mine.mio.core.designsystem.component.ModelCapsule
import com.mine.mio.core.designsystem.component.ModelCard
import com.mine.mio.core.designsystem.component.ModelSelectMenu
import com.mine.mio.core.designsystem.component.MorphPopup
import com.mine.mio.core.designsystem.component.MorphPopupAlignment
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.component.SheetDetailSection
import com.mine.mio.core.designsystem.component.ShimmerBox
import com.mine.mio.core.designsystem.component.SingleOptionPickerDialog
import com.mine.mio.core.designsystem.component.StyleTuningPanel
import com.mine.mio.core.designsystem.component.SwipeCardAction
import com.mine.mio.core.designsystem.component.SwipeDeleteCard
import com.mine.mio.core.designsystem.component.TextInputDialog
import com.mine.mio.core.designsystem.component.WheelSheet
import com.mine.mio.core.designsystem.component.WideCapsule
import com.mine.mio.core.designsystem.component.settingsEntryItem
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.HostDirectoryEntry
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoot
import com.mine.mio.core.model.HostDirectoryRoots
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.ThemeSettings
import dev.chrisbanes.haze.HazeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Wave 3 Batch 1 Track A1 前置测试题单（T1 / T2 / T3 / T4）：
 * - T1：自定义 MioCompositeRenderer 26 槽全覆写探针（含 ModelSelectMenu/ModelCard/ModelCapsule/LoadableListContent 零绕过）
 * - T2：热切 PackA -> PackB 实时切换 compositeRenderer 无过期缓存
 * - T3：反射校验 MioCompositeRenderer 0 属性、0 非 Unit 返回方法且 26 槽声明完整
 * - T4：Robolectric Compose 交互回归（ModelSelectMenu、ModelCard、LoadableListContent、HostDirectoryBrowserPanel）
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Wave3CompositeAndBTemplateTest {

    private val bootstrap = DesignSystemFakeBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    private class ProbeCompositeRenderer(
        private val tagPrefix: String,
        val recordedCalls: MutableSet<String> = linkedSetOf(),
    ) : MioCompositeRenderer {
        @Composable
        private fun mark(slot: String) {
            recordedCalls += slot
            Text("$tagPrefix:$slot", modifier = Modifier.testTag("${tagPrefix}_$slot"))
        }

        @Composable
        override fun SnackbarHost(state: AppSnackbarState, modifier: Modifier, placement: AppSnackbarPlacement) =
            mark("SnackbarHost")

        @Composable
        override fun CompactTextField(
            value: String, onValueChange: (String) -> Unit, placeholder: String,
            modifier: Modifier, monospace: Boolean, onFocus: () -> Unit,
        ) = mark("CompactTextField")

        @Composable
        override fun EntityCard(
            title: String, onClick: () -> Unit, modifier: Modifier, titleModifier: Modifier,
            subtitle: String?, badge: String?, iconType: BrandIconType?, iconImage: String?,
            iconModifier: Modifier, leading: (@Composable () -> Unit)?, trailing: (@Composable () -> Unit)?,
            onMore: (() -> Unit)?, moreContentDescription: String?, selected: Boolean,
            grouped: Boolean, isFirst: Boolean, isLast: Boolean,
            onLongClick: (() -> Unit)?, scrollableTitle: Boolean,
        ) = mark("EntityCard:$title")

        @Composable
        override fun EntityOptionRow(
            name: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier,
            subtitle: String?, icon: EntityIconSpec?, subtitleMaxLines: Int,
        ) = mark("EntityOptionRow")

        @Composable
        override fun EntitySelectCircle(
            selected: Boolean, unselectedIcon: ImageVector, contentDescription: String,
            onSelect: () -> Unit, modifier: Modifier, loading: Boolean, enabled: Boolean,
        ) = mark("EntitySelectCircle")

        @Composable
        override fun EntityIcon(
            name: String, modifier: Modifier, image: String?, type: BrandIconType?,
            style: EntityIconStyle, contentDescription: String?,
        ) = mark("EntityIcon")

        @Composable
        override fun SettingsEntryItem(
            icon: ImageVector, headline: String, supporting: String, modifier: Modifier,
        ) = mark("SettingsEntryItem")

        @Composable
        override fun ConfirmDialog(
            title: String, message: String, confirmLabel: String, onDismiss: () -> Unit,
            onConfirm: () -> Unit, confirmColor: Color,
        ) = mark("ConfirmDialog:$title")

        @Composable
        override fun TextInputDialog(
            title: String, value: String, onValueChange: (String) -> Unit, confirmLabel: String,
            onConfirm: () -> Unit, onDismiss: () -> Unit, label: String?, placeholder: String?,
            confirmEnabled: Boolean, keyboardType: KeyboardType, isError: Boolean, supportingText: String?,
        ) = mark("TextInputDialog")

        @Composable
        override fun SingleOptionPickerDialog(
            title: String, options: List<OptionPickerItem>, selectedId: String?,
            onSelect: (String) -> Unit, onDismiss: () -> Unit, selectedIds: Set<String>?,
        ) = mark("SingleOptionPickerDialog")

        @Composable
        override fun WheelSheet(
            title: String, entries: List<String>, initialIndex: Int,
            onConfirm: (Int) -> Unit, onDismiss: () -> Unit,
        ) = mark("WheelSheet")

        @Composable
        override fun EntityActionSheet(
            title: String, actions: List<SheetAction>, onDismiss: () -> Unit,
            avatarText: String?, avatarImage: String?, onAvatarClick: (() -> Unit)?,
        ) = mark("EntityActionSheet")

        @Composable
        override fun SwipeDeleteCard(
            onDelete: () -> Unit, modifier: Modifier, secondaryAction: SwipeCardAction?,
            deleteContentDescription: String?, cancelContentDescription: String?, content: @Composable () -> Unit,
        ) = mark("SwipeDeleteCard")

        @Composable
        override fun AnchoredMenuPanel(
            expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier,
            hazeState: HazeState?, fixedHeight: Boolean, content: @Composable ColumnScope.() -> Unit,
        ) = mark("AnchoredMenuPanel")

        @Composable
        override fun AppPopover(
            expanded: Boolean, onDismiss: () -> Unit, modifier: Modifier,
            alignment: Alignment?, offset: IntOffset, interceptOutsideTouch: Boolean,
            content: @Composable BoxScope.() -> Unit,
        ) = mark("AppPopover")

        @Composable
        override fun MorphPopup(
            expanded: Boolean, onDismiss: () -> Unit, modifier: Modifier,
            alignment: MorphPopupAlignment, preferAbove: Boolean, hideAnchorWhileOpen: Boolean,
            cornerRadius: Dp, maxWidth: Dp, intrinsicWidth: Boolean, animateSizeChanges: Boolean,
            surfaceStyle: SurfaceStyle?, hazeState: HazeState?, anchorRectOverride: Rect?,
            anchor: @Composable () -> Unit, menuContent: @Composable ColumnScope.() -> Unit,
        ) = mark("MorphPopup")

        @Composable
        override fun Badge(
            text: String, modifier: Modifier, pill: Boolean, banner: Boolean,
            actionLabel: String?, onAction: (() -> Unit)?,
        ) = mark(if (banner) "BadgeBanner:$text" else "Badge:$text")

        @Composable
        override fun CornerCountBadge(count: Int, modifier: Modifier, color: Color) =
            mark("CornerCountBadge")

        @Composable
        override fun ShimmerBox(modifier: Modifier, shape: Shape?) =
            mark("ShimmerBox")

        @Composable
        override fun EntityCardSkeletonList(
            modifier: Modifier, count: Int, grouped: Boolean, showSubtitle: Boolean,
            scrollable: Boolean, contentPadding: PaddingValues,
        ) = mark("EntityCardSkeletonList")

        @Composable
        override fun CardGroupSkeleton(modifier: Modifier, groups: Int, rowsPerGroup: Int) =
            mark("CardGroupSkeleton")

        @Composable
        override fun DetailSection(
            title: String, actionLabel: String?, onAction: () -> Unit,
            content: @Composable ColumnScope.() -> Unit,
        ) = mark("DetailSection")

        @Composable
        override fun InsetCapsule(modifier: Modifier, content: @Composable RowScope.() -> Unit) =
            mark("InsetCapsule")

        @OptIn(ExperimentalMaterial3Api::class)
        @Composable
        override fun DatePickerDialog(
            onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier,
            dismissButton: (@Composable () -> Unit)?, shape: Shape?, properties: DialogProperties,
            content: @Composable ColumnScope.() -> Unit,
        ) = mark("DatePickerDialog")

        @OptIn(ExperimentalMaterial3Api::class)
        @Composable
        override fun TimePickerDialog(
            state: TimePickerState, onDismissRequest: () -> Unit, onConfirm: (Int, Int) -> Unit,
            modifier: Modifier, title: String?, confirmText: String?, dismissText: String?,
            shape: Shape?, properties: DialogProperties,
        ) = mark("TimePickerDialog")

        @Composable
        override fun StyleTuningPanel(
            schema: StyleTuningSchema, values: Map<String, StyleTuningValue>,
            onValueChange: (String, StyleTuningValue) -> Unit, onReset: () -> Unit,
            modifier: Modifier, title: String,
        ) = mark("StyleTuningPanel")
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun t1_all26CompositeSlotsAndBTemplatesDispatchToCustomCompositeRendererWithoutBypass() {
        val probe = ProbeCompositeRenderer("CUSTOM")
        val customPack = DesignSystemTestFixtures.fakeClassicPack.copy(
            id = "t1_custom_composite_pack",
            compositeRenderer = probe,
        )
        StylePackRegistry.register(customPack)
        try {
            val sampleModel = ModelInfo(
                id = "m-1", wireId = "gpt-5", name = "GPT-5 Probe",
                providerId = "p-1", providerName = "OpenAI",
            )
            compose.setContent {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(colorMode = ColorMode.Light),
                    effectSettings = EffectSettings(styleKitId = customPack.id),
                    isDark = false,
                ) {
                    val icon = LocalMioIconPack.current.resolve(MioIconKey.SettingsModel)
                    val snackState = remember { AppSnackbarState().apply { show("Notice", AppSnackbarType.Success) } }
                    val dateState = rememberDatePickerState()
                    val timeState = rememberTimePickerState()
                    Column {
                        AppSnackbarHost(state = snackState)
                        CompactTextField(value = "", onValueChange = {}, placeholder = "p")
                        EntityCard(title = "DirectEntity", onClick = {})
                        ModelCard(model = sampleModel, onClick = {})
                        EntityOptionRow(name = "Opt", selected = false, onClick = {})
                        EntitySelectCircle(selected = false, unselectedIcon = icon, contentDescription = "s", onSelect = {})
                        EntityIcon(name = "Mio")
                        CardGroup {
                            settingsEntryItem(
                                onClick = {},
                                icon = icon,
                                headlineRes = android.R.string.ok,
                                supportingRes = android.R.string.cancel,
                            )
                        }
                        ConfirmDialog(title = "Confirm1", message = "m", confirmLabel = "ok", onDismiss = {}, onConfirm = {})
                        ConfirmDeleteDialog(title = "Delete1", message = "m", onDismiss = {}, onConfirm = {})
                        TextInputDialog(
                            title = "In", value = "", onValueChange = {}, confirmLabel = "ok",
                            onConfirm = {}, onDismiss = {},
                        )
                        SingleOptionPickerDialog(
                            title = "Pick", options = emptyList(), selectedId = null,
                            onSelect = {}, onDismiss = {},
                        )
                        WheelSheet(title = "Wheel", entries = listOf("A"), initialIndex = 0, onConfirm = {}, onDismiss = {})
                        EntityActionSheet(title = "Act", actions = emptyList(), onDismiss = {})
                        SwipeDeleteCard(onDelete = {}) { Text("row") }
                        AnchoredMenuPanel(expanded = true, onDismissRequest = {}) { Text("raw") }
                        ModelSelectMenu(
                            models = listOf(sampleModel),
                            currentModelId = "m-1",
                            onSelect = {},
                            onDismissRequest = {},
                            expanded = true,
                        )
                        AppPopover(expanded = false, onDismiss = {}) { Text("pop") }
                        MorphPopup(expanded = false, onDismiss = {}, anchor = { Text("a") }) { Text("m") }
                        MioBadge(text = "TAG")
                        Box { CornerCountBadge(count = 3) }
                        ShimmerBox()
                        LoadableListContent(
                            loaded = false,
                            isEmpty = true,
                            emptyText = "Empty",
                            graceMillis = 0L,
                        ) { Text("Never") }
                        CardGroupSkeleton()
                        SheetDetailSection(title = "Sec") { Text("body") }
                        MioInsetCapsule { Text("cap") }
                        ModelCapsule(modelName = "GPT-5", noneText = "None")
                        WideCapsule(text = "Wide", noneText = "None")
                        MioDatePickerDialog(state = dateState, onDismissRequest = {}, onConfirm = {})
                        MioTimePickerDialog(state = timeState, onDismissRequest = {}, onConfirm = { _, _ -> })
                        StyleTuningPanel(
                            schema = StyleTuningSchema.Empty,
                            values = emptyMap(),
                            onValueChange = { _, _ -> },
                            onReset = {},
                        )
                    }
                }
            }
            compose.waitForIdle()

            val expectedCalls = setOf(
                "SnackbarHost",
                "CompactTextField",
                "EntityCard:DirectEntity",
                "EntityCard:GPT-5 Probe",
                "EntityOptionRow",
                "EntitySelectCircle",
                "EntityIcon",
                "SettingsEntryItem",
                "ConfirmDialog:Confirm1",
                "ConfirmDialog:Delete1",
                "TextInputDialog",
                "SingleOptionPickerDialog",
                "WheelSheet",
                "EntityActionSheet",
                "SwipeDeleteCard",
                "AnchoredMenuPanel",
                "AppPopover",
                "MorphPopup",
                "Badge:TAG",
                "CornerCountBadge",
                "ShimmerBox",
                "EntityCardSkeletonList",
                "CardGroupSkeleton",
                "DetailSection",
                "InsetCapsule",
                "DatePickerDialog",
                "TimePickerDialog",
                "StyleTuningPanel",
            )
            val missing = expectedCalls - probe.recordedCalls
            assertTrue("Missing custom MioCompositeRenderer dispatches: $missing", missing.isEmpty())
            assertTrue(
                "ModelSelectMenu must dispatch through AnchoredMenuPanel without falling back to default menu text",
                compose.onAllNodesWithText("GPT-5 Probe").fetchSemanticsNodes().isEmpty(),
            )
        } finally {
            StylePackRegistry.unregister(customPack.id)
        }
    }

    @Test
    fun t2_hotSwitchStylePackSwitchesCompositeRendererLiveWithoutStaleCache() {
        val packA = DesignSystemTestFixtures.fakeClassicPack.copy(
            id = "t2_composite_pack_a",
            compositeRenderer = ProbeCompositeRenderer("PACK_A"),
        )
        val packB = DesignSystemTestFixtures.fakeClassicPack.copy(
            id = "t2_composite_pack_b",
            compositeRenderer = ProbeCompositeRenderer("PACK_B"),
        )
        StylePackRegistry.register(packA)
        StylePackRegistry.register(packB)
        try {
            var activeId by mutableStateOf(packA.id)
            compose.setContent {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(colorMode = ColorMode.Light),
                    effectSettings = EffectSettings(styleKitId = activeId),
                    isDark = false,
                ) {
                    val snackState = remember { AppSnackbarState() }
                    Column {
                        EntityCard(title = "Card", onClick = {})
                        MioBadge(text = "New")
                        AppSnackbarHost(state = snackState)
                        ModelCapsule(modelName = "Claude", noneText = "None")
                    }
                }
            }
            compose.waitForIdle()
            compose.onNodeWithText("PACK_A:EntityCard:Card").assertIsDisplayed()
            compose.onNodeWithText("PACK_A:Badge:New").assertIsDisplayed()
            compose.onNodeWithText("PACK_A:SnackbarHost").assertIsDisplayed()
            compose.onNodeWithText("PACK_A:InsetCapsule").assertIsDisplayed()

            compose.runOnIdle { activeId = packB.id }
            compose.waitForIdle()
            compose.onNodeWithText("PACK_B:EntityCard:Card").assertIsDisplayed()
            compose.onNodeWithText("PACK_B:Badge:New").assertIsDisplayed()
            compose.onNodeWithText("PACK_B:SnackbarHost").assertIsDisplayed()
            compose.onNodeWithText("PACK_B:InsetCapsule").assertIsDisplayed()
            assertTrue(compose.onAllNodesWithText("PACK_A:EntityCard:Card").fetchSemanticsNodes().isEmpty())
        } finally {
            StylePackRegistry.unregister(packA.id)
            StylePackRegistry.unregister(packB.id)
        }
    }

    @Test
    fun t3_mioCompositeRendererHasZeroPropertiesZeroNonUnitMethodsAndExact26Slots() {
        val methods = MioCompositeRenderer::class.java.declaredMethods
            .filterNot { it.isSynthetic || it.name.endsWith("\$default") }
        val nonUnit = methods
            .filter { it.returnType != Void.TYPE }
            .map { "${it.name}:${it.returnType.simpleName}" }
        assertTrue(
            "MioCompositeRenderer must declare ZERO properties or non-Unit methods, found: $nonUnit",
            nonUnit.isEmpty(),
        )
        val expectedSlots = setOf(
            "SnackbarHost",
            "CompactTextField",
            "EntityCard",
            "EntityOptionRow",
            "EntitySelectCircle",
            "EntityIcon",
            "SettingsEntryItem",
            "ConfirmDialog",
            "TextInputDialog",
            "SingleOptionPickerDialog",
            "WheelSheet",
            "EntityActionSheet",
            "SwipeDeleteCard",
            "AnchoredMenuPanel",
            "AppPopover",
            "MorphPopup",
            "Badge",
            "CornerCountBadge",
            "ShimmerBox",
            "EntityCardSkeletonList",
            "CardGroupSkeleton",
            "DetailSection",
            "InsetCapsule",
            "DatePickerDialog",
            "TimePickerDialog",
            "StyleTuningPanel",
        )
        assertEquals(expectedSlots, methods.map { it.name.substringBefore('-') }.toSet())
        org.junit.Assert.assertThrows(ClassNotFoundException::class.java) {
            Class.forName("com.mine.mio.core.designsystem.theme.style.DefaultCompositeRenderer")
        }
    }

    @Test
    fun t4_purifiedBTemplatesPreserveFullInteractiveBehaviorInRobolectric() {
        var selectedModelId by mutableStateOf("m1")
        var deselectedCount = 0
        var cardClicks = 0
        var cardLongClicks = 0
        var loaded by mutableStateOf(false)
        var listEmpty by mutableStateOf(true)
        var browsedPath = ""
        var clickedFile = ""

        val models = listOf(
            ModelInfo(id = "m1", wireId = "gpt-4o", name = "GPT-4o", providerId = "p1", providerName = "OpenAI"),
            ModelInfo(id = "m2", wireId = "claude-4", name = "Claude 4", providerId = "p2", providerName = "Anthropic"),
        )
        compose.setContent {
            MioTheme {
                Column {
                    ModelSelectMenu(
                        models = models,
                        currentModelId = selectedModelId,
                        onSelect = { selectedModelId = it },
                        onDismissRequest = {},
                        expanded = true,
                        onDeselect = { deselectedCount += 1 },
                    )
                    ModelCard(
                        model = models[0],
                        selected = true,
                        onClick = { cardClicks += 1 },
                        onLongClick = { cardLongClicks += 1 },
                        modifier = Modifier.testTag("t4_model_card"),
                    )
                    LoadableListContent(
                        loaded = loaded,
                        isEmpty = listEmpty,
                        emptyText = "暂无列表项",
                        graceMillis = 0L,
                    ) {
                        Text("已加载条目")
                    }
                    HostDirectoryBrowserPanel(
                        title = "工作目录",
                        loaded = true,
                        loading = false,
                        creating = false,
                        roots = HostDirectoryRoots(
                            osName = "Linux",
                            defaultPath = "/work",
                            roots = listOf(
                                HostDirectoryRoot("r1", "工作区", "/work", isDefault = true),
                                HostDirectoryRoot("r2", "文档", "/docs"),
                            ),
                            hostAccessGranted = true,
                        ),
                        listing = HostDirectoryListing(
                            currentPath = "/work",
                            entries = listOf(
                                HostDirectoryEntry("app", "/work/app", isDirectory = true, hasProjectInstructions = true),
                                HostDirectoryEntry("notes.md", "/work/notes.md", isDirectory = false, sizeBytes = 1024),
                            ),
                        ),
                        errorText = null,
                        onBrowse = { browsedPath = it },
                        onRefresh = {},
                        onCreateDirectory = { _, _ -> },
                        onFileClick = { clickedFile = it.name },
                    )
                }
            }
        }
        compose.waitForIdle()

        // ModelSelectMenu select + long-press deselect
        compose.onNodeWithText("Claude 4").performClick()
        compose.waitForIdle()
        assertEquals("m2", selectedModelId)
        compose.onNodeWithText("Claude 4").performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals(1, deselectedCount)

        // ModelCard click + longClick
        compose.onNodeWithTag("t4_model_card").performClick()
        compose.onNodeWithTag("t4_model_card").performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals(1, cardClicks)
        assertEquals(1, cardLongClicks)

        // LoadableListContent 3-state transitions: skeleton -> empty -> content
        compose.onNodeWithTag(LOADABLE_SKELETON_TAG).assertIsDisplayed()
        compose.runOnIdle { loaded = true; listEmpty = true }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithTag(LOADABLE_SKELETON_TAG).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("暂无列表项").assertIsDisplayed()
        compose.runOnIdle { listEmpty = false }
        compose.waitForIdle()
        compose.onNodeWithText("已加载条目").assertIsDisplayed()

        // HostDirectoryBrowserPanel directory navigation + file click + root switcher + project badge
        compose.onNodeWithText("app").performClick()
        compose.onNodeWithText("notes.md").performClick()
        compose.waitForIdle()
        assertEquals("/work/app", browsedPath)
        assertEquals("notes.md", clickedFile)
        compose.onNodeWithText("文档").performClick()
        compose.waitForIdle()
        assertEquals("/docs", browsedPath)
    }

    @Test
    fun t4_remoteHostPermissionBannerAndMioBadgeForwardBannerTrueToCompositeRenderer() {
        val multiLineHint = "远端宿主机未授予完整存储权限。\n请在远端桌面端设置中开启目录访问后重试。"
        val directBanner = "直接横幅测试文案"
        val recordedBadges = mutableListOf<Triple<String, Boolean, String?>>()
        val spyComposite = object : TestCompositeRenderer() {
            @Composable
            override fun Badge(
                text: String,
                modifier: Modifier,
                pill: Boolean,
                banner: Boolean,
                actionLabel: String?,
                onAction: (() -> Unit)?,
            ) {
                recordedBadges += Triple(text, banner, actionLabel)
                Text(text = text, modifier = modifier)
            }
        }
        val customPack = DesignSystemTestFixtures.fakeClassicPack.copy(
            id = "t4_banner_probe_pack",
            compositeRenderer = spyComposite,
        )
        StylePackRegistry.register(customPack)
        try {
            compose.setContent {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(colorMode = ColorMode.Light),
                    effectSettings = EffectSettings(styleKitId = customPack.id),
                    isDark = false,
                ) {
                    Column {
                        MioBadge(text = directBanner, banner = true)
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
            compose.waitForIdle()

            assertTrue(
                "MioBadge(banner=true) must forward banner=true to compositeRenderer.Badge, got: $recordedBadges",
                Triple(directBanner, true, null) in recordedBadges,
            )
            assertTrue(
                "HostStoragePermissionBanner must forward banner=true with actionLabel=null when onGrant==null, got: $recordedBadges",
                Triple(multiLineHint, true, null) in recordedBadges,
            )
        } finally {
            StylePackRegistry.unregister(customPack.id)
        }
    }
}
