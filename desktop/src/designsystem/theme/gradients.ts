/**
 * 桌面端全局画布渐变与自定义主题默认种子色唯一真相源（归属 `designsystem/theme/`）：
 * 杜绝在 `store/` 或 `features/` 中散落硬编码 hex 色值。
 */

export interface GradientPreset {
  readonly id: string;
  readonly label: string;
  readonly lightCss: string;
  readonly darkCss: string;
}

export const DEFAULT_BG_GRADIENT_ID = "warm_paper";
export const DEFAULT_BG_SOLID_COLOR = "#FAF9F5";
export const DEFAULT_CUSTOM_SEED_HEX = "#4F6DF5";

export const GRADIENT_PRESETS: readonly GradientPreset[] = [
  {
    id: "warm_paper",
    label: "暖纸晨曦",
    lightCss: "linear-gradient(145deg, #fbf7f0 0%, #f4e6d8 52%, #f8f2ea 100%)",
    darkCss: "linear-gradient(145deg, #1f1c1a 0%, #2a211c 52%, #1d1b1a 100%)",
  },
  {
    id: "mist_pine",
    label: "松烟雾蓝",
    lightCss: "linear-gradient(145deg, #f2f7f5 0%, #dcebe5 50%, #edf4f8 100%)",
    darkCss: "linear-gradient(145deg, #161d1b 0%, #1b2824 52%, #161c22 100%)",
  },
  {
    id: "sakura_cloud",
    label: "樱云浅紫",
    lightCss: "linear-gradient(145deg, #fff6f9 0%, #f5e2ee 50%, #ece6f8 100%)",
    darkCss: "linear-gradient(145deg, #1d171b 0%, #291d26 50%, #1d1a27 100%)",
  },
  {
    id: "aurora_dusk",
    label: "暮光极光",
    lightCss: "linear-gradient(135deg, #eef4ff 0%, #f5ecff 50%, #fff0e8 100%)",
    darkCss: "linear-gradient(135deg, #161b26 0%, #221b2c 50%, #261c18 100%)",
  },
];

export function resolveGradientPreset(id: string): GradientPreset {
  return GRADIENT_PRESETS.find((g) => g.id === id) ?? GRADIENT_PRESETS[0];
}
