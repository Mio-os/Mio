import { describe, expect, it } from "vitest";
import {
  COLOR_SCHEME_48_KEYS,
  type ColorScheme48,
  type M3SchemeVariant,
  type ThemeColorMode,
  type ThemeSpec,
} from "../src/designsystem/core/colorCatalog";
import {
  deriveTextColors,
  generateM3ColorScheme48,
  type GenerateM3Scheme48Params,
} from "../src/designsystem/color/m3Generator";
import {
  darkExtendColors,
  lightExtendColors,
} from "../src/designsystem/color/extendColorsBaselines";
import { THEME_PRESETS, type ThemePresetId } from "../src/designsystem/color/presets";

const HEX6_RE = /^#[0-9A-F]{6}$/;

function parseHexRgb(hex: string): [number, number, number] {
  const m = /^#([0-9a-fA-F]{6})$/.exec(hex.trim());
  if (!m) throw new Error(`Expected #RRGGBB, got "${hex}"`);
  return [
    Number.parseInt(m[1].slice(0, 2), 16),
    Number.parseInt(m[1].slice(2, 4), 16),
    Number.parseInt(m[1].slice(4, 6), 16),
  ];
}

function wcagLuminance(hex: string): number {
  const [r, g, b] = parseHexRgb(hex);
  const lin = (v: number) => {
    const s = v / 255;
    return s <= 0.04045 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4;
  };
  return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
}

function wcagContrast(a: string, b: string): number {
  const la = wcagLuminance(a);
  const lb = wcagLuminance(b);
  return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
}

interface GoldenVectorSpec {
  readonly id: string;
  readonly colorMode: ThemeColorMode;
  readonly spec: ThemeSpec;
  readonly variant: M3SchemeVariant;
  readonly seeds: readonly string[];
  readonly contrastLevel: number;
  readonly expectedLightHex: readonly string[];
  readonly expectedDarkHex: readonly string[];
}

// 与 Android `McuCrossPlatformGoldenTest.kt` 100% 同源的 11 组黄金向量（11 × 2 × 48 = 1,056 槽 0-bit 精确快照）
export const T1_GOLDEN_VECTORS: readonly GoldenVectorSpec[] = [
  {
    id: "V1",
    colorMode: "one",
    spec: "spec2021",
    variant: "tonal_spot",
    seeds: ["#6750A4"],
    contrastLevel: 0.0,
    expectedLightHex: "#65558F,#FFFFFF,#E9DDFF,#4D3D75,#CFBDFE,#625B71,#FFFFFF,#E8DEF8,#4A4458,#7E5260,#FFFFFF,#FFD9E3,#633B48,#FDF7FF,#1D1B20,#FDF7FF,#1D1B20,#E7E0EB,#49454E,#65558F,#322F35,#F5EFF7,#BA1A1A,#FFFFFF,#FFDAD6,#93000A,#7A757F,#CAC4CF,#000000,#FDF7FF,#DED8E0,#F2ECF4,#ECE6EE,#E6E0E9,#F8F2FA,#FFFFFF,#E9DDFF,#CFBDFE,#201047,#4D3D75,#E8DEF8,#CBC2DB,#1E192B,#4A4458,#FFD9E3,#EFB8C8,#31101D,#633B48".split(","),
    expectedDarkHex: "#CFBDFE,#36275D,#4D3D75,#E9DDFF,#65558F,#CBC2DB,#332D41,#4A4458,#E8DEF8,#EFB8C8,#4A2532,#633B48,#FFD9E3,#141218,#E6E0E9,#141218,#E6E0E9,#49454E,#CAC4CF,#CFBDFE,#E6E0E9,#322F35,#FFB4AB,#690005,#93000A,#FFDAD6,#948F99,#49454E,#000000,#3B383E,#141218,#211F24,#2B292F,#36343A,#1D1B20,#0F0D13,#E9DDFF,#CFBDFE,#201047,#4D3D75,#E8DEF8,#CBC2DB,#1E192B,#4A4458,#FFD9E3,#EFB8C8,#31101D,#633B48".split(","),
  },
  {
    id: "V2",
    colorMode: "one",
    spec: "spec2025",
    variant: "expressive",
    seeds: ["#B85434"],
    contrastLevel: 0.0,
    expectedLightHex: "#9C4529,#FFF7F5,#FFAD94,#6E2309,#FE906E,#426377,#F4F9FF,#C4E7FF,#345669,#006787,#F3FAFF,#5CCAFA,#004055,#FFF8F6,#51270F,#FFF8F6,#51270F,#FFDBCB,#865237,#9C4529,#1D0801,#BD9481,#AC3434,#FFF7F6,#F56965,#65000B,#A66D50,#E5A382,#000000,#FFF8F6,#FFD0BA,#FFEAE1,#FFE2D6,#FFDBCB,#FFF1EB,#FFFFFF,#FFAD94,#FF9878,#4F1200,#7A2C12,#C4E7FF,#B6D9F1,#204356,#3E6073,#5CCAFA,#4BBCEB,#002938,#004961".split(","),
    expectedDarkHex: "#FDA68B,#602715,#723522,#FFC2B1,#904C37,#B6C9D7,#30424E,#152833,#93A7B4,#81D7FF,#004A62,#5CCAFA,#004055,#1A0A03,#FFDFD1,#1A0A03,#FFDFD1,#3D1D0C,#D3A087,#FDA68B,#FFF8F6,#694F43,#FF716C,#490006,#8A1A1E,#FF9993,#986B55,#653F2B,#000000,#46230F,#1A0A03,#2B1307,#341809,#3D1D0C,#220E04,#000000,#FFAD94,#F39E84,#4A1706,#703420,#DAEEFD,#CCE0EE,#344753,#516370,#5CCAFA,#4BBCEB,#002938,#004961".split(","),
  },
  {
    id: "V3",
    colorMode: "one",
    spec: "spec2025",
    variant: "vibrant",
    seeds: ["#2E7D5B"],
    contrastLevel: 0.5,
    expectedLightHex: "#004930,#00F1A8,#00855B,#FFFFFF,#00FEB1,#004939,#48EDC3,#00846A,#FFFFFF,#004652,#65E5FF,#008093,#FFFFFF,#D8FFF0,#00251C,#D8FFF0,#00251C,#9DECD2,#0D4839,#004930,#00120C,#99D0BC,#850012,#FFC7C2,#D7383B,#FFFFFF,#2F6555,#4C8170,#000000,#D8FFF0,#8FE5C9,#B2F6DE,#A8F1D8,#9DECD2,#BFFEE7,#FFFFFF,#00855B,#007751,#FFFFFF,#FFFFFF,#00846A,#00765E,#FFFFFF,#FFFFFF,#008093,#007384,#FFFFFF,#FFFFFF".split(","),
    expectedDarkHex: "#AEFFD4,#005A3C,#00FEB1,#005136,#006242,#5BFCD1,#005241,#00846A,#FFFFFF,#76E7FF,#004854,#00DCFC,#003E49,#00120C,#FFFFFF,#00120C,#FFFFFF,#002C21,#8DC4B1,#AEFFD4,#E6FFF4,#014132,#FF9F99,#60000A,#D7383B,#FFFFFF,#689E8C,#4A7F6E,#000000,#003327,#00120C,#001E16,#00251C,#002C21,#001711,#000000,#00FEB1,#00EEA6,#002215,#00472F,#5BFCD1,#48EDC4,#00251C,#004939,#00DCFC,#00CDEB,#000000,#00343C".split(","),
  },
  {
    id: "V4",
    colorMode: "one",
    spec: "spec2025",
    variant: "neutral",
    seeds: ["#3B82F6"],
    contrastLevel: 1.0,
    expectedLightHex: "#1F2430,#D5DAEA,#4D525F,#FFFFFF,#E9EDFE,#222429,#DAD9E0,#515258,#FFFFFF,#23213A,#DBD6F7,#524F6A,#FFFFFF,#FCF8F9,#000000,#FCF8F9,#000000,#E4E2E5,#232426,#1F2430,#0E0E0F,#FFFFFF,#4F0409,#FFCFCB,#8E3432,#FFFFFF,#434345,#525254,#000000,#FCF8F9,#DBD9DD,#F0EDEF,#EAE7EA,#E4E2E5,#F6F3F4,#FFFFFF,#4D525F,#414653,#FFFFFF,#FFFFFF,#515258,#45464C,#FFFFFF,#FFFFFF,#524F6A,#46435E,#FFFFFF,#FFFFFF".split(","),
    expectedDarkHex: "#E1E5F5,#272C38,#9FA3B2,#000000,#333844,#E5E5EC,#2A2C31,#A3A3AA,#000000,#E7E2FF,#2B2942,#D3CEEF,#1C1A32,#0E0E0F,#FFFFFF,#0E0E0F,#FFFFFF,#252628,#E7E5E8,#E1E5F5,#FCF8F9,#000000,#FFDEDB,#5A0D10,#F5827C,#000000,#BAB8BB,#A4A3A6,#000000,#2B2C2F,#0E0E0F,#19191B,#1F1F21,#252628,#131314,#000000,#DEE2F2,#D0D4E4,#000000,#1A1F2B,#E2E2E9,#D4D4DB,#000000,#1E1F24,#D3CEEF,#C5C0E0,#000000,#0C0A21".split(","),
  },
  {
    id: "V5",
    colorMode: "two",
    spec: "spec2026",
    variant: "tonal_spot",
    seeds: ["#6750A4", "#E4906E"],
    contrastLevel: 0.0,
    expectedLightHex: "#5B4497,#EADEFF,#6750A4,#FCF6FF,#BBA2FD,#645A7D,#FDF7FF,#DED1FA,#4F4667,#914C2F,#FFF7F5,#E4906E,#491600,#FDF7FF,#352F43,#FDF7FF,#352F43,#E8DEF9,#625C72,#5B4497,#100B1D,#A09BA8,#9F3F47,#FFF7F6,#FA868D,#580817,#7E778E,#B7AEC7,#000000,#FDF7FF,#DFD6F0,#F3EAFF,#EDE4FB,#E8DEF9,#F8F1FF,#FFFFFF,#6750A4,#5B4497,#FFFFFF,#E0D2FF,#DED1FA,#D0C3EB,#3C3353,#594F71,#E4906E,#D58362,#0E0200,#551F06".split(","),
    expectedDarkHex: "#A890E9,#270762,#6750A4,#FCF6FF,#6750A4,#A398BE,#231B3A,#342B4B,#B6AAD2,#F49D7A,#582107,#E4906E,#491600,#0F0D16,#EBE1FC,#0F0D16,#EBE1FC,#282336,#B0A7C0,#A890E9,#FDF7FF,#57535F,#FA868D,#580817,#4C000F,#EF7E84,#797289,#4B455A,#000000,#2F293D,#0F0D16,#1B1726,#221D2D,#282336,#15111E,#000000,#6750A4,#5B4497,#FFFFFF,#E0D2FF,#DED1FA,#D0C3EB,#3C3353,#594F71,#E4906E,#D58362,#0E0200,#551F06".split(","),
  },
  {
    id: "V6",
    colorMode: "three",
    spec: "fusion",
    variant: "tonal_spot",
    seeds: ["#6750A4", "#E4906E", "#2E7D5B"],
    contrastLevel: -0.5,
    expectedLightHex: "#72629D,#FFFFFF,#E0D2FF,#71619C,#9181BE,#A2554D,#FFFFFF,#FFCDC7,#A1554C,#0D7967,#FFFFFF,#90EAD4,#0B7866,#FDF7FF,#938E96,#FDF7FF,#514E55,#E7E0EB,#6E6973,#65558F,#322F35,#B0ABB3,#CD2A26,#FFFFFF,#FFCDC7,#CC2925,#938E99,#DDD7E2,#000000,#FDF7FF,#DED8E0,#F2ECF4,#ECE6EE,#E6E0E9,#F8F2FA,#FFFFFF,#E0D2FF,#C6B3F4,#42336A,#5E4F88,#FFCDC7,#FFA69C,#682823,#8A433B,#90EAD4,#74CDB8,#00453A,#006454".split(","),
    expectedDarkHex: "#9C8BC8,#1E0C44,#403168,#9D8CCA,#7767A3,#D27D73,#380504,#652620,#D47E74,#48A38F,#001D18,#004238,#49A491,#141218,#646168,#141218,#BBB6BE,#49454E,#97929C,#CFBDFE,#E6E0E9,#56535A,#FF5C50,#3C0001,#7B0007,#FF5F52,#716D77,#3C3941,#000000,#3B383E,#141218,#211F24,#2B292F,#36343A,#1D1B20,#0F0D13,#574880,#403168,#E3D6FF,#BBAAEA,#823C35,#652620,#FFD2CC,#F79B90,#005C4E,#004238,#93EDD7,#69C3AE".split(","),
  },
  {
    id: "V7",
    colorMode: "one",
    spec: "spec2025",
    variant: "fruit_salad",
    seeds: ["#6750A4"],
    contrastLevel: 0.0,
    expectedLightHex: "#00639C,#FFFFFF,#CEE5FF,#004A77,#97CBFF,#30628C,#FFFFFF,#CEE5FF,#104A73,#65558F,#FFFFFF,#E9DDFF,#4D3D75,#FDF7FF,#1D1A24,#FDF7FF,#1D1A24,#E8DEF8,#4A4458,#00639C,#322F3A,#F5EEFD,#BA1A1A,#FFFFFF,#FFDAD6,#93000A,#7B748A,#CBC2DB,#000000,#FDF7FF,#DED7E6,#F2EBFA,#EDE5F4,#E7E0EF,#F8F1FF,#FFFFFF,#CEE5FF,#97CBFF,#001D33,#004A77,#CEE5FF,#9CCBFB,#001D33,#104A73,#E9DDFF,#CFBDFE,#201047,#4D3D75".split(","),
    expectedDarkHex: "#97CBFF,#003354,#004A77,#CEE5FF,#00639C,#9CCBFB,#003354,#104A73,#CEE5FF,#CFBDFE,#36275D,#4D3D75,#E9DDFF,#15121C,#E7E0EF,#15121C,#E7E0EF,#4A4458,#CBC2DB,#97CBFF,#E7E0EF,#322F3A,#FFB4AB,#690005,#93000A,#FFDAD6,#958DA4,#4A4458,#000000,#3B3743,#15121C,#211E28,#2C2833,#37333E,#1D1A24,#0F0D16,#CEE5FF,#97CBFF,#001D33,#004A77,#CEE5FF,#9CCBFB,#001D33,#104A73,#E9DDFF,#CFBDFE,#201047,#4D3D75".split(","),
  },
  {
    id: "V8",
    colorMode: "one",
    spec: "spec2025",
    variant: "rainbow",
    seeds: ["#B85434"],
    contrastLevel: 0.0,
    expectedLightHex: "#9B4428,#FFFFFF,#FFDBD0,#7C2D13,#FFB59E,#77574D,#FFFFFF,#FFDBD0,#5D4037,#6B5E2F,#FFFFFF,#F5E2A7,#52461A,#F9F9F9,#1B1B1B,#F9F9F9,#1B1B1B,#E2E2E2,#474747,#9B4428,#303030,#F1F1F1,#BA1A1A,#FFFFFF,#FFDAD6,#93000A,#777777,#C6C6C6,#000000,#F9F9F9,#DADADA,#EEEEEE,#E8E8E8,#E2E2E2,#F3F3F3,#FFFFFF,#FFDBD0,#FFB59E,#3A0A00,#7C2D13,#FFDBD0,#E7BDB1,#2C150E,#5D4037,#F5E2A7,#D8C68D,#231B00,#52461A".split(","),
    expectedDarkHex: "#FFB59E,#5E1701,#7C2D13,#FFDBD0,#9B4428,#E7BDB1,#442A22,#5D4037,#FFDBD0,#D8C68D,#3A3005,#52461A,#F5E2A7,#131313,#E2E2E2,#131313,#E2E2E2,#474747,#C6C6C6,#FFB59E,#E2E2E2,#303030,#FFB4AB,#690005,#93000A,#FFDAD6,#919191,#474747,#000000,#393939,#131313,#1F1F1F,#2A2A2A,#353535,#1B1B1B,#0E0E0E,#FFDBD0,#FFB59E,#3A0A00,#7C2D13,#FFDBD0,#E7BDB1,#2C150E,#5D4037,#F5E2A7,#D8C68D,#231B00,#52461A".split(","),
  },
  {
    id: "V9",
    colorMode: "one",
    spec: "spec2025",
    variant: "monochrome",
    seeds: ["#2E7D5B"],
    contrastLevel: 0.0,
    expectedLightHex: "#000000,#E2E2E2,#3B3B3B,#FFFFFF,#C6C6C6,#5E5E5E,#FFFFFF,#D4D4D4,#1B1B1B,#3B3B3B,#E2E2E2,#747474,#FFFFFF,#F9F9F9,#1B1B1B,#F9F9F9,#1B1B1B,#E2E2E2,#474747,#5E5E5E,#303030,#F1F1F1,#BA1A1A,#FFFFFF,#FFDAD6,#410002,#777777,#C6C6C6,#000000,#F9F9F9,#DADADA,#EEEEEE,#E8E8E8,#E2E2E2,#F3F3F3,#FFFFFF,#5E5E5E,#474747,#FFFFFF,#E2E2E2,#C6C6C6,#ABABAB,#1B1B1B,#3B3B3B,#5E5E5E,#474747,#FFFFFF,#E2E2E2".split(","),
    expectedDarkHex: "#FFFFFF,#1B1B1B,#D4D4D4,#000000,#5E5E5E,#C6C6C6,#1B1B1B,#474747,#E2E2E2,#E2E2E2,#1B1B1B,#919191,#000000,#131313,#E2E2E2,#131313,#E2E2E2,#474747,#C6C6C6,#C6C6C6,#E2E2E2,#303030,#FFB4AB,#690005,#93000A,#FFDAD6,#919191,#474747,#000000,#393939,#131313,#1F1F1F,#2A2A2A,#353535,#1B1B1B,#0E0E0E,#5E5E5E,#474747,#FFFFFF,#E2E2E2,#C6C6C6,#ABABAB,#1B1B1B,#3B3B3B,#5E5E5E,#474747,#FFFFFF,#E2E2E2".split(","),
  },
  {
    id: "V10",
    colorMode: "one",
    spec: "spec2025",
    variant: "fidelity",
    seeds: ["#3B82F6"],
    contrastLevel: 0.0,
    expectedLightHex: "#0058BE,#FFFFFF,#2170E4,#FEFCFF,#ADC6FF,#495E8A,#FFFFFF,#B6CCFF,#405682,#924700,#FFFFFF,#B75B00,#FFFBFF,#F9F9FF,#191B23,#F9F9FF,#191B23,#DEE2F2,#424754,#005AC2,#2E3038,#EFF0FA,#BA1A1A,#FFFFFF,#FFDAD6,#93000A,#727785,#C2C6D6,#000000,#F9F9FF,#D8D9E3,#ECEDF7,#E6E7F2,#E1E2EC,#F2F3FD,#FFFFFF,#D8E2FF,#ADC6FF,#001A42,#004395,#D8E2FF,#B1C6F9,#001A42,#304671,#FFDCC6,#FFB786,#311400,#723600".split(","),
    expectedDarkHex: "#ADC6FF,#002E6A,#4D8EFF,#001C46,#005AC2,#B1C6F9,#182F59,#304671,#9FB5E7,#FFB786,#502400,#DF7412,#351600,#10131A,#E1E2EC,#10131A,#E1E2EC,#424754,#C2C6D6,#ADC6FF,#E1E2EC,#2E3038,#FFB4AB,#690005,#93000A,#FFDAD6,#8C909F,#424754,#000000,#363941,#10131A,#1D2027,#272A31,#32353C,#191B23,#0B0E15,#D8E2FF,#ADC6FF,#001A42,#004395,#D8E2FF,#B1C6F9,#001A42,#304671,#FFDCC6,#FFB786,#311400,#723600".split(","),
  },
  {
    id: "V11",
    colorMode: "one",
    spec: "spec2025",
    variant: "content",
    seeds: ["#8B5CF6"],
    contrastLevel: 0.0,
    expectedLightHex: "#6B38D4,#FFFFFF,#8455EF,#FFFBFF,#D0BCFF,#665396,#FFFFFF,#C9B3FD,#544183,#A32188,#FFFFFF,#C23EA2,#FFFBFF,#FEF7FF,#1D1A23,#FEF7FF,#1D1A23,#E8DFF3,#494454,#6D3BD7,#322F39,#F5EEFB,#BA1A1A,#FFFFFF,#FFDAD6,#93000A,#7B7486,#CBC3D7,#000000,#FEF7FF,#DED7E4,#F3EBF8,#EDE5F3,#E7E0ED,#F8F1FE,#FFFFFF,#E9DDFF,#D0BCFF,#23005C,#5516BE,#E9DDFF,#D0BCFF,#220B4E,#4E3B7C,#FFD8ED,#FFADE2,#3B002F,#86006F".split(","),
    expectedDarkHex: "#D0BCFF,#3C0091,#A078FF,#14003B,#6D3BD7,#D0BCFF,#372464,#513E7F,#C3ADF7,#FFADE2,#5F004E,#E55CC1,#23001B,#15121B,#E7E0ED,#15121B,#E7E0ED,#494454,#CBC3D7,#D0BCFF,#E7E0ED,#322F39,#FFB4AB,#690005,#93000A,#FFDAD6,#958EA0,#494454,#000000,#3B3742,#15121B,#211E27,#2C2832,#37333D,#1D1A23,#0F0D15,#E9DDFF,#D0BCFF,#23005C,#5516BE,#E9DDFF,#D0BCFF,#220B4E,#4E3B7C,#FFD8ED,#FFADE2,#3B002F,#86006F".split(","),
  },
];

// Android 5 套预设 480 个槽位完整真源（直接对齐 android/client/color/.../preset/*Preset.kt）
const ANDROID_PRESET_TRUTH: Record<ThemePresetId, { light: ColorScheme48; dark: ColorScheme48 }> = {
  claude: {
    light: {
      primary: "#B85434", onPrimary: "#FFFFFF", primaryContainer: "#FADCD0", onPrimaryContainer: "#6E2B14", inversePrimary: "#FFB59B",
      secondary: "#87533E", onSecondary: "#FFFFFF", secondaryContainer: "#F5DDD2", onSecondaryContainer: "#4E2617",
      tertiary: "#9A6C3E", onTertiary: "#FFFFFF", tertiaryContainer: "#EBDBBC", onTertiaryContainer: "#5A4526",
      background: "#FAF9F5", onBackground: "#262624", surface: "#FAF9F5", onSurface: "#262624", surfaceVariant: "#EDEAE0", onSurfaceVariant: "#5F584E",
      surfaceTint: "#B85434", inverseSurface: "#33312C", inverseOnSurface: "#F7F5EF",
      error: "#B03D2E", onError: "#FFFFFF", errorContainer: "#F8E1DC", onErrorContainer: "#7E2418",
      outline: "#80796E", outlineVariant: "#E5E1D6", scrim: "#000000",
      surfaceBright: "#FFFFFF", surfaceDim: "#E7E3D8", surfaceContainer: "#F2F0E8", surfaceContainerHigh: "#EDEAE0",
      surfaceContainerHighest: "#E7E3D8", surfaceContainerLow: "#F7F5EF", surfaceContainerLowest: "#FFFFFF",
      primaryFixed: "#FADCD0", primaryFixedDim: "#EDB8A2", onPrimaryFixed: "#380D03", onPrimaryFixedVariant: "#6E2B14",
      secondaryFixed: "#F5DDD2", secondaryFixedDim: "#E3BEAF", onSecondaryFixed: "#331207", onSecondaryFixedVariant: "#633624",
      tertiaryFixed: "#F3DFC1", tertiaryFixedDim: "#DEC39B", onTertiaryFixed: "#2B1B04", onTertiaryFixedVariant: "#563F1F",
    },
    dark: {
      primary: "#E4906E", onPrimary: "#4A1B0B", primaryContainer: "#7A3620", onPrimaryContainer: "#FFDBCE", inversePrimary: "#B85434",
      secondary: "#E5B9A6", onSecondary: "#462214", secondaryContainer: "#5A382A", onSecondaryContainer: "#FFDCCF",
      tertiary: "#E0BE8C", onTertiary: "#422C0C", tertiaryContainer: "#5C4525", onTertiaryContainer: "#FFDDB0",
      background: "#1F1E1D", onBackground: "#EDEAE3", surface: "#1F1E1D", onSurface: "#EDEAE3", surfaceVariant: "#3A372F", onSurfaceVariant: "#CBC5B8",
      surfaceTint: "#E4906E", inverseSurface: "#EDEAE3", inverseOnSurface: "#33312C",
      error: "#FFB4A6", onError: "#5F1508", errorContainer: "#82271A", onErrorContainer: "#FFDAD3",
      outline: "#968F82", outlineVariant: "#4E4A41", scrim: "#000000",
      surfaceBright: "#3E3C37", surfaceDim: "#1F1E1D", surfaceContainer: "#2B2A27", surfaceContainerHigh: "#343230",
      surfaceContainerHighest: "#3E3C37", surfaceContainerLow: "#262624", surfaceContainerLowest: "#171614",
      primaryFixed: "#FADCD0", primaryFixedDim: "#EDB8A2", onPrimaryFixed: "#380D03", onPrimaryFixedVariant: "#6E2B14",
      secondaryFixed: "#F5DDD2", secondaryFixedDim: "#E3BEAF", onSecondaryFixed: "#331207", onSecondaryFixedVariant: "#633624",
      tertiaryFixed: "#F3DFC1", tertiaryFixedDim: "#DEC39B", onTertiaryFixed: "#2B1B04", onTertiaryFixedVariant: "#563F1F",
    },
  },
  holst: {
    light: {
      primary: "#6D5284", onPrimary: "#FFFFFF", primaryContainer: "#E8CED6", onPrimaryContainer: "#4A355E", inversePrimary: "#D1B6C7",
      secondary: "#7A5E8F", onSecondary: "#FFFFFF", secondaryContainer: "#DDD2E6", onSecondaryContainer: "#3C2B4D",
      tertiary: "#8E5F74", onTertiary: "#FFFFFF", tertiaryContainer: "#D1B6C7", onTertiaryContainer: "#3E2434",
      background: "#F9F6FA", onBackground: "#271D31", surface: "#F9F6FA", onSurface: "#271D31", surfaceVariant: "#EDE5F0", onSurfaceVariant: "#655475",
      surfaceTint: "#6D5284", inverseSurface: "#352841", inverseOnSurface: "#F5EFF7",
      error: "#B83B5E", onError: "#FFFFFF", errorContainer: "#FADBE4", onErrorContainer: "#63142C",
      outline: "#847396", outlineVariant: "#DDD3E3", scrim: "#000000",
      surfaceBright: "#FFFFFF", surfaceDim: "#DDD2E3", surfaceContainer: "#F1EEF2", surfaceContainerHigh: "#EAE3EC",
      surfaceContainerHighest: "#E2D8E6", surfaceContainerLow: "#F5F1F6", surfaceContainerLowest: "#FFFFFF",
      primaryFixed: "#E8CED6", primaryFixedDim: "#DFC2CE", onPrimaryFixed: "#4A355E", onPrimaryFixedVariant: "#563B6B",
      secondaryFixed: "#DDD2E6", secondaryFixedDim: "#C8B3DE", onSecondaryFixed: "#3C2B4D", onSecondaryFixedVariant: "#463359",
      tertiaryFixed: "#D1B6C7", tertiaryFixedDim: "#C8AAB9", onTertiaryFixed: "#3E2434", onTertiaryFixedVariant: "#58364A",
    },
    dark: {
      primary: "#D1B6C7", onPrimary: "#332142", primaryContainer: "#4A355E", onPrimaryContainer: "#F1EEF2", inversePrimary: "#6D5284",
      secondary: "#B39CCB", onSecondary: "#2D1D3D", secondaryContainer: "#3D2D4E", onSecondaryContainer: "#E8CED6",
      tertiary: "#E8CED6", onTertiary: "#3E2434", tertiaryContainer: "#593C4F", onTertiaryContainer: "#F7E8EE",
      background: "#18131E", onBackground: "#F1EEF2", surface: "#18131E", onSurface: "#F1EEF2", surfaceVariant: "#473858", onSurfaceVariant: "#C4B6CE",
      surfaceTint: "#D1B6C7", inverseSurface: "#F1EEF2", inverseOnSurface: "#352841",
      error: "#FFB2C4", onError: "#5D1229", errorContainer: "#7F223D", onErrorContainer: "#FADBE4",
      outline: "#8D73A8", outlineVariant: "#473858", scrim: "#000000",
      surfaceBright: "#3C304A", surfaceDim: "#18131E", surfaceContainer: "#271F31", surfaceContainerHigh: "#31273D",
      surfaceContainerHighest: "#3C304A", surfaceContainerLow: "#201928", surfaceContainerLowest: "#120E17",
      primaryFixed: "#E8CED6", primaryFixedDim: "#DFC2CE", onPrimaryFixed: "#4A355E", onPrimaryFixedVariant: "#563B6B",
      secondaryFixed: "#DDD2E6", secondaryFixedDim: "#C8B3DE", onSecondaryFixed: "#3C2B4D", onSecondaryFixedVariant: "#463359",
      tertiaryFixed: "#D1B6C7", tertiaryFixedDim: "#C8AAB9", onTertiaryFixed: "#3E2434", onTertiaryFixedVariant: "#58364A",
    },
  },
  pine_ink: {
    light: {
      primary: "#2E6F5E", onPrimary: "#FFFFFF", primaryContainer: "#D2ECE3", onPrimaryContainer: "#0E382C", inversePrimary: "#84CEB8",
      secondary: "#4D665D", onSecondary: "#FFFFFF", secondaryContainer: "#CBE3DA", onSecondaryContainer: "#173028",
      tertiary: "#4A6375", onTertiary: "#FFFFFF", tertiaryContainer: "#D6E7F4", onTertiaryContainer: "#163042",
      background: "#F6F9F7", onBackground: "#1B2420", surface: "#F6F9F7", onSurface: "#1B2420", surfaceVariant: "#DFE8E3", onSurfaceVariant: "#4B5B54",
      surfaceTint: "#2E6F5E", inverseSurface: "#2B3430", inverseOnSurface: "#ECF3EF",
      error: "#B33A3A", onError: "#FFFFFF", errorContainer: "#FADCD9", onErrorContainer: "#731818",
      outline: "#6E7F78", outlineVariant: "#D2DCD7", scrim: "#000000",
      surfaceBright: "#FFFFFF", surfaceDim: "#D7E1DC", surfaceContainer: "#E8EFEA", surfaceContainerHigh: "#E0E9E4",
      surfaceContainerHighest: "#D8E2DD", surfaceContainerLow: "#EFF4F1", surfaceContainerLowest: "#FFFFFF",
      primaryFixed: "#D2ECE3", primaryFixedDim: "#9AD4C1", onPrimaryFixed: "#072119", onPrimaryFixedVariant: "#134C3E",
      secondaryFixed: "#CBE3DA", secondaryFixedDim: "#AECBC0", onSecondaryFixed: "#0C211A", onSecondaryFixedVariant: "#2A473D",
      tertiaryFixed: "#D6E7F4", tertiaryFixedDim: "#B2CCE0", onTertiaryFixed: "#0B202E", onTertiaryFixedVariant: "#284457",
    },
    dark: {
      primary: "#84CEB8", onPrimary: "#0A352A", primaryContainer: "#1E4E41", onPrimaryContainer: "#CCF2E5", inversePrimary: "#2E6F5E",
      secondary: "#B2CCC2", onSecondary: "#1F342C", secondaryContainer: "#324840", onSecondaryContainer: "#D6EAE2",
      tertiary: "#AEC8DC", onTertiary: "#1A3345", tertiaryContainer: "#314A5C", onTertiaryContainer: "#D6E7F4",
      background: "#121715", onBackground: "#E3EBE7", surface: "#121715", onSurface: "#E3EBE7", surfaceVariant: "#36413C", onSurfaceVariant: "#B6C4BD",
      surfaceTint: "#84CEB8", inverseSurface: "#E3EBE7", inverseOnSurface: "#2B3430",
      error: "#FFB4AE", onError: "#680E10", errorContainer: "#8E2324", onErrorContainer: "#FFDAD6",
      outline: "#75847C", outlineVariant: "#36413C", scrim: "#000000",
      surfaceBright: "#2E3733", surfaceDim: "#121715", surfaceContainer: "#1E2522", surfaceContainerHigh: "#262E2A",
      surfaceContainerHighest: "#2E3733", surfaceContainerLow: "#181E1B", surfaceContainerLowest: "#0C100E",
      primaryFixed: "#D2ECE3", primaryFixedDim: "#9AD4C1", onPrimaryFixed: "#072119", onPrimaryFixedVariant: "#134C3E",
      secondaryFixed: "#CBE3DA", secondaryFixedDim: "#AECBC0", onSecondaryFixed: "#0C211A", onSecondaryFixedVariant: "#2A473D",
      tertiaryFixed: "#D6E7F4", tertiaryFixedDim: "#B2CCE0", onTertiaryFixed: "#0B202E", onTertiaryFixedVariant: "#284457",
    },
  },
  inkstone: {
    light: {
      primary: "#22252A", onPrimary: "#FFFFFF", primaryContainer: "#DCE0E7", onPrimaryContainer: "#14171B", inversePrimary: "#E4E6EB",
      secondary: "#565B64", onSecondary: "#FFFFFF", secondaryContainer: "#D5D9E2", onSecondaryContainer: "#1A1E24",
      tertiary: "#5E646E", onTertiary: "#FFFFFF", tertiaryContainer: "#CFD4DC", onTertiaryContainer: "#22262C",
      background: "#F8F8F9", onBackground: "#18191C", surface: "#F8F8F9", onSurface: "#18191C", surfaceVariant: "#E4E6EA", onSurfaceVariant: "#555860",
      surfaceTint: "#22252A", inverseSurface: "#2B2D32", inverseOnSurface: "#F2F3F6",
      error: "#B83232", onError: "#FFFFFF", errorContainer: "#FCDCD9", onErrorContainer: "#7A1212",
      outline: "#737780", outlineVariant: "#D8DAE0", scrim: "#000000",
      surfaceBright: "#FFFFFF", surfaceDim: "#DCDDE2", surfaceContainer: "#ECEDEF", surfaceContainerHigh: "#E5E6E9",
      surfaceContainerHighest: "#DEDFE3", surfaceContainerLow: "#F2F3F5", surfaceContainerLowest: "#FFFFFF",
      primaryFixed: "#E1E4EA", primaryFixedDim: "#C3C8D1", onPrimaryFixed: "#111418", onPrimaryFixedVariant: "#333842",
      secondaryFixed: "#DCE0E8", secondaryFixedDim: "#BFC5D0", onSecondaryFixed: "#15181E", onSecondaryFixedVariant: "#363B45",
      tertiaryFixed: "#D6DCE6", tertiaryFixedDim: "#B8C0CC", onTertiaryFixed: "#161A20", onTertiaryFixedVariant: "#373D47",
    },
    dark: {
      primary: "#E4E6EB", onPrimary: "#16181C", primaryContainer: "#3B3F47", onPrimaryContainer: "#F0F2F6", inversePrimary: "#22252A",
      secondary: "#B8BCC4", onSecondary: "#23262C", secondaryContainer: "#363B45", onSecondaryContainer: "#E5E8EE",
      tertiary: "#A9AEB8", onTertiary: "#21242A", tertiaryContainer: "#4B505A", onTertiaryContainer: "#E8EBF0",
      background: "#131416", onBackground: "#E7E8EC", surface: "#131416", onSurface: "#E7E8EC", surfaceVariant: "#363940", onSurfaceVariant: "#B5B8C0",
      surfaceTint: "#E4E6EB", inverseSurface: "#E7E8EC", inverseOnSurface: "#2B2D32",
      error: "#FFB4AB", onError: "#690005", errorContainer: "#8E1F1E", onErrorContainer: "#FFDAD6",
      outline: "#787C85", outlineVariant: "#363940", scrim: "#000000",
      surfaceBright: "#33363D", surfaceDim: "#131416", surfaceContainer: "#1F2126", surfaceContainerHigh: "#282B31",
      surfaceContainerHighest: "#33363D", surfaceContainerLow: "#191B1E", surfaceContainerLowest: "#0C0D0F",
      primaryFixed: "#E1E4EA", primaryFixedDim: "#C3C8D1", onPrimaryFixed: "#111418", onPrimaryFixedVariant: "#333842",
      secondaryFixed: "#DCE0E8", secondaryFixedDim: "#BFC5D0", onSecondaryFixed: "#15181E", onSecondaryFixedVariant: "#363B45",
      tertiaryFixed: "#D6DCE6", tertiaryFixedDim: "#B8C0CC", onTertiaryFixed: "#161A20", onTertiaryFixedVariant: "#373D47",
    },
  },
  indigo: {
    light: {
      primary: "#5E6AD2", onPrimary: "#FFFFFF", primaryContainer: "#E0E7FF", onPrimaryContainer: "#1E1B4B", inversePrimary: "#A5B4FC",
      secondary: "#4B578F", onSecondary: "#FFFFFF", secondaryContainer: "#CBD6FA", onSecondaryContainer: "#1F244A",
      tertiary: "#5D4FA8", onTertiary: "#FFFFFF", tertiaryContainer: "#C7D2FE", onTertiaryContainer: "#221B4D",
      background: "#F5F7FF", onBackground: "#181A2C", surface: "#F5F7FF", onSurface: "#181A2C", surfaceVariant: "#E3E7F7", onSurfaceVariant: "#52587A",
      surfaceTint: "#5E6AD2", inverseSurface: "#252840", inverseOnSurface: "#EEF1FC",
      error: "#C8334A", onError: "#FFFFFF", errorContainer: "#FDE2E6", onErrorContainer: "#630D1E",
      outline: "#747DA6", outlineVariant: "#D4DCF4", scrim: "#000000",
      surfaceBright: "#FFFFFF", surfaceDim: "#CFD7F5", surfaceContainer: "#E8ECFC", surfaceContainerHigh: "#E0E5FA",
      surfaceContainerHighest: "#D6DDF7", surfaceContainerLow: "#EFF2FE", surfaceContainerLowest: "#FFFFFF",
      primaryFixed: "#E0E7FF", primaryFixedDim: "#BFC9FD", onPrimaryFixed: "#1E1B4B", onPrimaryFixedVariant: "#28227A",
      secondaryFixed: "#E5E9F8", secondaryFixedDim: "#B8C2EC", onSecondaryFixed: "#272B52", onSecondaryFixedVariant: "#303A6E",
      tertiaryFixed: "#C7D2FE", tertiaryFixedDim: "#B6C2FC", onTertiaryFixed: "#221B4D", onTertiaryFixedVariant: "#35286E",
    },
    dark: {
      primary: "#A5B4FC", onPrimary: "#1E1B4B", primaryContainer: "#3730A3", onPrimaryContainer: "#EEF2FF", inversePrimary: "#5E6AD2",
      secondary: "#B8C2EC", onSecondary: "#1D2245", secondaryContainer: "#2F3663", onSecondaryContainer: "#E0E6FF",
      tertiary: "#C4B5FD", onTertiary: "#281952", tertiaryContainer: "#3E2F78", onTertiaryContainer: "#EDE9FE",
      background: "#10121F", onBackground: "#ECEFFC", surface: "#10121F", onSurface: "#ECEFFC", surfaceVariant: "#32385E", onSurfaceVariant: "#A9B1D6",
      surfaceTint: "#A5B4FC", inverseSurface: "#ECEFFC", inverseOnSurface: "#252840",
      error: "#FFA8B6", onError: "#5E0F20", errorContainer: "#821D32", onErrorContainer: "#FDE2E6",
      outline: "#6E78AD", outlineVariant: "#32385E", scrim: "#000000",
      surfaceBright: "#2D3354", surfaceDim: "#10121F", surfaceContainer: "#1C2036", surfaceContainerHigh: "#242945",
      surfaceContainerHighest: "#2D3354", surfaceContainerLow: "#16192A", surfaceContainerLowest: "#0B0D17",
      primaryFixed: "#E0E7FF", primaryFixedDim: "#BFC9FD", onPrimaryFixed: "#1E1B4B", onPrimaryFixedVariant: "#28227A",
      secondaryFixed: "#E5E9F8", secondaryFixedDim: "#B8C2EC", onSecondaryFixed: "#272B52", onSecondaryFixedVariant: "#303A6E",
      tertiaryFixed: "#C7D2FE", tertiaryFixedDim: "#B6C2FC", onTertiaryFixed: "#221B4D", onTertiaryFixedVariant: "#35286E",
    },
  },
};

describe("Wave 1 T1 / T2 / T14: Desktop L1 MCU 2025/2026 同源、48 槽预设、68 槽扩展色与 WCAG 二分纠偏", () => {
  it("T1: 11 组跨端黄金向量 V1–V11（覆盖全部 9 种 Variant + Spec2021/2025/2026/Fusion）与 Android McuCrossPlatformGoldenTest 1056 槽逐位 0-bit 完全一致", () => {
    let exactSlotsChecked = 0;
    for (const vec of T1_GOLDEN_VECTORS) {
      for (const isDark of [false, true]) {
        const params: GenerateM3Scheme48Params = {
          colorMode: vec.colorMode,
          spec: vec.spec,
          variant: vec.variant,
          seeds: vec.seeds,
          contrastLevel: vec.contrastLevel,
          isDark,
        };
        const scheme = generateM3ColorScheme48(params);
        const expected = isDark ? vec.expectedDarkHex : vec.expectedLightHex;
        const actual = COLOR_SCHEME_48_KEYS.map((slot) => scheme[slot].toUpperCase());
        expect(actual).toHaveLength(48);
        expect(expected).toHaveLength(48);
        for (let i = 0; i < 48; i++) {
          const slot = COLOR_SCHEME_48_KEYS[i];
          expect(actual[i], `${vec.id}[${isDark ? "dark" : "light"}].${slot}`).toMatch(HEX6_RE);
          expect(actual[i], `${vec.id}[${isDark ? "dark" : "light"}].${slot}`).toBe(expected[i]);
          exactSlotsChecked++;
        }

        // 严格区分 Spec2021 / Spec2025 / Spec2026：确认表面明度无旧手写补丁污染
        if (!isDark) {
          expect(scheme.surfaceContainerLowest).toBe("#FFFFFF");
          expect(scheme.surface).not.toBe("#FFFFFF");
        } else {
          expect(wcagLuminance(scheme.surfaceContainerLowest)).toBeLessThan(
            wcagLuminance(scheme.surface),
          );
          expect(wcagLuminance(scheme.surface)).toBeLessThan(
            wcagLuminance(scheme.surfaceContainerLow),
          );
          expect(wcagLuminance(scheme.surfaceContainerLow)).toBeLessThan(
            wcagLuminance(scheme.surfaceContainer),
          );
          expect(wcagLuminance(scheme.surfaceContainer)).toBeLessThan(
            wcagLuminance(scheme.surfaceContainerHigh),
          );
          expect(wcagLuminance(scheme.surfaceContainerHigh)).toBeLessThan(
            wcagLuminance(scheme.surfaceContainerHighest),
          );
        }
      }
    }
    expect(exactSlotsChecked).toBe(1056);

    // Spec2025 与 Spec2021 对同种子+同变体产出真实差异（若未实现 ColorSpec2025 必红）
    const s21 = generateM3ColorScheme48({
      colorMode: "one", spec: "spec2021", variant: "expressive", seeds: ["#B85434"], contrastLevel: 0, isDark: true,
    });
    const s25 = generateM3ColorScheme48({
      colorMode: "one", spec: "spec2025", variant: "expressive", seeds: ["#B85434"], contrastLevel: 0, isDark: true,
    });
    expect(s25.surface).not.toBe(s21.surface);
    expect(s25.primary).not.toBe(s21.primary);

    // Spec2026 (SchemeCmf) 双种子与 Fusion 双种子产出真实差异（若未实现 SchemeCmf/Spec2026 必红）
    const cmf = generateM3ColorScheme48({
      colorMode: "two", spec: "spec2026", variant: "tonal_spot", seeds: ["#6750A4", "#E4906E"], contrastLevel: 0, isDark: false,
    });
    const fus = generateM3ColorScheme48({
      colorMode: "two", spec: "fusion", variant: "tonal_spot", seeds: ["#6750A4", "#E4906E"], contrastLevel: 0, isDark: false,
    });
    expect(cmf.tertiary).not.toBe(fus.tertiary);
    expect(cmf.surfaceContainer).not.toBe(fus.surfaceContainer);

    // 全部 9 种 Variant 均无异常并按 Spec2021/Spec2025 正确产出
    const all9Variants: readonly M3SchemeVariant[] = [
      "tonal_spot", "vibrant", "expressive", "fruit_salad", "rainbow",
      "monochrome", "neutral", "fidelity", "content",
    ];
    for (const variant of all9Variants) {
      const s = generateM3ColorScheme48({
        colorMode: "one", spec: "spec2025", variant, seeds: ["#6750A4"], contrastLevel: 0, isDark: false,
      });
      expect(Object.keys(s)).toHaveLength(48);
    }

    // contrastLevel 阶梯单调提高对比度
    const lowC = generateM3ColorScheme48({
      colorMode: "one", spec: "spec2025", variant: "tonal_spot", seeds: ["#6750A4"], contrastLevel: -0.5, isDark: false,
    });
    const highC = generateM3ColorScheme48({
      colorMode: "one", spec: "spec2025", variant: "tonal_spot", seeds: ["#6750A4"], contrastLevel: 1.0, isDark: false,
    });
    expect(wcagContrast(highC.primary, highC.surface)).toBeGreaterThan(
      wcagContrast(lowC.primary, lowC.surface),
    );
  });

  it("T2: 5 套内置预设 × 明暗 × 48 槽 = 480 色槽与 Android 真源 0 误差且正文对比度达标", () => {
    const presetIds: readonly ThemePresetId[] = ["claude", "holst", "pine_ink", "inkstone", "indigo"];
    let checkedSlots = 0;

    for (const id of presetIds) {
      const preset = THEME_PRESETS[id];
      for (const mode of ["light", "dark"] as const) {
        const scheme = preset[mode === "light" ? "lightScheme" : "darkScheme"];
        const truth = ANDROID_PRESET_TRUTH[id][mode];
        expect(Object.keys(scheme)).toHaveLength(48);
        for (const slot of COLOR_SCHEME_48_KEYS) {
          expect(scheme[slot].toUpperCase(), `${id}.${mode}.${slot}`).toBe(truth[slot]);
          checkedSlots++;
        }
        // 正文可读性底线 WCAG AA >= 4.5
        expect(
          wcagContrast(scheme.onSurface, scheme.surface),
          `${id}.${mode} onSurface/surface contrast`,
        ).toBeGreaterThanOrEqual(4.5);
        expect(
          wcagContrast(scheme.onPrimary, scheme.primary),
          `${id}.${mode} onPrimary/primary contrast`,
        ).toBeGreaterThanOrEqual(4.5);
      }
    }
    expect(checkedSlots).toBe(480);

    // 68 槽浅/深扩展色板基线校验
    const lightExt = lightExtendColors();
    const darkExt = darkExtendColors();
    expect(Object.keys(lightExt)).toHaveLength(68);
    expect(Object.keys(darkExt)).toHaveLength(68);
    expect(lightExt.red1).toBe("#FFECE8");
    expect(lightExt.green9).toBe("#006622");
    expect(lightExt.comfyFallback).toBe("#919CAC");
    expect(darkExt.red1).toBe("#4D000A");
    expect(darkExt.green9).toBe("#B2F0B7");
    expect(darkExt.meshBase).toBe("#1A0A2E");
  });

  it("T14: deriveTextColors 与 Android TextColors.kt 1:1 等价，低对比度 onSurfaceVariant 二分收敛至 WCAG >= 3.0", () => {
    const lightExt = lightExtendColors();
    const darkExt = darkExtendColors();

    // 1. 高对比度主题原值直通
    const claudeLight = THEME_PRESETS.claude.lightScheme;
    const rolesLight = deriveTextColors(claudeLight, lightExt);
    expect(rolesLight.primary).toBe(claudeLight.onSurface);
    expect(rolesLight.secondary).toBe(claudeLight.onSurfaceVariant);
    expect(rolesLight.tertiary).toBe(claudeLight.onSurfaceVariant);
    expect(rolesLight.link).toBe(claudeLight.primary);
    expect(rolesLight.danger).toBe(claudeLight.error);
    expect(rolesLight.success).toBe(lightExt.green9);
    expect(rolesLight.warning).toBe(lightExt.orange9);
    expect(rolesLight.disabled).toBe("rgba(38, 38, 36, 0.38)");

    // 2. 跨端共享输入精确对账：surface=#FFFFFF, onSurface=#1D1B20, onSurfaceVariant=#D6D3D8
    //    Desktop (sRGB lerp) = #969398, Android (Compose Oklab lerp) = #969499：双端均 >= 3.0 且各通道误差 <= 1/255
    const sharedLowLight: ColorScheme48 = {
      ...claudeLight,
      surface: "#FFFFFF",
      onSurface: "#1D1B20",
      onSurfaceVariant: "#D6D3D8",
    };
    expect(wcagContrast(sharedLowLight.onSurfaceVariant, sharedLowLight.surface)).toBeLessThan(3.0);
    const sharedFixed = deriveTextColors(sharedLowLight, lightExt);
    expect(sharedFixed.tertiary).toBe("#969398");
    expect(wcagContrast(sharedFixed.tertiary, sharedLowLight.surface)).toBeGreaterThanOrEqual(3.0);
    const [dr, dg, db] = parseHexRgb(sharedFixed.tertiary);
    const [ar, ag, ab] = parseHexRgb("#969499");
    expect(Math.max(Math.abs(dr - ar), Math.abs(dg - ag), Math.abs(db - ab))).toBeLessThanOrEqual(1);

    // 3. 低对比度 onSurfaceVariant (< 3.0) 在亮色和暗色下均二分收敛到严格 >= 3.0 且贴近 3.0 阈值
    const lowContrastLight: ColorScheme48 = {
      ...claudeLight,
      surface: "#FAF9F5",
      onSurface: "#262624",
      onSurfaceVariant: "#F0EDE6",
    };
    const fixedLight = deriveTextColors(lowContrastLight, lightExt);
    expect(fixedLight.tertiary).not.toBe("#F0EDE6");
    expect(wcagContrast(fixedLight.tertiary, lowContrastLight.surface)).toBeGreaterThanOrEqual(3.0);
    expect(wcagContrast(fixedLight.tertiary, lowContrastLight.surface)).toBeLessThan(3.2);

    const lowContrastDark: ColorScheme48 = {
      ...THEME_PRESETS.claude.darkScheme,
      surface: "#1F1E1D",
      onSurface: "#EDEAE3",
      onSurfaceVariant: "#2D2C2A",
    };
    const fixedDark = deriveTextColors(lowContrastDark, darkExt);
    expect(fixedDark.tertiary).not.toBe("#2D2C2A");
    expect(wcagContrast(fixedDark.tertiary, lowContrastDark.surface)).toBeGreaterThanOrEqual(3.0);
    expect(wcagContrast(fixedDark.tertiary, lowContrastDark.surface)).toBeLessThan(3.2);
  });
});
