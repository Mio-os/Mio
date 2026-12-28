/**
 * 桌面端聊天正文无障碍阅读字号与字重预设唯一真相源（归属 `designsystem/theme/`）：
 * 字体家族（`--mio-font-ui` / `--mio-font-mono` / `--mio-chat-font-family`）由当前激活 `StylePack`
 * 1:1 统一决定，此处仅保留跨风格通用的个人阅读字号与字重刻度。
 */

export interface FontWeightOption {
  readonly value: number;
  readonly label: string;
}

export const DEFAULT_CHAT_FONT_SIZE = 14.5;
export const DEFAULT_CHAT_FONT_WEIGHT = 400;

export const FONT_WEIGHT_OPTIONS: readonly FontWeightOption[] = [
  { value: 300, label: "细体 (300)" },
  { value: 400, label: "常规 (400)" },
  { value: 500, label: "中等 (500)" },
  { value: 600, label: "半粗 (600)" },
  { value: 700, label: "粗体 (700)" },
];
