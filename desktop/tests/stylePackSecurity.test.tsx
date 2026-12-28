import fs from "node:fs";
import path from "node:path";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import {
  applyResolvedStylePackToDocument,
  buildStyleKitCssRule,
  createPreferenceSuspensions,
  getAllStyleKits,
  getAllStylePacks,
  isSafeStyleKitCssValue,
  isSyntacticallySafeStyleKitId,
  registerStyleKit,
  registerStylePack,
  resolveStylePack,
  STYLE_KITS,
  THEME_PRESETS,
  unregisterStyleKit,
  unregisterStylePack,
  type StylePack,
} from "@/designsystem";

const SRC_ROOT = path.resolve(__dirname, "../src");
const THEME_DIR = path.join(SRC_ROOT, "designsystem/theme");

function collectInlinePropNames(prefixRe: RegExp): string[] {
  const style = document.documentElement.style;
  const matched: string[] = [];
  for (let i = 0; i < style.length; i++) {
    const prop = style.item(i);
    if (prefixRe.test(prop) && style.getPropertyValue(prop).trim() !== "") {
      matched.push(prop);
    }
  }
  return matched;
}

function collectSourceFiles(dir: string, exts: readonly string[]): string[] {
  const out: string[] = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    if (entry.name === "generated") continue;
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      out.push(...collectSourceFiles(full, exts));
    } else if (exts.some((ext) => entry.name.endsWith(ext))) {
      out.push(full);
    }
  }
  return out;
}

describe("Task D1 安全与清理防线（T02：明暗 CSS 编译、注入拦截、热注销与零悬空变量）", () => {
  beforeEach(() => {
    document.documentElement.removeAttribute("style");
    for (const key of Object.keys(document.documentElement.dataset)) {
      delete document.documentElement.dataset[key];
    }
  });

  afterEach(() => {
    unregisterStylePack("custom_test_pack");
    unregisterStylePack("custom_malicious_pack");
    unregisterStylePack("custom_hot_unreg_pack");
    unregisterStylePack("custom_inline_inject_pack");
    unregisterStyleKit("custom_bad_kit");
  });

  it("动态注册自定义 StylePack 支持明暗双态 CSS 编译、注入拦截与内联安全防线（C1 & I4）", () => {
    const fluid = resolveStylePack("mio_fluid");
    const customPack: StylePack = {
      ...fluid,
      id: "custom_test_pack",
      label: "测试自定义风格",
      suspensions: createPreferenceSuspensions({
        suspendInkPack: true,
        suspendColorTransition: true,
      }),
      controlPins: {
        "--mio-btn-primary-bg": "var(--mio-accent)",
      },
      lightPins: {
        "--mio-surface-opaque-bg": "#F7F4EC",
        "--mio-canvas-bg": "#FAF8F2",
      },
      darkPins: {
        "--mio-surface-opaque-bg": "#14161A",
        "--mio-canvas-bg": "#0B0D10",
      },
      paletteTransform: (base, isDark) => ({
        bg: isDark ? "#0B0D10" : "#FAF8F2",
        surface: base.surface,
        surfaceLow: base.surfaceLow,
        surfaceContainer: base.surfaceContainer,
        surfaceElevated: base.surfaceHigh,
        border: base.border,
        packVars: {
          "--mio-pack-custom-glow": isDark ? "rgba(96, 165, 250, 0.25)" : "rgba(37, 99, 235, 0.14)",
        },
      }),
    };

    // 明暗双态 CSS 规则编译
    const compiledCss = buildStyleKitCssRule(customPack);
    expect(compiledCss).toContain(':root[data-style-kit="custom_test_pack"] {');
    expect(compiledCss).toContain(':root[data-style-kit="custom_test_pack"][data-mode="light"] {');
    expect(compiledCss).toContain("--mio-surface-opaque-bg: #F7F4EC;");
    expect(compiledCss).toContain(':root[data-style-kit="custom_test_pack"][data-mode="dark"] {');
    expect(compiledCss).toContain("--mio-surface-opaque-bg: #14161A;");
    expect(compiledCss).toContain("--mio-font-ui:");
    expect(compiledCss).toContain("--mio-font-mono:");

    // 注册后双向同步 StylePackRegistry 与 StyleKitRegistry，并向 <head> 注入明暗规则
    registerStylePack(customPack);
    expect(getAllStylePacks().some((p) => p.id === "custom_test_pack")).toBe(true);
    expect(getAllStyleKits().some((k) => k.id === "custom_test_pack")).toBe(true);
    const sheet = document.getElementById("mio-dynamic-style-kits");
    expect(sheet?.textContent).toContain(':root[data-style-kit="custom_test_pack"][data-mode="dark"]');

    // 激活后验证 packVars、suspendInkPack 与 suspendColorTransition 真实生效
    applyResolvedStylePackToDocument(customPack, THEME_PRESETS.claude.dark, true, {}, "sunset_silk");
    expect(document.documentElement.style.getPropertyValue("--mio-pack-custom-glow")).toContain(
      "rgba(96, 165, 250",
    );
    expect(document.documentElement.dataset.inkPack).toBe("standard");
    expect(document.documentElement.style.getPropertyValue("--mio-color-transition-duration")).toBe(
      "0ms",
    );

    // 切回 mio_fluid 后自定义 --mio-pack-* 彻底清零
    applyResolvedStylePackToDocument(fluid, THEME_PRESETS.claude.light, false, {}, "standard");
    expect(collectInlinePropNames(/^--mio-pack-/)).toEqual([]);

    unregisterStylePack("custom_test_pack");
    expect(getAllStylePacks().some((p) => p.id === "custom_test_pack")).toBe(false);
    expect(getAllStyleKits().some((k) => k.id === "custom_test_pack")).toBe(false);

    // 敌对注入测试：lightPins / darkPins / fontFamily 夹带恶意载荷必须全部拦截
    const maliciousPack: StylePack = {
      ...fluid,
      id: "custom_malicious_pack",
      tokens: {
        ...fluid.tokens,
        typography: {
          ...fluid.tokens.typography,
          fontFamily: "Inter; } body { display: none",
          monoFontFamily: "url(https://evil.test/font.woff2)",
        },
      },
      lightPins: {
        "--mio-safe-light": "#FAFAFA",
        "--mio-bad-light": "red; } body { visibility: hidden",
        "--mio-url-light": "url(https://evil.test/bg.png)",
      },
      darkPins: {
        "--mio-safe-dark": "#101012",
        "--mio-bad-dark": "</style><script>alert(1)</script>",
        "--mio-import-dark": "@import url(evil.css)",
      },
    };
    const safeCss = buildStyleKitCssRule(maliciousPack);
    expect(safeCss).toContain("--mio-safe-light: #FAFAFA;");
    expect(safeCss).toContain("--mio-safe-dark: #101012;");
    expect(safeCss).not.toContain("display: none");
    expect(safeCss).not.toContain("visibility: hidden");
    expect(safeCss).not.toContain("evil.test");
    expect(safeCss).not.toContain("<script>");
    expect(safeCss).not.toContain("@import");

    // I4 回归：isSafeStyleKitCssValue 拦截 ASCII 控制字符（含首尾/内嵌 \x00/\x0b/\x1b）与 image-set( / src( 载荷
    for (const badVal of [
      "10px\x00",
      "10px\x1b[31m",
      "10px\x0b",
      "10px\x0b20px",
      "\n10px",
      'image-set("https://evil.test/x.png" 1x)',
      'src("https://evil.test/x.png")',
    ]) {
      expect(isSafeStyleKitCssValue(badVal), `漏放非法 CSS 值: ${JSON.stringify(badVal)}`).toBe(
        false,
      );
    }

    // C1 回归：applyResolvedStylePackToDocument 直接入口拦截内联注入、非有限过渡时长与核心变量越权覆写/误删
    const inlineMaliciousPack: StylePack = {
      ...fluid,
      id: "custom_inline_inject_pack",
      tokens: {
        ...fluid.tokens,
        typography: {
          ...fluid.tokens.typography,
          fontFamily: "url(https://evil.test/font.woff2)",
          monoFontFamily: 'image-set("https://evil.test/m.png" 1x)',
        },
        motion: {
          ...fluid.tokens.motion,
          colorTransitionMs: Number.NaN,
        },
      },
      paletteTransform: (base) => ({
        bg: base.bg,
        surface: base.surface,
        surfaceLow: base.surfaceLow,
        surfaceContainer: base.surfaceContainer,
        surfaceElevated: base.surfaceHigh,
        border: base.border,
        packVars: {
          "--mio-bg": "red",
          "--mio-pack-bad-url": "url(https://evil.test/p.png)",
          "--mio-pack-bad-imgset": 'image-set("https://evil.test/i.png" 1x)',
          "--mio-pack-safe-accent": "rgba(12, 34, 56, 0.5)",
        },
      }),
    };
    applyResolvedStylePackToDocument(
      inlineMaliciousPack,
      THEME_PRESETS.claude.light,
      false,
      {},
      "standard",
    );
    const root = document.documentElement;
    expect(root.style.getPropertyValue("--mio-bg")).toBe(THEME_PRESETS.claude.light.bg);
    expect(root.style.getPropertyValue("--mio-font-ui")).not.toContain("url(");
    expect(root.style.getPropertyValue("--mio-font-mono")).not.toContain("image-set(");
    expect(root.style.getPropertyValue("--mio-color-transition-duration")).toBe("220ms");
    expect(root.style.getPropertyValue("--mio-pack-bad-url")).toBe("");
    expect(root.style.getPropertyValue("--mio-pack-bad-imgset")).toBe("");
    expect(root.style.getPropertyValue("--mio-pack-safe-accent")).toBe("rgba(12, 34, 56, 0.5)");

    // 切回原风：核心 --mio-bg 绝不被误删，且合法包私有变量被彻底清除
    applyResolvedStylePackToDocument(fluid, THEME_PRESETS.indigo.dark, true, {}, "standard");
    expect(root.style.getPropertyValue("--mio-bg")).toBe(THEME_PRESETS.indigo.dark.bg);
    expect(root.style.getPropertyValue("--mio-assistant-bubble")).toBe(
      THEME_PRESETS.indigo.dark.surfaceContainer,
    );
    expect(root.style.getPropertyValue("--mio-pack-safe-accent")).toBe("");
    expect(collectInlinePropNames(/^--mio-(?:neu|lg|pack)-/)).toEqual([]);
  });

  it("I1 & I2 回归：热注销已激活自定义包彻底清空全部 dataset 与内联变量，且注册表拦截原型污染与超长 ID", () => {
    const fluid = resolveStylePack("mio_fluid");
    const hotPack: StylePack = {
      ...fluid,
      id: "custom_hot_unreg_pack",
      label: "热注销测试包",
      chromeMeta: {
        ...fluid.chromeMeta,
        bleedsLiveContent: true,
        shellVariant: "floating_islands",
      },
      suspensions: createPreferenceSuspensions({
        suspendWallpaper: true,
        suspendInkPack: true,
        suspendAvatarSurge: true,
        suspendMessageBubble: true,
        suspendColorTransition: true,
      }),
      tokens: {
        ...fluid.tokens,
        typography: {
          ...fluid.tokens.typography,
          fontFamily: '"Custom Hot Sans", sans-serif',
          monoFontFamily: '"Custom Hot Mono", monospace',
        },
        motion: {
          ...fluid.tokens.motion,
          paradigm: "stepped",
          pressFeedback: "hard_offset",
        },
      },
      paletteTransform: (base) => ({
        bg: "#101218",
        surface: base.surface,
        surfaceLow: base.surfaceLow,
        surfaceContainer: base.surfaceContainer,
        surfaceElevated: base.surfaceHigh,
        border: base.border,
        packVars: {
          "--mio-pack-hot-rim": "rgba(255, 255, 255, 0.2)",
        },
      }),
    };

    registerStylePack(hotPack);
    applyResolvedStylePackToDocument(hotPack, THEME_PRESETS.claude.dark, true, {}, "sunset_silk");
    const root = document.documentElement;
    expect(root.dataset.styleKit).toBe("custom_hot_unreg_pack");
    expect(root.dataset.motionMode).toBe("stepped");
    expect(root.dataset.pressFeedback).toBe("hard_offset");
    expect(root.dataset.suspendsInkPack).toBe("true");
    expect(root.dataset.suspendsAvatarSurge).toBe("true");
    expect(root.dataset.suspendsMessageBubble).toBe("true");
    expect(root.dataset.bleedsLiveContent).toBe("true");
    expect(root.dataset.surfacePack).toBe("custom_hot_unreg_pack");
    expect(root.style.getPropertyValue("--mio-pack-hot-rim")).toBe("rgba(255, 255, 255, 0.2)");
    expect(root.style.getPropertyValue("--mio-color-transition-duration")).toBe("0ms");

    // 不预先切包，直接热注销当前激活包：所有 dataset、字体、过渡时长、核心色与包私有变量必须完整回退
    unregisterStylePack("custom_hot_unreg_pack");
    expect(root.dataset.styleKit).toBe("mio_fluid");
    expect(root.dataset.surfacePack).toBe("mio_fluid");
    expect(root.dataset.surfaceCanvas).toBe("ambient");
    expect(root.dataset.motionMode).toBe("smooth");
    expect(root.dataset.pressFeedback).toBe("scale");
    expect(root.dataset.suspendsWallpaper).toBe("false");
    expect(root.dataset.suspendsInkPack).toBe("false");
    expect(root.dataset.suspendsAvatarSurge).toBe("false");
    expect(root.dataset.suspendsMessageBubble).toBe("false");
    expect(root.dataset.bleedsLiveContent).toBe("false");
    expect(root.dataset.inkPack).toBe("sunset_silk");
    expect(root.style.getPropertyValue("--mio-font-ui")).toBe(fluid.tokens.typography.fontFamily);
    expect(root.style.getPropertyValue("--mio-font-mono")).toBe(
      fluid.tokens.typography.monoFontFamily,
    );
    expect(root.style.getPropertyValue("--mio-color-transition-duration")).toBe("220ms");
    expect(root.style.getPropertyValue("--mio-bg")).toBe(THEME_PRESETS.claude.dark.bg);
    expect(collectInlinePropNames(/^--mio-(?:neu|lg|pack)-/)).toEqual([]);

    // I2 回归：原型污染键、控制字符、空白与超长 ID 全部拦截
    const badIds = [
      "",
      "   ",
      "__proto__",
      "constructor",
      "prototype",
      "a".repeat(129),
      "bad\nid",
      "bad\x00id",
    ];
    for (const badId of badIds) {
      expect(isSyntacticallySafeStyleKitId(badId), `未拦截非法 ID: ${badId}`).toBe(false);
      registerStylePack({ ...fluid, id: badId });
      registerStyleKit({ ...STYLE_KITS.mio_fluid, id: badId });
    }
    expect(getAllStylePacks().map((p) => p.id)).toEqual([
      "mio_fluid",
      "mio_neumorphism",
      "mio_liquid_glass",
    ]);
    expect(getAllStyleKits().map((k) => k.id)).toEqual([
      "mio_fluid",
      "mio_neumorphism",
      "mio_liquid_glass",
    ]);
  });

  it("surfaces.css 彻底清除具体风格硬编码，且全仓零悬空 var(--mio-*) 引用", () => {
    const surfacesCss = fs.readFileSync(path.join(THEME_DIR, "surfaces.css"), "utf8");
    expect(surfacesCss).not.toContain("--mio-lg-");
    expect(surfacesCss).not.toContain("--mio-neu-");
    expect(surfacesCss).not.toContain("liquid_glass_oled");
    expect(surfacesCss).not.toContain('[data-surface-canvas="monolith"]');
    expect(surfacesCss).toContain("--mio-canvas-bg");
    expect(surfacesCss).toContain("--mio-surface-opaque-bg");

    const defined = new Set<string>();
    for (const file of collectSourceFiles(SRC_ROOT, [".css", ".ts", ".tsx"])) {
      const content = fs.readFileSync(file, "utf8");
      for (const m of content.matchAll(/(--mio-[a-z0-9-]+)\s*:/g)) {
        defined.add(m[1]);
      }
      for (const m of content.matchAll(/["'](--mio-[a-z0-9-]+)["']\s*:/g)) {
        defined.add(m[1]);
      }
      for (const m of content.matchAll(/setProperty\(\s*["'](--mio-[a-z0-9-]+)["']/g)) {
        defined.add(m[1]);
      }
      if (file.endsWith("inkEngine.ts")) {
        for (const role of ["heading", "metric", "assistant", "thinking"]) {
          defined.add(`--mio-ink-${role}-color`);
          defined.add(`--mio-ink-${role}-bg`);
        }
      }
      if (file.endsWith("surfaceEngine.ts")) {
        for (const slot of [
          "panel",
          "card",
          "float",
          "inset",
          "assistant-bubble",
          "user-bubble",
          "pill",
          "thinking",
          "code-block",
        ]) {
          for (const prop of [
            "bg",
            "opaque-bg",
            "bg-image",
            "bg-repeat",
            "bg-size",
            "bg-origin",
            "bg-clip",
            "grain-image",
            "backdrop",
            "border",
            "shadow",
          ]) {
            defined.add(`--mio-slot-${slot}-${prop}`);
          }
        }
      }
    }

    const dangling: string[] = [];
    for (const file of collectSourceFiles(SRC_ROOT, [".css", ".ts", ".tsx"])) {
      const content = fs.readFileSync(file, "utf8");
      const rel = path.relative(SRC_ROOT, file).replace(/\\/g, "/");
      for (const m of content.matchAll(/var\(\s*(--mio-[a-z0-9-]+)/g)) {
        if (!defined.has(m[1])) {
          dangling.push(`${rel}: ${m[1]}`);
        }
      }
    }
    expect(dangling, `发现悬空 --mio-* 引用: ${dangling.join(", ")}`).toEqual([]);
  });
});
