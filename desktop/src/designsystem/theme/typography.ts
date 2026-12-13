/**
 * 桌面端全局字体与排版预设唯一真相源（归属 `designsystem/theme/`）：
 * 聊天正文排版、外观设置预览与偏好默认字体均由此统一派发，杜绝业务或状态层散写字体栈。
 */

export interface FontFamilyPreset {
  readonly id: string;
  readonly label: string;
  readonly css: string;
}

export interface FontWeightOption {
  readonly value: number;
  readonly label: string;
}

export const DEFAULT_FONT_FAMILY_ID = "system";
export const DEFAULT_CHAT_FONT_SIZE = 14.5;
export const DEFAULT_CHAT_FONT_WEIGHT = 400;

export const FONT_FAMILY_PRESETS: readonly FontFamilyPreset[] = [
  {
    id: "system",
    label: "系统默认",
    css: '"Segoe UI Variable Text", "Segoe UI", system-ui, -apple-system, sans-serif',
  },
  {
    id: "yahei",
    label: "微软雅黑",
    css: '"Microsoft YaHei UI", "Microsoft YaHei", sans-serif',
  },
  {
    id: "serif",
    label: "明朝 / 宋体",
    css: '"Noto Serif SC", "Source Han Serif SC", "Songti SC", Georgia, serif',
  },
  {
    id: "kaiti",
    label: "楷体 / 文学",
    css: '"LXGW WenKai", "Kaiti SC", "STKaiti", KaiTi, serif',
  },
  {
    id: "mono",
    label: "等宽极客",
    css: '"Cascadia Code", "JetBrains Mono", Consolas, monospace',
  },
];

export const FONT_WEIGHT_OPTIONS: readonly FontWeightOption[] = [
  { value: 300, label: "细体 (300)" },
  { value: 400, label: "常规 (400)" },
  { value: 500, label: "中等 (500)" },
  { value: 600, label: "半粗 (600)" },
  { value: 700, label: "粗体 (700)" },
];

export function resolveFontFamilyPreset(id: string): FontFamilyPreset {
  return FONT_FAMILY_PRESETS.find((f) => f.id === id) ?? FONT_FAMILY_PRESETS[0];
}
