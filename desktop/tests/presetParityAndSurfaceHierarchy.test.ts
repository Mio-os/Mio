import { describe, expect, it } from "vitest";
import { generateM3Palette, type M3SchemeVariant } from "../src/designsystem/color/m3Generator";
import {
  THEME_PRESETS,
  type MioPalette,
  type ThemePresetId,
} from "../src/designsystem/color/presets";

const PRESET_IDS: readonly ThemePresetId[] = [
  "claude",
  "holst",
  "pine_ink",
  "inkstone",
  "indigo",
];

const M3_VARIANTS: readonly M3SchemeVariant[] = [
  "tonal_spot",
  "vibrant",
  "expressive",
  "fidelity",
  "neutral",
];

function parseHexRgb(hex: string): [number, number, number] {
  const match = /^#([0-9a-fA-F]{6})$/.exec(hex.trim());
  if (!match) {
    throw new Error(`Expected #RRGGBB hex color, received "${hex}"`);
  }
  const value = Number.parseInt(match[1], 16);
  return [(value >> 16) & 0xff, (value >> 8) & 0xff, value & 0xff];
}

function linearizeChannel(channel255: number): number {
  const srgb = channel255 / 255;
  return srgb <= 0.03928 ? srgb / 12.92 : ((srgb + 0.055) / 1.055) ** 2.4;
}

function relativeLuminance(hex: string): number {
  const [r, g, b] = parseHexRgb(hex);
  return (
    0.2126 * linearizeChannel(r) +
    0.7152 * linearizeChannel(g) +
    0.0722 * linearizeChannel(b)
  );
}

function contrastRatio(hexA: string, hexB: string): number {
  const lumA = relativeLuminance(hexA);
  const lumB = relativeLuminance(hexB);
  const lighter = Math.max(lumA, lumB);
  const darker = Math.min(lumA, lumB);
  return (lighter + 0.05) / (darker + 0.05);
}

function rgbEuclideanDistance(hexA: string, hexB: string): number {
  const [r1, g1, b1] = parseHexRgb(hexA);
  const [r2, g2, b2] = parseHexRgb(hexB);
  return Math.hypot(r1 - r2, g1 - g2, b1 - b2);
}

function assertDarkSurfaceHierarchy(label: string, dark: MioPalette): void {
  const steps = [
    ["bg", dark.bg],
    ["surfaceLow", dark.surfaceLow],
    ["surface", dark.surface],
    ["surfaceContainer", dark.surfaceContainer],
    ["surfaceHigh", dark.surfaceHigh],
    ["surfaceHighest", dark.surfaceHighest],
  ] as const;

  const uniqueHexes = new Set(steps.map(([, hex]) => hex.toUpperCase()));
  expect(
    uniqueHexes.size,
    `${label}: all 6 dark surface slots must be distinct (${steps.map(([k, v]) => `${k}=${v}`).join(", ")})`,
  ).toBe(6);

  for (let i = 0; i < steps.length - 1; i++) {
    const [curKey, curHex] = steps[i];
    const [nextKey, nextHex] = steps[i + 1];
    expect(
      relativeLuminance(curHex),
      `${label}: luminance(${curKey}=${curHex}) < luminance(${nextKey}=${nextHex})`,
    ).toBeLessThan(relativeLuminance(nextHex));
  }
}

describe("T05: 预设色板对比度对等与暗色表面阶梯", () => {
  describe("1. 暗色表面阶梯严禁坍塌", () => {
    it.each(PRESET_IDS)(
      "预设 %s 的暗色 6 阶表面各不相同且亮度严格递增 (bg < surfaceLow < surface < surfaceContainer < surfaceHigh < surfaceHighest)",
      (presetId) => {
        const preset = THEME_PRESETS[presetId];
        expect(preset).toBeDefined();
        assertDarkSurfaceHierarchy(`preset:${presetId}`, preset.dark);
      },
    );

    it.each(M3_VARIANTS)(
      'generateM3Palette("#C96442", true, %s) 的暗色 6 阶表面各不相同且亮度严格递增',
      (variant) => {
        const generatedDark = generateM3Palette("#C96442", true, variant);
        assertDarkSurfaceHierarchy(`m3:"#C96442":${variant}`, generatedDark);
      },
    );

    it("THEME_PRESETS.claude 与 Android ClaudePreset 关键色值保持跨端一致", () => {
      const { light, dark } = THEME_PRESETS.claude;
      expect(light.primary.toUpperCase()).toBe("#B85434");
      expect(light.primaryContainer.toUpperCase()).toBe("#FADCD0");
      expect(light.secondaryContainer.toUpperCase()).toBe("#F5DDD2");
      expect(dark.primary.toUpperCase()).toBe("#E4906E");
      expect(dark.primaryContainer.toUpperCase()).toBe("#7A3620");
      expect(dark.secondaryContainer.toUpperCase()).toBe("#5A382A");
    });
  });

  describe("2. 浅色与深色 WCAG 对比度及 secondaryContainer 辨识度", () => {
    const presetModes = PRESET_IDS.flatMap((presetId) => [
      { presetId, mode: "light" as const },
      { presetId, mode: "dark" as const },
    ]);

    it.each(presetModes)(
      "预设 $presetId ($mode) 满足 primary/outline/danger WCAG 对比度最低要求",
      ({ presetId, mode }) => {
        const palette = THEME_PRESETS[presetId][mode];
        expect(
          contrastRatio(palette.primary, palette.onPrimary),
          `${presetId}.${mode}: contrast(primary=${palette.primary}, onPrimary=${palette.onPrimary})`,
        ).toBeGreaterThanOrEqual(4.5);
        expect(
          contrastRatio(palette.outline, palette.bg),
          `${presetId}.${mode}: contrast(outline=${palette.outline}, bg=${palette.bg})`,
        ).toBeGreaterThanOrEqual(3.5);
        expect(
          contrastRatio(palette.danger, palette.onDanger),
          `${presetId}.${mode}: contrast(danger=${palette.danger}, onDanger=${palette.onDanger})`,
        ).toBeGreaterThanOrEqual(4.5);
      },
    );

    it.each(presetModes)(
      "预设 $presetId ($mode) 的 secondaryContainer 与 surfaceHigh RGB 欧氏距离 >= 18",
      ({ presetId, mode }) => {
        const palette = THEME_PRESETS[presetId][mode];
        expect(
          rgbEuclideanDistance(palette.secondaryContainer, palette.surfaceHigh),
          `${presetId}.${mode}: distance(secondaryContainer=${palette.secondaryContainer}, surfaceHigh=${palette.surfaceHigh})`,
        ).toBeGreaterThanOrEqual(18);
      },
    );

    it.each(["light", "dark"] as const)(
      "claude (%s) 的 secondaryContainer 必须保留暖赤陶色相 (r > g > b 且 r - b >= 24)",
      (mode) => {
        const palette = THEME_PRESETS.claude[mode];
        const [r, g, b] = parseHexRgb(palette.secondaryContainer);
        expect(
          r,
          `claude.${mode}.secondaryContainer=${palette.secondaryContainer}: r > g`,
        ).toBeGreaterThan(g);
        expect(
          g,
          `claude.${mode}.secondaryContainer=${palette.secondaryContainer}: g > b`,
        ).toBeGreaterThan(b);
        expect(
          r - b,
          `claude.${mode}.secondaryContainer=${palette.secondaryContainer}: r - b >= 24`,
        ).toBeGreaterThanOrEqual(24);
      },
    );
  });
});
