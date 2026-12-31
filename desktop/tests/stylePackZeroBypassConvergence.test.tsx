import fs from "node:fs";
import path from "node:path";
import { act, cleanup, fireEvent, render } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { initializeDesktopStyleSystem } from "@/bootstrapStyleSystem";
import {
  APP_TEXT_COLOR_KEYS,
  applyResolvedStylePackToDocument,
  buildStyleKitCssRule,
  Checkbox,
  CODE_HIGHLIGHT_KEYS,
  codeHighlightCssVarName,
  COLOR_SCHEME_48_KEYS,
  EXTEND_COLOR_KEYS,
  extendColorCssVarName,
  getAllStylePacks,
  getColorCatalogFacade,
  NumberField,
  OptionRow,
  resolveStylePack,
  scheme48CssVarName,
  setDevStylePacksEnabled,
  StylePackProvider,
  textColorCssVarName,
  validateResolvedStyleColors,
  type StylePack,
} from "@/designsystem";
import { FluidPreviewCard } from "@/designsystem/packs/fluid/FluidPreviewCard";
import { M3ePreviewCard } from "@/designsystem/packs/m3e/M3ePreviewCard";
import { HomeTrendChart } from "@/features/home/HomeTrendChart";
import { InkSwatchCard } from "@/features/settings/InkSwatchCard";
import { ThemeSwatchCard } from "@/features/settings/ThemeSwatchCard";
import { mioCodePlugin } from "@/shared/render/MarkdownRenderer";
import { LockScreenBackdropView } from "@/shell/AuthLockBackdrop";

const DESKTOP_ROOT = path.resolve(__dirname, "..");
const STYLES_DIR = path.join(DESKTOP_ROOT, "src/designsystem/core/styles");

function parseCompiledKitModePins(css: string, kitId: string, mode: "light" | "dark"): Map<string, string> {
  const cleaned = css.replace(/\/\*[\s\S]*?\*\//g, "");
  const out = new Map<string, string>();
  const baseSel = `:root[data-style-kit="${kitId}"]`;
  const modeSel = `:root[data-style-kit="${kitId}"][data-mode="${mode}"]`;

  for (const match of cleaned.matchAll(/([^{}]+)\{([^{}]*)\}/g)) {
    const sel = match[1].trim();
    if (sel !== baseSel && sel !== modeSel) continue;
    for (const decl of match[2].matchAll(/(--mio-[a-z0-9-]+)\s*:\s*([^;]+);/g)) {
      out.set(decl[1], decl[2].trim().replace(/\s+/g, " "));
    }
  }
  return out;
}

function parseHexRgb(hex: string): [number, number, number] {
  const m = hex.trim().match(/^#([0-9a-fA-F]{6})$/);
  if (!m) throw new Error(`Expected #RRGGBB hex, got "${hex}"`);
  return [
    parseInt(m[1].slice(0, 2), 16),
    parseInt(m[1].slice(2, 4), 16),
    parseInt(m[1].slice(4, 6), 16),
  ];
}

function relativeLuminance([r, g, b]: [number, number, number]): number {
  const lin = (v: number) => {
    const s = v / 255;
    return s <= 0.03928 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4;
  };
  return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
}

function blendOver(
  fg: [number, number, number],
  bg: [number, number, number],
  alpha: number,
): [number, number, number] {
  return [
    Math.round(fg[0] * alpha + bg[0] * (1 - alpha)),
    Math.round(fg[1] * alpha + bg[1] * (1 - alpha)),
    Math.round(fg[2] * alpha + bg[2] * (1 - alpha)),
  ];
}

function wcagContrast(fg: [number, number, number], bg: [number, number, number]): number {
  const l1 = relativeLuminance(fg);
  const l2 = relativeLuminance(bg);
  const hi = Math.max(l1, l2);
  const lo = Math.min(l1, l2);
  return (hi + 0.05) / (lo + 0.05);
}

describe("Desktop Zero-Bypass Convergence Suite (T-D1 .. T-D5)", () => {
  beforeEach(() => {
    initializeDesktopStyleSystem();
  });

  afterEach(async () => {
    cleanup();
    await setDevStylePacksEnabled(false);
    document.documentElement.removeAttribute("style");
    for (const k of Object.keys(document.documentElement.dataset)) {
      delete document.documentElement.dataset[k];
    }
  });

  it("T-D1: all 6 packs × light/dark produce zero invalid 'none, ...' CSS, zero soft rgba/blur leaks in E-Ink & Brutalist, and full Neumorphism lockscreen/card pins", async () => {
    await setDevStylePacksEnabled(true);
    const packs = getAllStylePacks();
    expect(packs.map((p) => p.id).sort()).toEqual([
      "dev_brutalist",
      "dev_eink",
      "mio_fluid",
      "mio_liquid_glass",
      "mio_m3e",
      "mio_neumorphism",
    ]);

    for (const pack of packs) {
      const css = buildStyleKitCssRule(pack);
      for (const mode of ["light", "dark"] as const) {
        const pins = parseCompiledKitModePins(css, pack.id, mode);
        expect(pins.size).toBeGreaterThan(50);

        for (const [key, val] of pins) {
          expect(val, `${pack.id}[${mode}] ${key} has invalid compound 'none,'`).not.toMatch(
            /\bnone\s*,|,\s*none\b/i,
          );
          if (pack.id === "dev_eink") {
            expect(val, `dev_eink[${mode}] ${key} leaks rgba(`).not.toMatch(/rgba\(/i);
            expect(val, `dev_eink[${mode}] ${key} leaks blur(`).not.toMatch(/blur\(/i);
            if (key === "--mio-highlight-top" || key.includes("shadow")) {
              expect(val, `dev_eink[${mode}] ${key} must be 'none'`).toBe("none");
            }
          }
          if (pack.id === "dev_brutalist") {
            expect(val, `dev_brutalist[${mode}] ${key} leaks soft rgba(`).not.toMatch(/rgba\(/i);
            expect(val, `dev_brutalist[${mode}] ${key} leaks blur(`).not.toMatch(/blur\(/i);
          }
        }

        if (pack.id === "dev_eink") {
          expect(pins.get("--mio-lock-orb-blur")).toBe("0px");
          expect(pins.get("--mio-shadow-switch-thumb")).toBe("none");
          expect(pins.get("--mio-shadow-switch-track")).toBe("none");
          expect(pins.get("--mio-shadow-switch-track-checked")).toBe("none");
        }

        if (pack.id === "dev_brutalist") {
          for (const pin of [
            "--mio-shadow-control",
            "--mio-shadow-icon",
            "--mio-nav-active-shadow",
            "--mio-shadow-nav-parent",
            "--mio-shadow-nav-child",
          ]) {
            expect(pins.get(pin), `dev_brutalist[${mode}] ${pin}`).toBe(
              "var(--mio-pack-brutalist-shadow-sm)",
            );
          }
          expect(pins.get("--mio-shadow-switch-thumb")).toBe("none");
          expect(pins.get("--mio-shadow-switch-track")).toBe("none");
          expect(pins.get("--mio-shadow-switch-track-checked")).toBe("none");
        }

        if (pack.id === "mio_m3e") {
          expect(pins.get("--mio-modal-scrim-backdrop")).toBe("none");
          expect(pins.get("--mio-lock-scrim-backdrop")).toBe("none");
          expect(pins.get("--mio-lock-orb-blur")).toBe("0px");
          expect(pins.get("--mio-lock-capsule-recessed-filter")).toBe("none");
        }

        if (pack.id === "mio_neumorphism") {
          expect(pins.get("--mio-modal-scrim-backdrop")).toBe("none");
          expect(pins.get("--mio-lock-scrim-backdrop")).toBe("none");
          expect(pins.get("--mio-lock-orb-blur")).toBe("0px");
          expect(pins.get("--mio-lock-capsule-bg")).toBe("var(--mio-neu-base)");
          expect(pins.get("--mio-lock-capsule-border")).toBe("transparent");
          expect(pins.get("--mio-lock-capsule-shadow")).toBe("var(--mio-neu-shadow-float)");
          expect(pins.get("--mio-lock-modal-shadow")).toBe("var(--mio-neu-shadow-float)");
          expect(pins.get("--mio-select-surface-shadow")).toBe("var(--mio-neu-shadow-float)");
          expect(pins.get("--mio-shadow-card")).toBe("var(--mio-neu-shadow-card)");
        }
      }
    }
  });

  it("T-D2: FluidPreviewCard & M3ePreviewCard isolate their own shadow pins when :root is dev_brutalist or dev_eink", async () => {
    await setDevStylePacksEnabled(true);
    const catalog = getColorCatalogFacade();
    const fluid = resolveStylePack("mio_fluid");
    const m3e = resolveStylePack("mio_m3e");
    const shadowKeys = [
      "--mio-highlight-top",
      "--mio-shadow-card",
      "--mio-shadow-float",
      "--mio-shadow-pill",
    ] as const;

    for (const hostPackId of ["dev_brutalist", "dev_eink"] as const) {
      for (const isDark of [false, true]) {
        const input = catalog.resolveBaseColorInput("indigo", isDark, null, "tonal_spot", "standard");
        applyResolvedStylePackToDocument(resolveStylePack(hostPackId), input, null);
        const fluidExpected = isDark ? fluid.darkPins : fluid.lightPins;
        const m3eExpected = isDark ? m3e.darkPins : m3e.lightPins;

        const fluidView = render(<FluidPreviewCard baseInput={input} />);
        const m3eView = render(<M3ePreviewCard baseInput={input} />);

        const fluidEl = fluidView.container.firstElementChild as HTMLElement;
        const m3eEl = m3eView.container.firstElementChild as HTMLElement;
        for (const k of shadowKeys) {
          expect(fluidEl.style.getPropertyValue(k).trim(), `${hostPackId}[${isDark}] fluid ${k}`).toBe(
            fluidExpected[k] ?? fluid.controlPins[k],
          );
          expect(m3eEl.style.getPropertyValue(k).trim(), `${hostPackId}[${isDark}] m3e ${k}`).toBe(
            m3eExpected[k] ?? m3e.controlPins[k],
          );
        }
        fluidView.unmount();
        m3eView.unmount();
      }
    }
  });

  it("T-D3: InkSwatchCard foreground passes WCAG AA >= 4.5:1 across all 6 packs × light/dark × seeds, and swatch cards escape BrutalistButton uppercase", async () => {
    await setDevStylePacksEnabled(true);
    const catalog = getColorCatalogFacade();
    const inkPacks = catalog.inkPacks();
    const gradientPacks = inkPacks.filter((p) => p.backdrop !== null);
    expect(gradientPacks.length).toBeGreaterThanOrEqual(3);

    const swatchCss = fs.readFileSync(path.join(STYLES_DIR, "swatchDeck.css"), "utf8");
    expect(swatchCss).toContain("@layer components");
    expect(swatchCss).not.toContain("var(--mio-accent-fg)");
    expect(swatchCss).toContain("var(--mio-swatch-ink-fg)");
    expect(swatchCss).toMatch(
      /\.mio-ink-card--standard\[data-active="true"\]\s+\.mio-ink-signature\s*\{\s*color:\s*var\(--mio-swatch-ink-fg\);/,
    );

    for (const pack of getAllStylePacks()) {
      for (const isDark of [false, true]) {
        for (const seed of [null, "#FF3366", "#10B981"]) {
          const input = catalog.resolveBaseColorInput("claude", isDark, seed, "tonal_spot", "sunset_silk");
          const { resolvedColors } = applyResolvedStylePackToDocument(pack, input, null);
          const fgHex = document.documentElement.style.getPropertyValue("--mio-swatch-ink-fg").trim();
          expect(fgHex).toBe(resolvedColors.swatchInkFg);
          const fgRgb = parseHexRgb(fgHex);

          // Active "standard" InkSwatchCard uses --mio-swatch-ink-fg over the bottom dark gradient stop
          const accentRgb = parseHexRgb(resolvedColors.accent);
          const standardBottomRgb = isDark
            ? blendOver(accentRgb, parseHexRgb(resolvedColors.bg), 0.12)
            : blendOver(accentRgb, parseHexRgb(resolvedColors.text), 0.18);
          const standardActiveContrast = wcagContrast(fgRgb, standardBottomRgb);
          expect(
            standardActiveContrast,
            `${pack.id}[${isDark ? "dark" : "light"}] standard active signature contrast`,
          ).toBeGreaterThanOrEqual(4.5);

          for (const ink of gradientPacks) {
            const midRgb = parseHexRgb(ink.backdrop!.mid);
            const botRgb = parseHexRgb(ink.backdrop!.bottom);
            const stopContrast = wcagContrast(blendOver(fgRgb, midRgb, 0.92), midRgb);
            const sigContrast = wcagContrast(blendOver(fgRgb, botRgb, 0.78), botRgb);
            expect(
              stopContrast,
              `${pack.id}[${isDark ? "dark" : "light"}] ${ink.id} stop-hex contrast`,
            ).toBeGreaterThanOrEqual(4.5);
            expect(
              sigContrast,
              `${pack.id}[${isDark ? "dark" : "light"}] ${ink.id} signature contrast`,
            ).toBeGreaterThanOrEqual(4.5);
          }
        }
      }
    }

    // Swatch cards must NOT render through BrutalistButton (no uppercase/tracking-wider override on cursive wordmarks)
    const brutalist = resolveStylePack("dev_brutalist");
    const deck = catalog.buildPresetSwatchDeck("claude");
    const view = render(
      <StylePackProvider pack={brutalist}>
        <ThemeSwatchCard deck={deck} active={false} onSelect={() => {}} />
        <InkSwatchCard pack={gradientPacks[0]} active={false} onSelect={() => {}} />
      </StylePackProvider>,
    );
    const buttons = view.container.querySelectorAll("button");
    expect(buttons).toHaveLength(2);
    for (const btn of buttons) {
      expect(btn.className).not.toContain("uppercase");
      expect(btn.className).not.toContain("tracking-wider");
    }
  });

  it("T-D4 / Wave 1 T4: ResolvedStyleColors 148 槽按 ColorPolicy 生效且全量非空，DOM 仅注入真消费 CSS 变量（0 Write-Only），dev_eink 纯单色 R===G===B，Shiki 输出 var(--mio-code-*)", async () => {
    await setDevStylePacksEnabled(true);
    const catalog = getColorCatalogFacade();
    const srcRoot = path.join(DESKTOP_ROOT, "src");
    const consumerFiles: string[] = [];
    const walkConsumerFiles = (dir: string) => {
      for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
        if (entry.name === "generated") continue;
        const full = path.join(dir, entry.name);
        if (entry.isDirectory()) {
          walkConsumerFiles(full);
          continue;
        }
        if (!/\.(css|ts|tsx)$/.test(entry.name)) continue;
        const rel = path.relative(srcRoot, full).replace(/\\/g, "/");
        if (rel === "designsystem/core/stylePackApplier.ts" || rel === "designsystem/core/styles/index.css") {
          continue;
        }
        consumerFiles.push(full);
      }
    };
    walkConsumerFiles(srcRoot);
    const allConsumerSource = consumerFiles.map((f) => fs.readFileSync(f, "utf8")).join("\n");

    const EXPECTED_DOM_SEMANTIC_VARS = [
      "--mio-bg",
      "--mio-surface",
      "--mio-surface-low",
      "--mio-surface-container",
      "--mio-surface-elevated",
      "--mio-border",
      "--mio-outline",
      "--mio-text",
      "--mio-text-muted",
      "--mio-accent",
      "--mio-accent-fg",
      "--mio-accent-soft",
      "--mio-accent-soft-fg",
      "--mio-user-bubble",
      "--mio-user-bubble-fg",
      "--mio-assistant-bubble",
      "--mio-danger",
      "--mio-danger-fg",
      "--mio-danger-soft",
      "--mio-success",
      "--mio-scrim",
      "--mio-ambient-gradient-scrim",
      "--mio-ambient-image-scrim",
      "--mio-switch-thumb",
      "--mio-swatch-ring",
      "--mio-swatch-ink-fg",
      "--mio-preview-scrim",
      "--mio-folder-trough",
      "--mio-flow-active",
      "--mio-flow-wait",
      "--mio-flow-thinking",
      "--mio-flow-subagent",
      "--mio-flow-pin-glow",
      ...CODE_HIGHLIGHT_KEYS.map(codeHighlightCssVarName),
      "--mio-ink-heading-color",
      "--mio-ink-heading-bg",
      "--mio-ink-metric-color",
      "--mio-ink-metric-bg",
      "--mio-ink-assistant-color",
      "--mio-ink-assistant-bg",
      "--mio-ink-thinking-color",
      "--mio-ink-thinking-bg",
    ];

    // 1. All 6 packs × light/dark:
    //    (a) ResolvedStyleColors holds all 148 valid non-empty slots obeying ColorPolicy;
    //    (b) DOM does NOT receive the 124 write-only --mio-m3-* / --mio-text-role-* / --mio-ext-* vars;
    //    (c) Every emitted semantic/code/flow/ink CSS var has >= 1 real consumer outside index.css & stylePackApplier.ts.
    for (const pack of getAllStylePacks()) {
      for (const isDark of [false, true]) {
        const input = catalog.resolveBaseColorInput("holst", isDark, "#4F6DF5", "vibrant", "standard");
        const { resolvedColors } = applyResolvedStylePackToDocument(pack, input, null);

        // (a) Full 148-slot TypeScript contract check (48 + 8 + 68 + 15 + 5 + 4 = 148)
        expect(Object.keys(resolvedColors.colorScheme)).toHaveLength(48);
        for (const key of COLOR_SCHEME_48_KEYS) {
          expect(resolvedColors.colorScheme[key], `${pack.id}[${isDark}].colorScheme.${key}`).toMatch(/^#[0-9A-Fa-f]{6}$/);
        }
        expect(Object.keys(resolvedColors.textColors)).toHaveLength(8);
        for (const key of APP_TEXT_COLOR_KEYS) {
          const v = resolvedColors.textColors[key];
          expect(v, `${pack.id}[${isDark}].textColors.${key}`).toBeTruthy();
          expect(v).not.toContain("undefined");
          expect(v).not.toContain("NaN");
        }
        expect(Object.keys(resolvedColors.extendColors)).toHaveLength(68);
        for (const key of EXTEND_COLOR_KEYS) {
          expect(resolvedColors.extendColors[key], `${pack.id}[${isDark}].extendColors.${key}`).toMatch(/^#[0-9A-Fa-f]{6}$/);
        }
        expect(Object.keys(resolvedColors.codeHighlight)).toHaveLength(15);
        for (const key of CODE_HIGHLIGHT_KEYS) {
          expect(resolvedColors.codeHighlight[key], `${pack.id}[${isDark}].codeHighlight.${key}`).toMatch(/^#[0-9A-Fa-f]{6}$/);
        }
        expect(Object.keys(resolvedColors.flow)).toHaveLength(5);
        for (const fk of ["active", "wait", "thinking", "subagent", "pinGlow"] as const) {
          expect(resolvedColors.flow[fk], `${pack.id}[${isDark}].flow.${fk}`).toMatch(/^#[0-9A-Fa-f]{6}$/);
        }
        expect(Object.keys(resolvedColors.ink)).toHaveLength(4);

        // (b) Zero Write-Only 124 vars on documentElement
        for (const key of COLOR_SCHEME_48_KEYS) {
          expect(document.documentElement.style.getPropertyValue(scheme48CssVarName(key))).toBe("");
        }
        for (const key of APP_TEXT_COLOR_KEYS) {
          expect(document.documentElement.style.getPropertyValue(textColorCssVarName(key))).toBe("");
        }
        for (const key of EXTEND_COLOR_KEYS) {
          expect(document.documentElement.style.getPropertyValue(extendColorCssVarName(key))).toBe("");
        }

        // (c) Every emitted semantic/code/flow/ink CSS var is non-empty on DOM and genuinely consumed in desktop/src/
        for (const cssVar of EXPECTED_DOM_SEMANTIC_VARS) {
          const val = document.documentElement.style.getPropertyValue(cssVar).trim();
          expect(val, `${pack.id}[${isDark}] missing ${cssVar}`).toBeTruthy();
          expect(val).not.toContain("undefined");
          expect(val).not.toContain("NaN");
          expect(
            allConsumerSource,
            `Write-Only CSS var detected: ${cssVar} has 0 real consumers outside index.css & stylePackApplier.ts`,
          ).toContain(`var(${cssVar})`);
        }
      }
    }

    // 2. dev_eink strictly monochrome R===G===B across light/dark & contrast_boost (all 15 codeHighlight + 48 colorScheme + 68 extendColors)
    const eink = resolveStylePack("dev_eink");
    for (const isDark of [false, true]) {
      for (const boost of [false, true]) {
        const input = catalog.resolveBaseColorInput("claude", isDark, "#FF00AA", "expressive", "aurora_mist");
        const resolved = eink.resolveColors(input, { contrast_boost: boost });
        for (const key of CODE_HIGHLIGHT_KEYS) {
          const [r, g, b] = parseHexRgb(resolved.codeHighlight[key]);
          expect([r, g, b], `dev_eink[${isDark}, boost=${boost}].codeHighlight.${key}`).toEqual([r, r, r]);
        }
        for (const key of COLOR_SCHEME_48_KEYS) {
          const [r, g, b] = parseHexRgb(resolved.colorScheme[key]);
          expect([r, g, b], `dev_eink[${isDark}, boost=${boost}].colorScheme.${key}`).toEqual([r, r, r]);
        }
        for (const key of EXTEND_COLOR_KEYS) {
          const [r, g, b] = parseHexRgb(resolved.extendColors[key]);
          expect([r, g, b], `dev_eink[${isDark}, boost=${boost}].extendColors.${key}`).toEqual([r, r, r]);
        }
      }
    }

    // 3. dev_brutalist 148 slots are orthogonal to seed colors
    const brutalist = resolveStylePack("dev_brutalist");
    for (const isDark of [false, true]) {
      const resA = brutalist.resolveColors(
        catalog.resolveBaseColorInput("claude", isDark, "#FF0000", "tonal_spot", "standard"),
        {},
      );
      const resB = brutalist.resolveColors(
        catalog.resolveBaseColorInput("indigo", isDark, "#0000FF", "vibrant", "jade_ink"),
        {},
      );
      expect(resA).toEqual(resB);
    }

    // 4. Shiki plugin emits var(--mio-code-*) instead of hardcoded GitHub hex colors
    const tokensResult = await new Promise<Awaited<ReturnType<typeof mioCodePlugin.highlight>>>((resolve) => {
      const sync = mioCodePlugin.highlight(
        {
          code: 'const count: number = 42; // hello\nconst label = "mio"; const ok = true;',
          language: "ts",
          themes: mioCodePlugin.getThemes(),
        },
        (res) => resolve(res),
      );
      if (sync) resolve(sync);
    });
    expect(tokensResult).not.toBeNull();
    const allStyles: string[] = [];
    for (const line of tokensResult!.tokens) {
      for (const tok of line) {
        if (tok.color) allStyles.push(tok.color);
        if (tok.htmlStyle?.color) allStyles.push(tok.htmlStyle.color);
        if (tok.htmlStyle?.["--shiki-dark"]) allStyles.push(tok.htmlStyle["--shiki-dark"]);
      }
    }
    expect(allStyles.length).toBeGreaterThan(0);
    for (const styleVal of allStyles) {
      expect(styleVal).toMatch(/^var\(--mio-code-[a-z-]+\)$/);
      expect(styleVal).not.toMatch(/#[0-9a-fA-F]{3,8}/);
    }

    // 5. ResolvedStyleColors 148-slot validator rejects missing codeHighlight or swatchInkFg
    const fluid = resolveStylePack("mio_fluid");
    const lightIn = catalog.resolveBaseColorInput("claude", false, null, "tonal_spot", "standard");
    const lightColors = fluid.resolveColors(lightIn, {});
    const badColors = { ...lightColors } as Record<string, unknown>;
    delete badColors.codeHighlight;
    delete badColors.swatchInkFg;
    const issues = validateResolvedStyleColors(badColors, "colors.light");
    expect(issues.some((e) => e.path === "colors.light.codeHighlight")).toBe(true);
    expect(issues.some((e) => e.path === "colors.light.swatchInkFg")).toBe(true);
  });

  it("T-D5: lockscreen orthogonality, tokenized Checkbox, OptionRow/NumberField sockets, zero write-only DOM attrs/vars, sharp chart rx & index.html anti-flash", async () => {
    await setDevStylePacksEnabled(true);
    const catalog = getColorCatalogFacade();

    // 1. AuthLockBackdrop omits .mio-lock-ambient-orbs when supportsWallpaper=false
    const suspendedBackdrop = render(
      <LockScreenBackdropView
        state={{
          activeImageUrl: "",
          hasWallpaper: false,
          supportsWallpaper: false,
          effectiveOpacity: 1,
          effectiveMode: "default",
          markServerLockFailed: () => {},
        }}
      />,
    );
    expect(suspendedBackdrop.container.querySelector(".mio-lock-ambient-orbs")).toBeNull();
    suspendedBackdrop.unmount();

    const normalBackdrop = render(
      <LockScreenBackdropView
        state={{
          activeImageUrl: "",
          hasWallpaper: false,
          supportsWallpaper: true,
          effectiveOpacity: 1,
          effectiveMode: "default",
          markServerLockFailed: () => {},
        }}
      />,
    );
    expect(normalBackdrop.container.querySelector(".mio-lock-ambient-orbs")).not.toBeNull();
    normalBackdrop.unmount();

    // 2. lockscreen.css uses @layer components, --mio-lock-capsule-bg/border, --mio-z-modal & all 5 pressFeedback modes
    const lockCss = fs.readFileSync(path.join(STYLES_DIR, "lockscreen.css"), "utf8");
    expect(lockCss).toContain("@layer components");
    expect(lockCss).toContain("background: var(--mio-lock-capsule-bg);");
    expect(lockCss).toContain("var(--mio-lock-capsule-border)");
    expect(lockCss).toContain("z-index: var(--mio-z-modal);");
    for (const mode of ["scale", "flip_inset", "hard_offset", "invert_flash", "none"]) {
      expect(lockCss).toContain(`:root[data-press-feedback="${mode}"]`);
    }

    // 3. DefaultCheckbox renders tokenized custom visual box without nested <label> and supports danger tone
    const onCheck = vi.fn();
    const cbView = render(<Checkbox checked={false} onChange={onCheck} label="启用测试" />);
    expect(cbView.container.querySelector(".mio-checkbox")).not.toBeNull();
    expect(cbView.container.querySelector(".mio-checkbox-box")).not.toBeNull();
    const input = cbView.getByRole("checkbox", { name: "启用测试" });
    expect(input.className).toContain("mio-checkbox-input");
    fireEvent.click(input);
    expect(onCheck).toHaveBeenCalledWith(true);
    cbView.rerender(<Checkbox checked={true} onChange={onCheck} label="启用测试" />);
    expect(cbView.container.querySelector(".mio-checkbox-check")).not.toBeNull();
    cbView.unmount();

    const onDangerCheck = vi.fn();
    const labeledDangerView = render(
      <label>
        <Checkbox checked={false} onChange={onDangerCheck} danger />
        <span>Confirm</span>
      </label>,
    );
    expect(labeledDangerView.container.querySelectorAll("label label")).toHaveLength(0);
    const dangerWrap = labeledDangerView.container.querySelector(".mio-checkbox");
    expect(dangerWrap?.getAttribute("data-tone")).toBe("danger");
    const dangerInput = labeledDangerView.getByRole("checkbox");
    fireEvent.click(dangerInput);
    expect(onDangerCheck).toHaveBeenCalledTimes(1);
    expect(onDangerCheck).toHaveBeenLastCalledWith(true);
    fireEvent.click(labeledDangerView.getByText("Confirm"));
    expect(onDangerCheck).toHaveBeenCalledTimes(2);
    expect(onDangerCheck).toHaveBeenLastCalledWith(true);
    labeledDangerView.unmount();

    // 4. OptionRow & NumberField delegate cleanly to StylePack.controls overrides
    const fluid = resolveStylePack("mio_fluid");
    const customPack: StylePack = {
      ...fluid,
      id: "custom_socket_probe",
      controls: {
        ...fluid.controls,
        OptionRow: (p) => <div data-testid="custom-option-row">{p.title}</div>,
        NumberField: (p) => <div data-testid="custom-number-field">{p.suffix}</div>,
      },
    };
    const sockView = render(
      <StylePackProvider pack={customPack}>
        <OptionRow title="Socket Item" />
        <NumberField suffix="ms" value={10} onChange={() => {}} />
      </StylePackProvider>,
    );
    expect(sockView.getByTestId("custom-option-row").textContent).toBe("Socket Item");
    expect(sockView.getByTestId("custom-number-field").textContent).toBe("ms");
    sockView.unmount();

    // 5. Zero write-only :root data-* attrs and zero dead --mio-slot-bg-* / unused opaque-bg vars
    const einkInput = catalog.resolveBaseColorInput("claude", true, null, "tonal_spot", "jade_ink");
    applyResolvedStylePackToDocument(resolveStylePack("dev_eink"), einkInput, { contrast_boost: true });
    const root = document.documentElement;
    for (const deadAttr of [
      "surfacePack",
      "bleedsLiveContent",
      "inkPack",
      "suspendsAvatarSurge",
      "suspendsInkPack",
      "suspendsMessageBubble",
    ]) {
      expect(root.dataset[deadAttr], `dead data-* attr ${deadAttr}`).toBeUndefined();
    }
    for (const deadVar of [
      "--mio-slot-bg-repeat",
      "--mio-slot-bg-size",
      "--mio-slot-bg-origin",
      "--mio-slot-bg-clip",
      "--mio-slot-inset-opaque-bg",
      "--mio-slot-thinking-opaque-bg",
      "--mio-slot-code-block-opaque-bg",
      "--mio-pack-eink-contrast",
    ]) {
      expect(root.style.getPropertyValue(deadVar), `dead CSS var ${deadVar}`).toBe("");
    }

    // 6. HomeTrendChart derives SVG bar rx from active StylePack radii.xs (0 in dev_brutalist)
    const sampleSeries = [
      {
        day: "2026-12-29",
        promptTokens: 1200,
        completionTokens: 800,
        cachedTokens: 0,
        userMessages: 3,
        assistantMessages: 3,
        requestCount: 3,
      },
    ];
    const brutalistChart = render(
      <StylePackProvider pack={resolveStylePack("dev_brutalist")}>
        <HomeTrendChart dailySeries={sampleSeries} trendMetric="tokens" trendWindow={7} nodeId="n1" />
      </StylePackProvider>,
    );
    const brutalistRects = Array.from(brutalistChart.container.querySelectorAll("svg rect[rx]"));
    expect(brutalistRects.length).toBeGreaterThan(0);
    for (const r of brutalistRects) {
      expect(r.getAttribute("rx")).toBe("0");
    }
    brutalistChart.unmount();

    const fluidChart = render(
      <StylePackProvider pack={fluid}>
        <HomeTrendChart dailySeries={sampleSeries} trendMetric="tokens" trendWindow={7} nodeId="n1" />
      </StylePackProvider>,
    );
    const fluidPositiveBar = fluidChart.container.querySelector('svg rect[fill="var(--mio-accent)"]');
    expect(Number(fluidPositiveBar?.getAttribute("rx") ?? "0")).toBeGreaterThan(0);
    fluidChart.unmount();

    // 7. index.html pre-paint color-scheme + anti-flash script, and inline root backgroundColor cleared on apply
    const indexHtml = fs.readFileSync(path.join(DESKTOP_ROOT, "index.html"), "utf8");
    expect(indexHtml).toContain('<meta name="color-scheme" content="light dark" />');
    expect(indexHtml).toContain("mio.desktop.theme.mode");
    expect(indexHtml).toContain("mio.desktop.theme.bootBg.dark.v1");
    expect(indexHtml).toContain("mio.desktop.theme.bootBg.light.v1");

    document.documentElement.style.backgroundColor = "#FAF9F5";
    const postBootInput = catalog.resolveBaseColorInput("claude", true, null, "tonal_spot", "standard");
    applyResolvedStylePackToDocument(fluid, postBootInput, null);
    expect(document.documentElement.style.backgroundColor).toBe("");

    // Suppress unused act warning if any
    act(() => {});
  });
});
