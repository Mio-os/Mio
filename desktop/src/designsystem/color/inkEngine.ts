/**
 * 桌面端文字墨水原料表（归属 L1 `designsystem/color/`）：
 * - 保留全部 4 套用户自选纯色 / 多段渐变文字外观不变；
 * - 彻底废弃旁路直写 DOM 的 `applyInkPackToDocument` 与硬编码 Claude fallback 色，
 *   全部槽位作为 `BaseColorInput.ink` 原料喂入 `StylePack.resolveColors` 统一产出 `ResolvedStyleColors.ink`。
 */

export type InkPackId = "standard" | "sunset_silk" | "aurora_mist" | "jade_ink";

export type InkSlot = "heading" | "metric" | "assistant" | "thinking";

export type InkPackSlotSpec =
  | { readonly kind: "solid"; readonly tone: "primary" | "muted" }
  | { readonly kind: "gradient"; readonly css: string; readonly tone: "primary" | "muted" };

export interface InkPackDefinition {
  readonly id: InkPackId;
  readonly label: string;
  /** 迷你墨水色卡底部英文艺术字标识 */
  readonly scriptName: string;
  /** 组成该文字渐变的真实色标（纯色模式为空数组，表示跟随当前主题单色） */
  readonly stops: readonly string[];
  /** 迷你墨水卡内单枚胶囊的渐变/纯色填充 */
  readonly previewCss: string;
  /** 底部艺术字启用高亮时的渐变文字填充（纯色模式为 null，走主题主色 var(--mio-accent)） */
  readonly textGradientCss: string | null;
  /** 选中时四芒星细线的高亮色（纯色模式为 null，走 var(--mio-accent)） */
  readonly starAccentHex: string | null;
  /** 迷你墨水卡反向渐变底板（纯色模式为 null，走自适应语义中性底） */
  readonly backdrop: { readonly top: string; readonly mid: string; readonly bottom: string } | null;
  readonly light: Readonly<Record<InkSlot, InkPackSlotSpec>>;
  readonly dark: Readonly<Record<InkSlot, InkPackSlotSpec>>;
}

const SOLID_STANDARD: Readonly<Record<InkSlot, InkPackSlotSpec>> = Object.freeze({
  heading: { kind: "solid", tone: "primary" },
  metric: { kind: "solid", tone: "primary" },
  assistant: { kind: "solid", tone: "primary" },
  thinking: { kind: "solid", tone: "muted" },
});

export const INK_PACK_LIST: readonly InkPackDefinition[] = Object.freeze([
  {
    id: "standard",
    label: "主题纯色",
    scriptName: "Standard",
    stops: [],
    previewCss: "linear-gradient(90deg, var(--mio-text) 0%, var(--mio-text-muted) 100%)",
    textGradientCss: null,
    starAccentHex: null,
    backdrop: null,
    light: SOLID_STANDARD,
    dark: SOLID_STANDARD,
  },
  {
    id: "sunset_silk",
    label: "落日绯金",
    scriptName: "Sunset Silk",
    stops: ["#E4906E", "#F4C08E", "#E58BA6"],
    previewCss: "linear-gradient(90deg, #E4906E 0%, #F4C08E 52%, #E58BA6 100%)",
    textGradientCss: "linear-gradient(110deg, #F4A582 0%, #FAD0A0 52%, #F39BB7 100%)",
    starAccentHex: "#F4C08E",
    backdrop: { top: "#D9B0A6", mid: "#8B4D4E", bottom: "#421D27" },
    light: {
      heading: {
        kind: "gradient",
        css: "linear-gradient(110deg, #A34525 0%, #C96442 55%, #A63B68 100%)",
        tone: "primary",
      },
      metric: {
        kind: "gradient",
        css: "linear-gradient(120deg, #B84A27 0%, #D97943 58%, #B2406E 100%)",
        tone: "primary",
      },
      assistant: {
        kind: "gradient",
        css: "linear-gradient(135deg, #2D2420 0%, #6D3422 52%, #3D2832 100%)",
        tone: "primary",
      },
      thinking: {
        kind: "gradient",
        css: "linear-gradient(120deg, #7D594B 0%, #9E634D 60%, #7C5868 100%)",
        tone: "muted",
      },
    },
    dark: {
      heading: {
        kind: "gradient",
        css: "linear-gradient(110deg, #F6EDE4 0%, #F2B08F 55%, #F09FB8 100%)",
        tone: "primary",
      },
      metric: {
        kind: "gradient",
        css: "linear-gradient(120deg, #FFE6D4 0%, #F3A982 55%, #F199B6 100%)",
        tone: "primary",
      },
      assistant: {
        kind: "gradient",
        css: "linear-gradient(135deg, #F5EFE8 0%, #F5CBB6 55%, #ECC4D4 100%)",
        tone: "primary",
      },
      thinking: {
        kind: "gradient",
        css: "linear-gradient(120deg, #CFC4BC 0%, #DCA894 55%, #CFA2B6 100%)",
        tone: "muted",
      },
    },
  },
  {
    id: "aurora_mist",
    label: "极光流彩",
    scriptName: "Aurora Mist",
    stops: ["#7CB8F7", "#B49DF8", "#8CE2C8"],
    previewCss: "linear-gradient(90deg, #7CB8F7 0%, #B49DF8 52%, #8CE2C8 100%)",
    textGradientCss: "linear-gradient(110deg, #91C6FF 0%, #C5B2FF 52%, #9AF0D6 100%)",
    starAccentHex: "#B49DF8",
    backdrop: { top: "#9EB7D8", mid: "#4F4A84", bottom: "#211E44" },
    light: {
      heading: {
        kind: "gradient",
        css: "linear-gradient(110deg, #2457A7 0%, #6346B5 55%, #1E7A6C 100%)",
        tone: "primary",
      },
      metric: {
        kind: "gradient",
        css: "linear-gradient(120deg, #2A63BC 0%, #714BC6 55%, #1E8271 100%)",
        tone: "primary",
      },
      assistant: {
        kind: "gradient",
        css: "linear-gradient(135deg, #1E2838 0%, #3F3268 52%, #1E3E39 100%)",
        tone: "primary",
      },
      thinking: {
        kind: "gradient",
        css: "linear-gradient(120deg, #4E6482 0%, #6D5B94 58%, #47746B 100%)",
        tone: "muted",
      },
    },
    dark: {
      heading: {
        kind: "gradient",
        css: "linear-gradient(110deg, #D9EBFF 0%, #C8B7FF 52%, #A6F0DC 100%)",
        tone: "primary",
      },
      metric: {
        kind: "gradient",
        css: "linear-gradient(120deg, #9FD0FF 0%, #C4AEFF 52%, #92ECD4 100%)",
        tone: "primary",
      },
      assistant: {
        kind: "gradient",
        css: "linear-gradient(135deg, #E8F1FC 0%, #DDD3FA 55%, #D2F4EA 100%)",
        tone: "primary",
      },
      thinking: {
        kind: "gradient",
        css: "linear-gradient(120deg, #A9BFD8 0%, #BDB2DC 55%, #9FD0C3 100%)",
        tone: "muted",
      },
    },
  },
  {
    id: "jade_ink",
    label: "松烟青岚",
    scriptName: "Jade Ink",
    stops: ["#4D9E86", "#86C5B2", "#A6C8E2"],
    previewCss: "linear-gradient(90deg, #4D9E86 0%, #86C5B2 55%, #A6C8E2 100%)",
    textGradientCss: "linear-gradient(110deg, #69C2A8 0%, #9EE0CB 55%, #B4D7F2 100%)",
    starAccentHex: "#86C5B2",
    backdrop: { top: "#98C4BF", mid: "#3B6B6B", bottom: "#173438" },
    light: {
      heading: {
        kind: "gradient",
        css: "linear-gradient(110deg, #1E5D4B 0%, #2E7D68 56%, #2F6086 100%)",
        tone: "primary",
      },
      metric: {
        kind: "gradient",
        css: "linear-gradient(120deg, #1B6852 0%, #378A72 58%, #2E6A94 100%)",
        tone: "primary",
      },
      assistant: {
        kind: "gradient",
        css: "linear-gradient(135deg, #1C2B27 0%, #264A40 55%, #233849 100%)",
        tone: "primary",
      },
      thinking: {
        kind: "gradient",
        css: "linear-gradient(120deg, #4E6D64 0%, #5B7E74 58%, #546F84 100%)",
        tone: "muted",
      },
    },
    dark: {
      heading: {
        kind: "gradient",
        css: "linear-gradient(110deg, #E2F5EE 0%, #99DEC9 55%, #B5D9F2 100%)",
        tone: "primary",
      },
      metric: {
        kind: "gradient",
        css: "linear-gradient(120deg, #C7F2E3 0%, #86D6BE 55%, #A1CFF0 100%)",
        tone: "primary",
      },
      assistant: {
        kind: "gradient",
        css: "linear-gradient(135deg, #ECF5F2 0%, #C7E8DE 55%, #D2E6F5 100%)",
        tone: "primary",
      },
      thinking: {
        kind: "gradient",
        css: "linear-gradient(120deg, #AECAC1 0%, #96BFB2 55%, #A5BDD1 100%)",
        tone: "muted",
      },
    },
  },
]);

export const INK_PACK_MAP = new Map<InkPackId, InkPackDefinition>(
  INK_PACK_LIST.map((p) => [p.id, p]),
);

export function findInkPack(id: string): InkPackDefinition | undefined {
  return INK_PACK_MAP.get(id as InkPackId);
}
