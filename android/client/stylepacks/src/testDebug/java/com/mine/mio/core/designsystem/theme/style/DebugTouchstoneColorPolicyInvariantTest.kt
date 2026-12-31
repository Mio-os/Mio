package com.mine.mio.core.designsystem.theme.style

import androidx.compose.ui.graphics.Color
import com.mine.mio.core.color.resolveBuiltInInkPack
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.InkFill
import com.mine.mio.core.designsystem.theme.InkPackId
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevBrutalistPack
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevEinkPack
import com.mine.mio.core.model.StyleTuningValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Task A2 前置测试题 T-A08（仅 Debug 变体编译，遵守 S7b 隔离）：
 * 验证 `DevBrutalistPack` 与 `DevEinkPack` 严格满足 `ColorPolicy.Locked` 强不变量——
 * 两组完全相反的 `BaseColorInput`（种子 `#FF0000` + 正常扩展色 vs 种子 `#0000FF` + 全洋红变异扩展色/全青色变异代码高亮）
 * 产出的 48 槽 `colorScheme`、68 槽 `extendColors`、15 槽 `codeHighlightColors`、8 槽 `textColors`、全部 `namedColors`
 * 必须逐槽完全相等；且 `DevEinkPack` 全槽严格满足 `R == G == B`。
 */
class DebugTouchstoneColorPolicyInvariantTest {

    @get:Rule
    val bootstrap = StylePacksTestBootstrapRule()

    @Test
    fun tA08_devBrutalistAndDevEinkOutputsAreStrictlyInvariantAcrossOppositeBaseColorInputs() {
        assertEquals(ColorPolicy.Locked, DevBrutalistPack.colorPolicy)
        assertEquals(ColorPolicy.Locked, DevEinkPack.colorPolicy)

        val cases = listOf(
            Triple(DevBrutalistPack, emptyMap<String, StyleTuningValue>(), "brutalist/default"),
            Triple(DevEinkPack, mapOf("contrast_boost" to StyleTuningValue.BoolVal(true)), "eink/boost=true"),
            Triple(DevEinkPack, mapOf("contrast_boost" to StyleTuningValue.BoolVal(false)), "eink/boost=false"),
        )

        for ((pack, tuning, variant) in cases) {
            for (isDark in listOf(false, true)) {
                val label = "$variant/dark=$isDark"
                val inputA = buildMcuSeedBaseColorInput(
                    seedArgb = 0xFFFF0000L,
                    isDark = isDark,
                    inkOverride = resolveBuiltInInkPack(InkPackId.STANDARD),
                )
                val inputB = buildMcuSeedBaseColorInput(
                    seedArgb = 0xFF0000FFL,
                    isDark = isDark,
                    textColorsOverride = uniformTextColors(Color.Yellow),
                    extendOverride = uniformExtendColors(Color.Magenta),
                    codeHighlightOverride = uniformCodeHighlightColors(Color.Cyan),
                    flowOverride = uniformFlowColors(Color.Magenta),
                    inkOverride = resolveBuiltInInkPack(InkPackId.SUNSET_SILK),
                )

                val outA = StyleResolver.resolve(pack, tuning, inputA, allowGlass = true).colors
                val outB = StyleResolver.resolve(pack, tuning, inputB, allowGlass = true).colors

                // 48 槽 ColorScheme 逐值完全相等（严禁 ColorScheme 引用 assertEquals）
                assertColorSchemesEqualByValue("$label Locked invariant", outA.colorScheme, outB.colorScheme)

                // 68 槽 ExtendColors 逐值完全相等
                val extA = allExtendColorNamedSlots(outA.extendColors)
                val extB = allExtendColorNamedSlots(outB.extendColors)
                assertEquals(68, extA.size)
                for (i in extA.indices) {
                    assertEquals(
                        "$label Locked ExtendColors.${extA[i].first} must not depend on BaseColorInput",
                        extA[i].second,
                        extB[i].second,
                    )
                }

                // 15 槽 CodeHighlightColors 逐值完全相等
                val codeA = allCodeHighlightNamedSlots(outA.codeHighlightColors)
                val codeB = allCodeHighlightNamedSlots(outB.codeHighlightColors)
                assertEquals(15, codeA.size)
                for (i in codeA.indices) {
                    assertEquals(
                        "$label Locked CodeHighlightColors.${codeA[i].first} must not depend on BaseColorInput",
                        codeA[i].second,
                        codeB[i].second,
                    )
                }

                // 8 槽 AppTextColors 逐值完全相等
                val textA = allAppTextNamedSlots(outA.textColors)
                val textB = allAppTextNamedSlots(outB.textColors)
                assertEquals(8, textA.size)
                for (i in textA.indices) {
                    assertEquals(
                        "$label Locked AppTextColors.${textA[i].first} must not depend on BaseColorInput",
                        textA[i].second,
                        textB[i].second,
                    )
                }

                // 5 槽 BaseFlowColors 逐值完全相等
                val flowA = allFlowNamedSlots(outA.flow)
                val flowB = allFlowNamedSlots(outB.flow)
                assertEquals(5, flowA.size)
                for (i in flowA.indices) {
                    assertEquals(
                        "$label Locked BaseFlowColors.${flowA[i].first} must not depend on BaseColorInput",
                        flowA[i].second,
                        flowB[i].second,
                    )
                }

                // 4 槽 ResolvedInkColors 逐值完全相等且强制纯色不受外部渐变墨水包穿透
                val inkA = allInkNamedSlots(outA.ink)
                val inkB = allInkNamedSlots(outB.ink)
                assertEquals(4, inkA.size)
                for (i in inkA.indices) {
                    assertTrue("$label Locked ink.${inkA[i].first} must remain Solid", inkA[i].second is InkFill.Solid)
                    assertEquals(
                        "$label Locked ResolvedInkColors.${inkA[i].first} must not depend on BaseColorInput",
                        inkA[i].second,
                        inkB[i].second,
                    )
                }

                // 全部 namedColors 逐键完全相等
                assertEquals("$label Locked namedColors must not depend on BaseColorInput", outA.namedColors, outB.namedColors)

                // DevEinkPack 额外强不变量：全 148 槽严格满足 R == G == B
                if (pack.id == DevEinkPack.id) {
                    for ((slot, color) in allColorSchemeNamedSlots(outA.colorScheme)) {
                        assertExactPureGrayscale("$label ColorScheme.$slot", color)
                    }
                    for ((slot, color) in extA) {
                        assertExactPureGrayscale("$label ExtendColors.$slot", color)
                    }
                    for ((slot, color) in codeA) {
                        assertExactPureGrayscale("$label CodeHighlightColors.$slot", color)
                    }
                    for ((slot, color) in textA) {
                        assertExactPureGrayscale("$label AppTextColors.$slot", color)
                    }
                    for ((slot, color) in flowA) {
                        assertExactPureGrayscale("$label BaseFlowColors.$slot", color)
                    }
                    for ((slot, fill) in inkA) {
                        assertExactPureGrayscale("$label ResolvedInkColors.$slot", (fill as InkFill.Solid).color)
                    }
                    for ((key, color) in outA.namedColors) {
                        assertExactPureGrayscale("$label namedColors[$key]", color)
                    }
                }
            }
        }
    }

    private fun assertExactPureGrayscale(tag: String, color: Color) {
        assertTrue(
            "$tag must satisfy exact R == G == B, got $color",
            color.red == color.green && color.green == color.blue,
        )
    }
}
