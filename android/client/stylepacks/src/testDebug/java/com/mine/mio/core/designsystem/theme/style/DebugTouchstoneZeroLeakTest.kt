package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.MioButton
import com.mine.mio.core.designsystem.component.MioCheckbox
import com.mine.mio.core.designsystem.component.MioChip
import com.mine.mio.core.designsystem.component.MioFilledIconButton
import com.mine.mio.core.designsystem.component.MioFilledTonalIconButton
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.MioOutlinedIconButton
import com.mine.mio.core.designsystem.component.MioRadioButton
import com.mine.mio.core.designsystem.component.MioSlider
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.SegmentedChoiceRow
import com.mine.mio.core.designsystem.component.SegmentedMultiChoiceRow
import com.mine.mio.core.designsystem.component.ValuePill
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.style.packs.debug.DebugStylePackController
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevBrutalistPack
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevEinkPack
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.ThemeSettings
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DebugTouchstoneZeroLeakTest {

    private val bootstrap = StylePacksTestBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Before
    fun resetRegistryBefore() = DebugStylePackController.setEnabled(false)

    @After
    fun resetRegistryAfter() = DebugStylePackController.setEnabled(false)

    @Test
    fun touchstoneControlRenderersOverrideAllInteractivePrimitivesWithoutDefaultM3Fallback() {
        DebugStylePackController.setEnabled(true)

        val requiredOverrides = listOf(
            "TextButton",
            "IconButton",
            "FilledIconButton",
            "FilledTonalIconButton",
            "OutlinedIconButton",
            "Checkbox",
            "RadioButton",
            "Chip",
            "Slider",
            "SingleChoiceSegmented",
            "MultiChoiceSegmented",
            "ListItem",
            "SheetDragHandle",
            "ValuePill",
        )

        val touchstones = listOf(DevBrutalistPack, DevEinkPack)
        for (pack in touchstones) {
            val declaredMethodNames = pack.controlRenderer.javaClass.declaredMethods
                .filterNot { it.isSynthetic || it.name.endsWith("\$default") }
                .map { it.name }
                .toSet()
            val perPackRequired = if (pack == DevEinkPack) {
                requiredOverrides + listOf("LoadingIndicator", "CircularProgressIndicator")
            } else {
                requiredOverrides
            }
            for (methodName in perPackRequired) {
                assertTrue(
                    "T09: ${pack.id} controlRenderer must override $methodName (no M3 default rounded leak; declared=$declaredMethodNames)",
                    declaredMethodNames.any { it == methodName || it.startsWith("$methodName-") },
                )
            }
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h1400dp-xhdpi")
    fun touchstoneOverriddenControlsRenderAndMutateStateInBothPacks() {
        DebugStylePackController.setEnabled(true)

        var activePackId by mutableStateOf(DevBrutalistPack.id)
        var textButtonClicks = 0
        var iconButtonClicks = 0
        var filledIconClicks = 0
        var tonalIconClicks = 0
        var outlinedIconClicks = 0
        var checkboxChecked by mutableStateOf(false)
        var radioSelected by mutableStateOf(false)
        var chipSelected by mutableStateOf(false)
        var sliderValue by mutableFloatStateOf(0.5f)
        var singleSelected by mutableStateOf("A")
        var multiSelected by mutableStateOf(setOf("X"))
        var listItemClicks = 0

        compose.setContent {
            ProvideMioStyleHost(
                themeSettings = ThemeSettings(colorMode = ColorMode.Light),
                effectSettings = EffectSettings(styleKitId = activePackId),
                isDark = false,
            ) {
                val renderer = LocalMioStyleKit.current.controlRenderer
                val checkIcon = LocalMioIconPack.current.resolve(MioIconKey.Check)
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MioTextButton(onClick = { textButtonClicks++ }, modifier = Modifier.testTag("ts_text_btn")) {
                        Text("TextBtn")
                    }
                    MioIconButton(onClick = { iconButtonClicks++ }, modifier = Modifier.testTag("ts_icon_btn")) {
                        Icon(checkIcon, contentDescription = "IconBtn")
                    }
                    MioFilledIconButton(onClick = { filledIconClicks++ }, modifier = Modifier.testTag("ts_filled_icon_btn")) {
                        Icon(checkIcon, contentDescription = "FilledIconBtn")
                    }
                    MioFilledTonalIconButton(onClick = { tonalIconClicks++ }, modifier = Modifier.testTag("ts_tonal_icon_btn")) {
                        Icon(checkIcon, contentDescription = "TonalIconBtn")
                    }
                    MioOutlinedIconButton(onClick = { outlinedIconClicks++ }, modifier = Modifier.testTag("ts_outlined_icon_btn")) {
                        Icon(checkIcon, contentDescription = "OutlinedIconBtn")
                    }
                    MioCheckbox(
                        checked = checkboxChecked,
                        onCheckedChange = { checkboxChecked = it },
                        modifier = Modifier.testTag("ts_checkbox"),
                    )
                    MioRadioButton(
                        selected = radioSelected,
                        onClick = { radioSelected = !radioSelected },
                        modifier = Modifier.testTag("ts_radio"),
                    )
                    MioChip(
                        selected = chipSelected,
                        onClick = { chipSelected = !chipSelected },
                        label = { Text("Chip") },
                        modifier = Modifier.testTag("ts_chip"),
                    )
                    MioSlider(
                        value = sliderValue,
                        onValueChange = { sliderValue = it },
                        modifier = Modifier.testTag("ts_slider"),
                    )
                    SegmentedChoiceRow(
                        options = listOf("A", "B"),
                        selected = singleSelected,
                        onSelect = { singleSelected = it },
                        label = { it },
                    )
                    SegmentedMultiChoiceRow(
                        options = listOf("X", "Y"),
                        selected = multiSelected,
                        onToggle = { item, on ->
                            multiSelected = if (on) multiSelected + item else multiSelected - item
                        },
                        label = { it },
                    )
                    renderer.ListItem(
                        headlineContent = { Text("TouchstoneListItem") },
                        modifier = Modifier
                            .clickable { listItemClicks++ }
                            .testTag("ts_list_item"),
                    )
                    ValuePill(text = "ZeroLeak", modifier = Modifier.testTag("ts_value_pill"))
                }
            }
        }

        val packSequence = listOf(DevBrutalistPack.id, DevEinkPack.id)
        packSequence.forEachIndexed { index, packId ->
            compose.runOnIdle { activePackId = packId }
            compose.waitForIdle()

            compose.onNodeWithTag("ts_text_btn").performScrollTo().performClick()
            compose.onNodeWithTag("ts_icon_btn").performScrollTo().performClick()
            compose.onNodeWithTag("ts_filled_icon_btn").performScrollTo().performClick()
            compose.onNodeWithTag("ts_tonal_icon_btn").performScrollTo().performClick()
            compose.onNodeWithTag("ts_outlined_icon_btn").performScrollTo().performClick()
            compose.onNodeWithTag("ts_checkbox").performScrollTo().performClick()
            compose.onNodeWithTag("ts_radio").performScrollTo().performClick()
            compose.onNodeWithTag("ts_chip").performScrollTo().performClick()
            compose.onNodeWithTag("ts_slider").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText(if (index == 0) "B" else "A").performScrollTo().performClick()
            compose.onNodeWithText("Y").performScrollTo().performClick()
            compose.onNodeWithTag("ts_list_item").performScrollTo().performClick()
            compose.onNodeWithTag("ts_value_pill").performScrollTo().assertIsDisplayed()
            compose.waitForIdle()

            val expectedCount = index + 1
            assertEquals("[$packId] TextButton click", expectedCount, textButtonClicks)
            assertEquals("[$packId] IconButton click", expectedCount, iconButtonClicks)
            assertEquals("[$packId] FilledIconButton click", expectedCount, filledIconClicks)
            assertEquals("[$packId] FilledTonalIconButton click", expectedCount, tonalIconClicks)
            assertEquals("[$packId] OutlinedIconButton click", expectedCount, outlinedIconClicks)
            assertEquals("[$packId] ListItem click", expectedCount, listItemClicks)
            assertEquals("[$packId] Checkbox toggled", index % 2 == 0, checkboxChecked)
            assertEquals("[$packId] Radio toggled", index % 2 == 0, radioSelected)
            assertEquals("[$packId] Chip toggled", index % 2 == 0, chipSelected)
            assertEquals("[$packId] SingleChoiceSegmented", if (index == 0) "B" else "A", singleSelected)
            assertEquals("[$packId] MultiChoiceSegmented", if (index == 0) setOf("X", "Y") else setOf("X"), multiSelected)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [36], qualifiers = "w412dp-h900dp-xhdpi")
    fun touchstoneControlsRenderSharpZeroDpCornersAndDevEinkIsStrictlyMonochrome() {
        DebugStylePackController.setEnabled(true)

        var activePackId by mutableStateOf(DevBrutalistPack.id)
        compose.setContent {
            ProvideMioStyleHost(
                themeSettings = ThemeSettings(themeId = "claude", colorMode = ColorMode.Light),
                effectSettings = EffectSettings(styleKitId = activePackId),
                isDark = false,
            ) {
                val checkIcon = LocalMioIconPack.current.resolve(MioIconKey.Check)
                Column(
                    modifier = Modifier.background(Color.Magenta).padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MioButton(onClick = {}, modifier = Modifier.testTag("px_btn")) { Text("Sharp") }
                    MioChip(selected = true, onClick = {}, label = { Text("Chip") }, modifier = Modifier.testTag("px_chip"))
                    MioFilledIconButton(onClick = {}, modifier = Modifier.size(44.dp).testTag("px_filled_icon")) {
                        Icon(checkIcon, contentDescription = null)
                    }
                    CardGroup(modifier = Modifier.testTag("px_group")) {
                        item(headlineContent = { Text("Row1") })
                        item(headlineContent = { Text("Row2") })
                    }
                }
            }
        }

        for (packId in listOf(DevBrutalistPack.id, DevEinkPack.id)) {
            compose.runOnIdle { activePackId = packId }
            compose.waitForIdle()

            listOf("px_btn", "px_chip", "px_filled_icon", "px_group").forEach { tag ->
                val pixels = compose.onNodeWithTag(tag).captureToImage().toPixelMap()
                val corner = pixels[1, 1]
                val isMagentaLeak = corner.red > 0.85f && corner.green < 0.15f && corner.blue > 0.85f
                assertFalse(
                    "[$packId] $tag corner [1,1] must be sharp 0dp RectangleShape (no Magenta rounded-corner leak), got $corner",
                    isMagentaLeak,
                )
                if (packId == DevEinkPack.id) {
                    for (y in 0 until pixels.height) {
                        for (x in 0 until pixels.width) {
                            val c = pixels[x, y]
                            assertTrue(
                                "[dev_eink] $tag pixel ($x,$y)=$c must be strictly monochrome grayscale",
                                abs(c.red - c.green) < 0.015f && abs(c.green - c.blue) < 0.015f,
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [36], qualifiers = "w412dp-h800dp-xhdpi")
    fun touchstoneCompactFullWidthFalseSegmentedRowMutatesStateAndFitsContent() {
        DebugStylePackController.setEnabled(true)
        var activePackId by mutableStateOf(DevBrutalistPack.id)
        var selected by mutableStateOf("A")

        compose.setContent {
            ProvideMioStyleHost(
                themeSettings = ThemeSettings(colorMode = ColorMode.Light),
                effectSettings = EffectSettings(styleKitId = activePackId),
                isDark = false,
            ) {
                Column(modifier = Modifier.width(300.dp).background(Color.Magenta).padding(8.dp)) {
                    SegmentedChoiceRow(
                        options = listOf("A", "B"),
                        selected = selected,
                        onSelect = { selected = it },
                        modifier = Modifier.testTag("ts_compact_segmented"),
                        fullWidth = false,
                        label = { it },
                    )
                }
            }
        }

        for (packId in listOf(DevBrutalistPack.id, DevEinkPack.id)) {
            compose.runOnIdle {
                activePackId = packId
                selected = "A"
            }
            compose.waitForIdle()
            val bounds = compose.onNodeWithTag("ts_compact_segmented").getUnclippedBoundsInRoot()
            assertTrue(
                "[$packId] fullWidth=false SegmentedChoiceRow must measure compactly (<240dp inside 300dp parent), got ${bounds.width}",
                bounds.width < 240.dp,
            )
            val pixels = compose.onNodeWithTag("ts_compact_segmented").captureToImage().toPixelMap()
            val corner = pixels[0, 0]
            val isMagentaLeak = corner.red > 0.85f && corner.green < 0.15f && corner.blue > 0.85f
            assertFalse("[$packId] fullWidth=false SegmentedChoiceRow must keep 0dp sharp corners, got $corner", isMagentaLeak)

            compose.onNodeWithText("B").performClick()
            compose.waitForIdle()
            assertEquals("[$packId] fullWidth=false click must update selection", "B", selected)
        }
    }
}
