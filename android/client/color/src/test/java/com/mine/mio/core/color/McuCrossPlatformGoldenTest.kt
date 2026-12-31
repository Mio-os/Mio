package com.mine.mio.core.color

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.mine.mio.core.designsystem.theme.InkFill
import com.mine.mio.core.designsystem.theme.InkPackId
import com.mine.mio.core.designsystem.theme.ThemeColorSlot
import com.mine.mio.core.designsystem.theme.resolveInkSlots
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.ThemeColorMode
import com.mine.mio.core.model.ThemeSpec
import com.mine.mio.core.model.ThemeVariant
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Wave 1 Task A2 前置测试题（T1, T2, T14 + Flow/Ink 同源基线校验）：
 * 锁定 V1–V11 十一组跨端 MCU 黄金测试向量（覆盖全部 9 种 Variant + 4 种 Spec/Fusion，11 × 2 × 48 = 1,056 槽）、
 * 5 套内置预设 480 槽、WCAG >= 3.0 `textColors.tertiary` 二分纠偏精确色值与 L1 Flow/Ink 基线同源契约。
 */
class McuCrossPlatformGoldenTest {

    private data class GoldenVector(
        val name: String,
        val colorMode: ThemeColorMode,
        val spec: ThemeSpec,
        val variant: ThemeVariant,
        val seeds: List<Long>,
        val contrastLevel: Double,
        val expectedLightHex: List<String>,
        val expectedDarkHex: List<String>,
    )

    private val vectors = listOf(
        GoldenVector(
            name = "V1",
            colorMode = ThemeColorMode.One,
            spec = ThemeSpec.Spec2021,
            variant = ThemeVariant.TonalSpot,
            seeds = listOf(0xFF6750A4L),
            contrastLevel = 0.0,
            expectedLightHex = "#65558F,#FFFFFF,#E9DDFF,#4D3D75,#CFBDFE,#625B71,#FFFFFF,#E8DEF8,#4A4458,#7E5260,#FFFFFF,#FFD9E3,#633B48,#FDF7FF,#1D1B20,#FDF7FF,#1D1B20,#E7E0EB,#49454E,#65558F,#322F35,#F5EFF7,#BA1A1A,#FFFFFF,#FFDAD6,#93000A,#7A757F,#CAC4CF,#000000,#FDF7FF,#DED8E0,#F2ECF4,#ECE6EE,#E6E0E9,#F8F2FA,#FFFFFF,#E9DDFF,#CFBDFE,#201047,#4D3D75,#E8DEF8,#CBC2DB,#1E192B,#4A4458,#FFD9E3,#EFB8C8,#31101D,#633B48".split(","),
            expectedDarkHex = "#CFBDFE,#36275D,#4D3D75,#E9DDFF,#65558F,#CBC2DB,#332D41,#4A4458,#E8DEF8,#EFB8C8,#4A2532,#633B48,#FFD9E3,#141218,#E6E0E9,#141218,#E6E0E9,#49454E,#CAC4CF,#CFBDFE,#E6E0E9,#322F35,#FFB4AB,#690005,#93000A,#FFDAD6,#948F99,#49454E,#000000,#3B383E,#141218,#211F24,#2B292F,#36343A,#1D1B20,#0F0D13,#E9DDFF,#CFBDFE,#201047,#4D3D75,#E8DEF8,#CBC2DB,#1E192B,#4A4458,#FFD9E3,#EFB8C8,#31101D,#633B48".split(","),
        ),
        GoldenVector(
            name = "V2",
            colorMode = ThemeColorMode.One,
            spec = ThemeSpec.Spec2025,
            variant = ThemeVariant.Expressive,
            seeds = listOf(0xFFB85434L),
            contrastLevel = 0.0,
            expectedLightHex = "#9C4529,#FFF7F5,#FFAD94,#6E2309,#FE906E,#426377,#F4F9FF,#C4E7FF,#345669,#006787,#F3FAFF,#5CCAFA,#004055,#FFF8F6,#51270F,#FFF8F6,#51270F,#FFDBCB,#865237,#9C4529,#1D0801,#BD9481,#AC3434,#FFF7F6,#F56965,#65000B,#A66D50,#E5A382,#000000,#FFF8F6,#FFD0BA,#FFEAE1,#FFE2D6,#FFDBCB,#FFF1EB,#FFFFFF,#FFAD94,#FF9878,#4F1200,#7A2C12,#C4E7FF,#B6D9F1,#204356,#3E6073,#5CCAFA,#4BBCEB,#002938,#004961".split(","),
            expectedDarkHex = "#FDA68B,#602715,#723522,#FFC2B1,#904C37,#B6C9D7,#30424E,#152833,#93A7B4,#81D7FF,#004A62,#5CCAFA,#004055,#1A0A03,#FFDFD1,#1A0A03,#FFDFD1,#3D1D0C,#D3A087,#FDA68B,#FFF8F6,#694F43,#FF716C,#490006,#8A1A1E,#FF9993,#986B55,#653F2B,#000000,#46230F,#1A0A03,#2B1307,#341809,#3D1D0C,#220E04,#000000,#FFAD94,#F39E84,#4A1706,#703420,#DAEEFD,#CCE0EE,#344753,#516370,#5CCAFA,#4BBCEB,#002938,#004961".split(","),
        ),
        GoldenVector(
            name = "V3",
            colorMode = ThemeColorMode.One,
            spec = ThemeSpec.Spec2025,
            variant = ThemeVariant.Vibrant,
            seeds = listOf(0xFF2E7D5BL),
            contrastLevel = 0.5,
            expectedLightHex = "#004930,#00F1A8,#00855B,#FFFFFF,#00FEB1,#004939,#48EDC3,#00846A,#FFFFFF,#004652,#65E5FF,#008093,#FFFFFF,#D8FFF0,#00251C,#D8FFF0,#00251C,#9DECD2,#0D4839,#004930,#00120C,#99D0BC,#850012,#FFC7C2,#D7383B,#FFFFFF,#2F6555,#4C8170,#000000,#D8FFF0,#8FE5C9,#B2F6DE,#A8F1D8,#9DECD2,#BFFEE7,#FFFFFF,#00855B,#007751,#FFFFFF,#FFFFFF,#00846A,#00765E,#FFFFFF,#FFFFFF,#008093,#007384,#FFFFFF,#FFFFFF".split(","),
            expectedDarkHex = "#AEFFD4,#005A3C,#00FEB1,#005136,#006242,#5BFCD1,#005241,#00846A,#FFFFFF,#76E7FF,#004854,#00DCFC,#003E49,#00120C,#FFFFFF,#00120C,#FFFFFF,#002C21,#8DC4B1,#AEFFD4,#E6FFF4,#014132,#FF9F99,#60000A,#D7383B,#FFFFFF,#689E8C,#4A7F6E,#000000,#003327,#00120C,#001E16,#00251C,#002C21,#001711,#000000,#00FEB1,#00EEA6,#002215,#00472F,#5BFCD1,#48EDC4,#00251C,#004939,#00DCFC,#00CDEB,#000000,#00343C".split(","),
        ),
        GoldenVector(
            name = "V4",
            colorMode = ThemeColorMode.One,
            spec = ThemeSpec.Spec2025,
            variant = ThemeVariant.Neutral,
            seeds = listOf(0xFF3B82F6L),
            contrastLevel = 1.0,
            expectedLightHex = "#1F2430,#D5DAEA,#4D525F,#FFFFFF,#E9EDFE,#222429,#DAD9E0,#515258,#FFFFFF,#23213A,#DBD6F7,#524F6A,#FFFFFF,#FCF8F9,#000000,#FCF8F9,#000000,#E4E2E5,#232426,#1F2430,#0E0E0F,#FFFFFF,#4F0409,#FFCFCB,#8E3432,#FFFFFF,#434345,#525254,#000000,#FCF8F9,#DBD9DD,#F0EDEF,#EAE7EA,#E4E2E5,#F6F3F4,#FFFFFF,#4D525F,#414653,#FFFFFF,#FFFFFF,#515258,#45464C,#FFFFFF,#FFFFFF,#524F6A,#46435E,#FFFFFF,#FFFFFF".split(","),
            expectedDarkHex = "#E1E5F5,#272C38,#9FA3B2,#000000,#333844,#E5E5EC,#2A2C31,#A3A3AA,#000000,#E7E2FF,#2B2942,#D3CEEF,#1C1A32,#0E0E0F,#FFFFFF,#0E0E0F,#FFFFFF,#252628,#E7E5E8,#E1E5F5,#FCF8F9,#000000,#FFDEDB,#5A0D10,#F5827C,#000000,#BAB8BB,#A4A3A6,#000000,#2B2C2F,#0E0E0F,#19191B,#1F1F21,#252628,#131314,#000000,#DEE2F2,#D0D4E4,#000000,#1A1F2B,#E2E2E9,#D4D4DB,#000000,#1E1F24,#D3CEEF,#C5C0E0,#000000,#0C0A21".split(","),
        ),
        GoldenVector(
            name = "V5",
            colorMode = ThemeColorMode.Two,
            spec = ThemeSpec.Spec2026,
            variant = ThemeVariant.TonalSpot,
            seeds = listOf(0xFF6750A4L, 0xFFE4906EL),
            contrastLevel = 0.0,
            expectedLightHex = "#5B4497,#EADEFF,#6750A4,#FCF6FF,#BBA2FD,#645A7D,#FDF7FF,#DED1FA,#4F4667,#914C2F,#FFF7F5,#E4906E,#491600,#FDF7FF,#352F43,#FDF7FF,#352F43,#E8DEF9,#625C72,#5B4497,#100B1D,#A09BA8,#9F3F47,#FFF7F6,#FA868D,#580817,#7E778E,#B7AEC7,#000000,#FDF7FF,#DFD6F0,#F3EAFF,#EDE4FB,#E8DEF9,#F8F1FF,#FFFFFF,#6750A4,#5B4497,#FFFFFF,#E0D2FF,#DED1FA,#D0C3EB,#3C3353,#594F71,#E4906E,#D58362,#0E0200,#551F06".split(","),
            expectedDarkHex = "#A890E9,#270762,#6750A4,#FCF6FF,#6750A4,#A398BE,#231B3A,#342B4B,#B6AAD2,#F49D7A,#582107,#E4906E,#491600,#0F0D16,#EBE1FC,#0F0D16,#EBE1FC,#282336,#B0A7C0,#A890E9,#FDF7FF,#57535F,#FA868D,#580817,#4C000F,#EF7E84,#797289,#4B455A,#000000,#2F293D,#0F0D16,#1B1726,#221D2D,#282336,#15111E,#000000,#6750A4,#5B4497,#FFFFFF,#E0D2FF,#DED1FA,#D0C3EB,#3C3353,#594F71,#E4906E,#D58362,#0E0200,#551F06".split(","),
        ),
        GoldenVector(
            name = "V6",
            colorMode = ThemeColorMode.Three,
            spec = ThemeSpec.Fusion,
            variant = ThemeVariant.TonalSpot,
            seeds = listOf(0xFF6750A4L, 0xFFE4906EL, 0xFF2E7D5BL),
            contrastLevel = -0.5,
            expectedLightHex = "#72629D,#FFFFFF,#E0D2FF,#71619C,#9181BE,#A2554D,#FFFFFF,#FFCDC7,#A1554C,#0D7967,#FFFFFF,#90EAD4,#0B7866,#FDF7FF,#938E96,#FDF7FF,#514E55,#E7E0EB,#6E6973,#65558F,#322F35,#B0ABB3,#CD2A26,#FFFFFF,#FFCDC7,#CC2925,#938E99,#DDD7E2,#000000,#FDF7FF,#DED8E0,#F2ECF4,#ECE6EE,#E6E0E9,#F8F2FA,#FFFFFF,#E0D2FF,#C6B3F4,#42336A,#5E4F88,#FFCDC7,#FFA69C,#682823,#8A433B,#90EAD4,#74CDB8,#00453A,#006454".split(","),
            expectedDarkHex = "#9C8BC8,#1E0C44,#403168,#9D8CCA,#7767A3,#D27D73,#380504,#652620,#D47E74,#48A38F,#001D18,#004238,#49A491,#141218,#646168,#141218,#BBB6BE,#49454E,#97929C,#CFBDFE,#E6E0E9,#56535A,#FF5C50,#3C0001,#7B0007,#FF5F52,#716D77,#3C3941,#000000,#3B383E,#141218,#211F24,#2B292F,#36343A,#1D1B20,#0F0D13,#574880,#403168,#E3D6FF,#BBAAEA,#823C35,#652620,#FFD2CC,#F79B90,#005C4E,#004238,#93EDD7,#69C3AE".split(","),
        ),
        GoldenVector(
            name = "V7",
            colorMode = ThemeColorMode.One,
            spec = ThemeSpec.Spec2025,
            variant = ThemeVariant.FruitSalad,
            seeds = listOf(0xFF6750A4L),
            contrastLevel = 0.0,
            expectedLightHex = "#00639C,#FFFFFF,#CEE5FF,#004A77,#97CBFF,#30628C,#FFFFFF,#CEE5FF,#104A73,#65558F,#FFFFFF,#E9DDFF,#4D3D75,#FDF7FF,#1D1A24,#FDF7FF,#1D1A24,#E8DEF8,#4A4458,#00639C,#322F3A,#F5EEFD,#BA1A1A,#FFFFFF,#FFDAD6,#93000A,#7B748A,#CBC2DB,#000000,#FDF7FF,#DED7E6,#F2EBFA,#EDE5F4,#E7E0EF,#F8F1FF,#FFFFFF,#CEE5FF,#97CBFF,#001D33,#004A77,#CEE5FF,#9CCBFB,#001D33,#104A73,#E9DDFF,#CFBDFE,#201047,#4D3D75".split(","),
            expectedDarkHex = "#97CBFF,#003354,#004A77,#CEE5FF,#00639C,#9CCBFB,#003354,#104A73,#CEE5FF,#CFBDFE,#36275D,#4D3D75,#E9DDFF,#15121C,#E7E0EF,#15121C,#E7E0EF,#4A4458,#CBC2DB,#97CBFF,#E7E0EF,#322F3A,#FFB4AB,#690005,#93000A,#FFDAD6,#958DA4,#4A4458,#000000,#3B3743,#15121C,#211E28,#2C2833,#37333E,#1D1A24,#0F0D16,#CEE5FF,#97CBFF,#001D33,#004A77,#CEE5FF,#9CCBFB,#001D33,#104A73,#E9DDFF,#CFBDFE,#201047,#4D3D75".split(","),
        ),
        GoldenVector(
            name = "V8",
            colorMode = ThemeColorMode.One,
            spec = ThemeSpec.Spec2025,
            variant = ThemeVariant.Rainbow,
            seeds = listOf(0xFFB85434L),
            contrastLevel = 0.0,
            expectedLightHex = "#9B4428,#FFFFFF,#FFDBD0,#7C2D13,#FFB59E,#77574D,#FFFFFF,#FFDBD0,#5D4037,#6B5E2F,#FFFFFF,#F5E2A7,#52461A,#F9F9F9,#1B1B1B,#F9F9F9,#1B1B1B,#E2E2E2,#474747,#9B4428,#303030,#F1F1F1,#BA1A1A,#FFFFFF,#FFDAD6,#93000A,#777777,#C6C6C6,#000000,#F9F9F9,#DADADA,#EEEEEE,#E8E8E8,#E2E2E2,#F3F3F3,#FFFFFF,#FFDBD0,#FFB59E,#3A0A00,#7C2D13,#FFDBD0,#E7BDB1,#2C150E,#5D4037,#F5E2A7,#D8C68D,#231B00,#52461A".split(","),
            expectedDarkHex = "#FFB59E,#5E1701,#7C2D13,#FFDBD0,#9B4428,#E7BDB1,#442A22,#5D4037,#FFDBD0,#D8C68D,#3A3005,#52461A,#F5E2A7,#131313,#E2E2E2,#131313,#E2E2E2,#474747,#C6C6C6,#FFB59E,#E2E2E2,#303030,#FFB4AB,#690005,#93000A,#FFDAD6,#919191,#474747,#000000,#393939,#131313,#1F1F1F,#2A2A2A,#353535,#1B1B1B,#0E0E0E,#FFDBD0,#FFB59E,#3A0A00,#7C2D13,#FFDBD0,#E7BDB1,#2C150E,#5D4037,#F5E2A7,#D8C68D,#231B00,#52461A".split(","),
        ),
        GoldenVector(
            name = "V9",
            colorMode = ThemeColorMode.One,
            spec = ThemeSpec.Spec2025,
            variant = ThemeVariant.Monochrome,
            seeds = listOf(0xFF2E7D5BL),
            contrastLevel = 0.0,
            expectedLightHex = "#000000,#E2E2E2,#3B3B3B,#FFFFFF,#C6C6C6,#5E5E5E,#FFFFFF,#D4D4D4,#1B1B1B,#3B3B3B,#E2E2E2,#747474,#FFFFFF,#F9F9F9,#1B1B1B,#F9F9F9,#1B1B1B,#E2E2E2,#474747,#5E5E5E,#303030,#F1F1F1,#BA1A1A,#FFFFFF,#FFDAD6,#410002,#777777,#C6C6C6,#000000,#F9F9F9,#DADADA,#EEEEEE,#E8E8E8,#E2E2E2,#F3F3F3,#FFFFFF,#5E5E5E,#474747,#FFFFFF,#E2E2E2,#C6C6C6,#ABABAB,#1B1B1B,#3B3B3B,#5E5E5E,#474747,#FFFFFF,#E2E2E2".split(","),
            expectedDarkHex = "#FFFFFF,#1B1B1B,#D4D4D4,#000000,#5E5E5E,#C6C6C6,#1B1B1B,#474747,#E2E2E2,#E2E2E2,#1B1B1B,#919191,#000000,#131313,#E2E2E2,#131313,#E2E2E2,#474747,#C6C6C6,#C6C6C6,#E2E2E2,#303030,#FFB4AB,#690005,#93000A,#FFDAD6,#919191,#474747,#000000,#393939,#131313,#1F1F1F,#2A2A2A,#353535,#1B1B1B,#0E0E0E,#5E5E5E,#474747,#FFFFFF,#E2E2E2,#C6C6C6,#ABABAB,#1B1B1B,#3B3B3B,#5E5E5E,#474747,#FFFFFF,#E2E2E2".split(","),
        ),
        GoldenVector(
            name = "V10",
            colorMode = ThemeColorMode.One,
            spec = ThemeSpec.Spec2025,
            variant = ThemeVariant.Fidelity,
            seeds = listOf(0xFF3B82F6L),
            contrastLevel = 0.0,
            expectedLightHex = "#0058BE,#FFFFFF,#2170E4,#FEFCFF,#ADC6FF,#495E8A,#FFFFFF,#B6CCFF,#405682,#924700,#FFFFFF,#B75B00,#FFFBFF,#F9F9FF,#191B23,#F9F9FF,#191B23,#DEE2F2,#424754,#005AC2,#2E3038,#EFF0FA,#BA1A1A,#FFFFFF,#FFDAD6,#93000A,#727785,#C2C6D6,#000000,#F9F9FF,#D8D9E3,#ECEDF7,#E6E7F2,#E1E2EC,#F2F3FD,#FFFFFF,#D8E2FF,#ADC6FF,#001A42,#004395,#D8E2FF,#B1C6F9,#001A42,#304671,#FFDCC6,#FFB786,#311400,#723600".split(","),
            expectedDarkHex = "#ADC6FF,#002E6A,#4D8EFF,#001C46,#005AC2,#B1C6F9,#182F59,#304671,#9FB5E7,#FFB786,#502400,#DF7412,#351600,#10131A,#E1E2EC,#10131A,#E1E2EC,#424754,#C2C6D6,#ADC6FF,#E1E2EC,#2E3038,#FFB4AB,#690005,#93000A,#FFDAD6,#8C909F,#424754,#000000,#363941,#10131A,#1D2027,#272A31,#32353C,#191B23,#0B0E15,#D8E2FF,#ADC6FF,#001A42,#004395,#D8E2FF,#B1C6F9,#001A42,#304671,#FFDCC6,#FFB786,#311400,#723600".split(","),
        ),
        GoldenVector(
            name = "V11",
            colorMode = ThemeColorMode.One,
            spec = ThemeSpec.Spec2025,
            variant = ThemeVariant.Content,
            seeds = listOf(0xFF8B5CF6L),
            contrastLevel = 0.0,
            expectedLightHex = "#6B38D4,#FFFFFF,#8455EF,#FFFBFF,#D0BCFF,#665396,#FFFFFF,#C9B3FD,#544183,#A32188,#FFFFFF,#C23EA2,#FFFBFF,#FEF7FF,#1D1A23,#FEF7FF,#1D1A23,#E8DFF3,#494454,#6D3BD7,#322F39,#F5EEFB,#BA1A1A,#FFFFFF,#FFDAD6,#93000A,#7B7486,#CBC3D7,#000000,#FEF7FF,#DED7E4,#F3EBF8,#EDE5F3,#E7E0ED,#F8F1FE,#FFFFFF,#E9DDFF,#D0BCFF,#23005C,#5516BE,#E9DDFF,#D0BCFF,#220B4E,#4E3B7C,#FFD8ED,#FFADE2,#3B002F,#86006F".split(","),
            expectedDarkHex = "#D0BCFF,#3C0091,#A078FF,#14003B,#6D3BD7,#D0BCFF,#372464,#513E7F,#C3ADF7,#FFADE2,#5F004E,#E55CC1,#23001B,#15121B,#E7E0ED,#15121B,#E7E0ED,#494454,#CBC3D7,#D0BCFF,#E7E0ED,#322F39,#FFB4AB,#690005,#93000A,#FFDAD6,#958EA0,#494454,#000000,#3B3742,#15121B,#211E27,#2C2832,#37333D,#1D1A23,#0F0D15,#E9DDFF,#D0BCFF,#23005C,#5516BE,#E9DDFF,#D0BCFF,#220B4E,#4E3B7C,#FFD8ED,#FFADE2,#3B002F,#86006F".split(","),
        ),
    )

    private fun toHexList(argbList: List<Long>): List<String> =
        argbList.map { String.format("#%06X", it and 0xFFFFFFL) }

    private fun toHex(c: Color): String {
        val r = (c.red * 255f + 0.5f).toInt().coerceIn(0, 255)
        val g = (c.green * 255f + 0.5f).toInt().coerceIn(0, 255)
        val b = (c.blue * 255f + 0.5f).toInt().coerceIn(0, 255)
        return String.format("#%02X%02X%02X", r, g, b)
    }

    private fun wcagContrast(a: Color, b: Color): Double {
        fun lum(c: Color): Double {
            fun ch(v: Float): Double {
                val s = v.coerceIn(0f, 1f).toDouble()
                return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
            }
            return 0.2126 * ch(c.red) + 0.7152 * ch(c.green) + 0.0722 * ch(c.blue)
        }
        val la = lum(a)
        val lb = lum(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    @Test
    fun `T1_十一组跨端MCU黄金向量V1至V11全9种Variant明暗各48槽逐位零误差锁定`() {
        assertEquals(ThemeVariant.entries.toSet(), vectors.map { it.variant }.toSet())
        for (v in vectors) {
            val baked = CustomTheme(
                id = v.name,
                name = v.name,
                colorMode = v.colorMode,
                spec = v.spec,
                variant = v.variant,
                seedColorsArgb = v.seeds,
                contrastLevel = v.contrastLevel,
            ).withBakedSchemes()

            assertEquals(48, baked.lightSchemeArgb.size, "${v.name} light size")
            assertEquals(48, baked.darkSchemeArgb.size, "${v.name} dark size")
            assertEquals(v.expectedLightHex, toHexList(baked.lightSchemeArgb), "${v.name} light 48-slot exact match")
            assertEquals(v.expectedDarkHex, toHexList(baked.darkSchemeArgb), "${v.name} dark 48-slot exact match")
        }
    }

    @Test
    fun `T2_五套内置预设明暗480槽完整无损且id顺序锁定`() {
        assertEquals(listOf("claude", "holst", "pine_ink", "inkstone", "indigo"), PresetThemes.map { it.id })
        for (preset in PresetThemes) {
            val lightList = preset.standardLight.toArgbList()
            val darkList = preset.standardDark.toArgbList()
            assertEquals(48, lightList.size, "${preset.id} light 48 slots")
            assertEquals(48, darkList.size, "${preset.id} dark 48 slots")
            assertEquals(lightList, colorSchemeFromArgbList(lightList).toArgbList(), "${preset.id} light round-trip")
            assertEquals(darkList, colorSchemeFromArgbList(darkList).toArgbList(), "${preset.id} dark round-trip")
        }
    }

    @Test
    fun `L1_Flow五槽纯色与四套内置InkPack与Desktop完全同源`() {
        val lightFlow = lightFlowColors()
        assertEquals(Color(0xFF2563EB), lightFlow.active)
        assertEquals(Color(0xFFD97706), lightFlow.wait)
        assertEquals(Color(0xFF7C5CBF), lightFlow.thinking)
        assertEquals(Color(0xFF0F766E), lightFlow.subagent)
        assertEquals(Color(0xFF2563EB), lightFlow.pinGlow)

        val darkFlow = darkFlowColors()
        assertEquals(Color(0xFF60A5FA), darkFlow.active)
        assertEquals(Color(0xFFFBBF24), darkFlow.wait)
        assertEquals(Color(0xFFB794F6), darkFlow.thinking)
        assertEquals(Color(0xFF2DD4BF), darkFlow.subagent)
        assertEquals(Color(0xFF60A5FA), darkFlow.pinGlow)

        assertEquals(InkPackId.ALL, AndroidColorCatalogFacade.inkPacks().map { it.id })
        val sunset = AndroidColorCatalogFacade.findInkPack(InkPackId.SUNSET_SILK)
        assertNotNull(sunset)
        val resolvedSunsetLight = resolveInkSlots(sunset!!, isDark = false, primaryColor = Color.Black, mutedColor = Color.Gray)
        val heading = resolvedSunsetLight.heading as InkFill.Gradient
        assertEquals(listOf(Color(0xFFA34525), Color(0xFFC96442), Color(0xFFA63B68)), heading.stops)
        assertEquals(listOf(0f, 0.55f, 1f), heading.stopPositions)
        assertEquals(110f, heading.angleDeg)
        assertEquals(Color.Black, heading.fallback)

        val aurora = AndroidColorCatalogFacade.findInkPack(InkPackId.AURORA_MIST)!!
        val auroraDarkMetric = resolveInkSlots(aurora, isDark = true, primaryColor = Color.White, mutedColor = Color.Gray).metric as InkFill.Gradient
        assertEquals(listOf(Color(0xFF9FD0FF), Color(0xFFC4AEFF), Color(0xFF92ECD4)), auroraDarkMetric.stops)
        assertEquals(listOf(0f, 0.52f, 1f), auroraDarkMetric.stopPositions)
        assertEquals(120f, auroraDarkMetric.angleDeg)

        val jade = AndroidColorCatalogFacade.findInkPack(InkPackId.JADE_INK)!!
        val jadeLightAssistant = resolveInkSlots(jade, isDark = false, primaryColor = Color.Black, mutedColor = Color.Gray).assistant as InkFill.Gradient
        assertEquals(listOf(Color(0xFF1C2B27), Color(0xFF264A40), Color(0xFF233849)), jadeLightAssistant.stops)
        assertEquals(listOf(0f, 0.55f, 1f), jadeLightAssistant.stopPositions)
        assertEquals(135f, jadeLightAssistant.angleDeg)
    }

    @Test
    fun `T14_低对比度onSurfaceVariant经textColors_tertiary二分纠偏后严格满足WCAG3_0且锁定跨端对账色值`() {
        // 跨端统一共享输入
        val sharedLow = lightColorScheme(
            surface = Color(0xFFFFFFFF),
            onSurface = Color(0xFF1D1B20),
            onSurfaceVariant = Color(0xFFD6D3D8),
        )
        assertTrue(wcagContrast(sharedLow.onSurfaceVariant, sharedLow.surface) < 3.0)
        val sharedRoles = textColors(sharedLow, lightExtendColors())
        assertTrue(wcagContrast(sharedRoles.tertiary, sharedLow.surface) >= 3.0)
        assertEquals("#969499", toHex(sharedRoles.tertiary))

        val lowDark = darkColorScheme(
            surface = Color(0xFF141414),
            onSurface = Color(0xFFECECEC),
            onSurfaceVariant = Color(0xFF3A3A3A),
        )
        assertTrue(wcagContrast(lowDark.onSurfaceVariant, lowDark.surface) < 3.0)
        val darkRoles = textColors(lowDark, darkExtendColors())
        assertTrue(
            wcagContrast(darkRoles.tertiary, lowDark.surface) >= 3.0,
            "Dark tertiary contrast must be >= 3.0",
        )

        assertEquals(48, ThemeColorSlot.entries.size)
    }
}
