/**
 * 桌面端全局文字墨水与字体渐变派发引擎（InkEngine）：
 * 补齐安卓端此前唯一未统一收口的「字体颜色」层，并原生支持纯色与多段渐变文字
 * （如正文渐变、思考流渐变、主页大数字指标渐变），未来接入材质包可按槽位一键替换。
 */

export type InkPackId = "standard" | "sunset_silk" | "aurora_mist" | "jade_ink";

export type InkSlot = "heading" | "metric" | "assistant" | "thinking";

export type InkFill =
  | { kind: "solid"; color: string }
  | { kind: "gradient"; css: string; fallback: string };

export interface InkPackDefinition {
  id: InkPackId;
  label: string;
  previewCss: string;
  light: Record<InkSlot, InkFill>;
  dark: Record<InkSlot, InkFill>;
}

const SOLID_STANDARD: Record<InkSlot, InkFill> = {
  heading: { kind: "solid", color: "var(--mio-text)" },
  metric: { kind: "solid", color: "var(--mio-text)" },
  assistant: { kind: "solid", color: "var(--mio-text)" },
  thinking: { kind: "solid", color: "var(--mio-text-muted)" },
};

export const INK_PACK_LIST: readonly InkPackDefinition[] = [
  {
    id: "standard",
    label: "主题纯色",
    previewCss: "linear-gradient(120deg, var(--mio-text) 0%, var(--mio-text-muted) 100%)",
    light: SOLID_STANDARD,
    dark: SOLID_STANDARD,
  },
  {
    id: "sunset_silk",
    label: "落日绯金",
    previewCss: "linear-gradient(120deg, #E4906E 0%, #F4C08E 52%, #E58BA6 100%)",
    light: {
      heading: { kind: "gradient", css: "linear-gradient(110deg, #A34525 0%, #C96442 55%, #A63B68 100%)", fallback: "#262624" },
      metric: { kind: "gradient", css: "linear-gradient(120deg, #B84A27 0%, #D97943 58%, #B2406E 100%)", fallback: "#262624" },
      assistant: { kind: "gradient", css: "linear-gradient(135deg, #2D2420 0%, #6D3422 52%, #3D2832 100%)", fallback: "#262624" },
      thinking: { kind: "gradient", css: "linear-gradient(120deg, #7D594B 0%, #9E634D 60%, #7C5868 100%)", fallback: "#6F675C" },
    },
    dark: {
      heading: { kind: "gradient", css: "linear-gradient(110deg, #F6EDE4 0%, #F2B08F 55%, #F09FB8 100%)", fallback: "#EDEAE3" },
      metric: { kind: "gradient", css: "linear-gradient(120deg, #FFE6D4 0%, #F3A982 55%, #F199B6 100%)", fallback: "#EDEAE3" },
      assistant: { kind: "gradient", css: "linear-gradient(135deg, #F5EFE8 0%, #F5CBB6 55%, #ECC4D4 100%)", fallback: "#EDEAE3" },
      thinking: { kind: "gradient", css: "linear-gradient(120deg, #CFC4BC 0%, #DCA894 55%, #CFA2B6 100%)", fallback: "#CBC5B8" },
    },
  },
  {
    id: "aurora_mist",
    label: "极光流彩",
    previewCss: "linear-gradient(120deg, #7CB8F7 0%, #B49DF8 52%, #8CE2C8 100%)",
    light: {
      heading: { kind: "gradient", css: "linear-gradient(110deg, #2457A7 0%, #6346B5 55%, #1E7A6C 100%)", fallback: "#262624" },
      metric: { kind: "gradient", css: "linear-gradient(120deg, #2A63BC 0%, #714BC6 55%, #1E8271 100%)", fallback: "#262624" },
      assistant: { kind: "gradient", css: "linear-gradient(135deg, #1E2838 0%, #3F3268 52%, #1E3E39 100%)", fallback: "#262624" },
      thinking: { kind: "gradient", css: "linear-gradient(120deg, #4E6482 0%, #6D5B94 58%, #47746B 100%)", fallback: "#6F675C" },
    },
    dark: {
      heading: { kind: "gradient", css: "linear-gradient(110deg, #D9EBFF 0%, #C8B7FF 52%, #A6F0DC 100%)", fallback: "#EDEAE3" },
      metric: { kind: "gradient", css: "linear-gradient(120deg, #9FD0FF 0%, #C4AEFF 52%, #92ECD4 100%)", fallback: "#EDEAE3" },
      assistant: { kind: "gradient", css: "linear-gradient(135deg, #E8F1FC 0%, #DDD3FA 55%, #D2F4EA 100%)", fallback: "#EDEAE3" },
      thinking: { kind: "gradient", css: "linear-gradient(120deg, #A9BFD8 0%, #BDB2DC 55%, #9FD0C3 100%)", fallback: "#CBC5B8" },
    },
  },
  {
    id: "jade_ink",
    label: "松烟青岚",
    previewCss: "linear-gradient(120deg, #4D9E86 0%, #86C5B2 55%, #A6C8E2 100%)",
    light: {
      heading: { kind: "gradient", css: "linear-gradient(110deg, #1E5D4B 0%, #2E7D68 56%, #2F6086 100%)", fallback: "#262624" },
      metric: { kind: "gradient", css: "linear-gradient(120deg, #1B6852 0%, #378A72 58%, #2E6A94 100%)", fallback: "#262624" },
      assistant: { kind: "gradient", css: "linear-gradient(135deg, #1C2B27 0%, #264A40 55%, #233849 100%)", fallback: "#262624" },
      thinking: { kind: "gradient", css: "linear-gradient(120deg, #4E6D64 0%, #5B7E74 58%, #546F84 100%)", fallback: "#6F675C" },
    },
    dark: {
      heading: { kind: "gradient", css: "linear-gradient(110deg, #E2F5EE 0%, #99DEC9 55%, #B5D9F2 100%)", fallback: "#EDEAE3" },
      metric: { kind: "gradient", css: "linear-gradient(120deg, #C7F2E3 0%, #86D6BE 55%, #A1CFF0 100%)", fallback: "#EDEAE3" },
      assistant: { kind: "gradient", css: "linear-gradient(135deg, #ECF5F2 0%, #C7E8DE 55%, #D2E6F5 100%)", fallback: "#EDEAE3" },
      thinking: { kind: "gradient", css: "linear-gradient(120deg, #AECAC1 0%, #96BFB2 55%, #A5BDD1 100%)", fallback: "#CBC5B8" },
    },
  },
];

export const INK_PACK_MAP = new Map<InkPackId, InkPackDefinition>(
  INK_PACK_LIST.map((p) => [p.id, p]),
);

const INK_SLOTS: readonly InkSlot[] = ["heading", "metric", "assistant", "thinking"];

/** 将当前墨水包派发至 `:root`，支持纯色与梯度文字零侵入切换。 */
export function applyInkPackToDocument(packId: InkPackId, isDark: boolean) {
  const root = document.documentElement;
  const pack = INK_PACK_MAP.get(packId) ?? INK_PACK_LIST[0];
  const palette = isDark ? pack.dark : pack.light;

  root.dataset.inkPack = pack.id;
  for (const slot of INK_SLOTS) {
    const fill = palette[slot];
    if (fill.kind === "gradient") {
      root.style.setProperty(`--mio-ink-${slot}-color`, fill.fallback);
      root.style.setProperty(`--mio-ink-${slot}-bg`, fill.css);
      root.dataset[`ink${slot[0].toUpperCase()}${slot.slice(1)}Mode`] = "gradient";
    } else {
      root.style.setProperty(`--mio-ink-${slot}-color`, fill.color);
      root.style.setProperty(`--mio-ink-${slot}-bg`, "none");
      root.dataset[`ink${slot[0].toUpperCase()}${slot.slice(1)}Mode`] = "solid";
    }
  }
}
