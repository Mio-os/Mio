import fs from "node:fs";
import path from "node:path";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import {
  applyResolvedStylePackToDocument,
  buildStyleKitCssRule,
  createPreferenceSuspensions,
  getAllStylePacks,
  getColorCatalogFacade,
  isSafeStyleKitCssValue,
  isSyntacticallySafeStyleKitId,
  registerStylePack,
  resolveStylePack,
  StylePackValidationError,
  unregisterStylePack,
  type StylePack,
} from "@/designsystem";

const SRC_ROOT = path.resolve(__dirname, "../src");
const CORE_STYLES_DIR = path.join(SRC_ROOT, "designsystem/core/styles");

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
  });

  it("动态注册自定义 StylePack 支持明暗双态 CSS 编译、Fail-Closed 注入拦截与内联安全防线（C1 & I4）", () => {
    const fluid = resolveStylePack("mio_fluid");
    const catalog = getColorCatalogFacade();
    const claudeDarkSunset = catalog.resolveBaseColorInput(
      "claude",
      true,
      null,
      "tonal_spot",
      "sunset_silk",
    );
    const claudeLight = catalog.resolveBaseColorInput(
      "claude",
      false,
      null,
      "tonal_spot",
      "standard",
    );
    const indigoDark = catalog.resolveBaseColorInput(
      "indigo",
      true,
      null,
      "tonal_spot",
      "standard",
    );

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
      resolveColors: (baseInput, tuning) => {
        const base = fluid.resolveColors(baseInput, tuning);
        return {
          ...base,
          bg: baseInput.isDark ? "#0B0D10" : "#FAF8F2",
          packVars: {
            "--mio-pack-custom-glow": baseInput.isDark
              ? "rgba(96, 165, 250, 0.25)"
              : "rgba(37, 99, 235, 0.14)",
          },
        };
      },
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

    // 注册后同步 StylePackRegistry，并向 <head> 注入明暗规则
    registerStylePack(customPack);
    expect(getAllStylePacks().some((p) => p.id === "custom_test_pack")).toBe(true);
    const sheet = document.getElementById("mio-dynamic-style-kits");
    expect(sheet?.textContent).toContain(':root[data-style-kit="custom_test_pack"][data-mode="dark"]');

    // 激活后验证 packVars、suspendInkPack 与 suspendColorTransition 真实生效
    applyResolvedStylePackToDocument(customPack, claudeDarkSunset, {});
    expect(document.documentElement.style.getPropertyValue("--mio-pack-custom-glow")).toContain(
      "rgba(96, 165, 250",
    );
    expect(document.documentElement.dataset.inkPack).toBe("standard");
    expect(document.documentElement.style.getPropertyValue("--mio-color-transition-duration")).toBe(
      "0ms",
    );

    // 切回 mio_fluid 后自定义 --mio-pack-* 彻底清零
    applyResolvedStylePackToDocument(fluid, claudeLight, {});
    expect(collectInlinePropNames(/^--mio-pack-/)).toEqual([]);

    unregisterStylePack("custom_test_pack");
    expect(getAllStylePacks().some((p) => p.id === "custom_test_pack")).toBe(false);

    // Fail-Closed 敌对注入测试：lightPins / darkPins / fontFamily 夹带恶意载荷在编译与注册期立即抛错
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
    expect(() => buildStyleKitCssRule(maliciousPack)).toThrow(StylePackValidationError);
    expect(() => registerStylePack(maliciousPack)).toThrow(StylePackValidationError);
    expect(getAllStylePacks().some((p) => p.id === "custom_malicious_pack")).toBe(false);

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

    // C1 回归（Fail-Closed）：applyResolvedStylePackToDocument 直接拒绝内联注入、非有限过渡时长与越权 packVars，零污染现有 DOM
    const root = document.documentElement;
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
      resolveColors: (baseInput, tuning) => {
        const base = fluid.resolveColors(baseInput, tuning);
        return {
          ...base,
          packVars: {
            "--mio-bg": "red",
            "--mio-pack-bad-url": "url(https://evil.test/p.png)",
            "--mio-pack-bad-imgset": 'image-set("https://evil.test/i.png" 1x)',
          },
        };
      },
    };
    expect(() => applyResolvedStylePackToDocument(inlineMaliciousPack, claudeLight, {})).toThrow(
      StylePackValidationError,
    );
    expect(root.style.getPropertyValue("--mio-bg")).toBe(claudeLight.palette.bg);
    expect(root.style.getPropertyValue("--mio-font-ui")).not.toContain("url(");
    expect(root.style.getPropertyValue("--mio-font-mono")).not.toContain("image-set(");
    expect(root.style.getPropertyValue("--mio-pack-bad-url")).toBe("");
    expect(root.style.getPropertyValue("--mio-pack-bad-imgset")).toBe("");

    // 切回原风：核心 --mio-bg 与 --mio-assistant-bubble 完整写入且零 packVars 残留
    applyResolvedStylePackToDocument(fluid, indigoDark, {});
    expect(root.style.getPropertyValue("--mio-bg")).toBe(indigoDark.palette.bg);
    expect(root.style.getPropertyValue("--mio-assistant-bubble")).toBe(
      indigoDark.palette.surfaceContainer,
    );
    expect(collectInlinePropNames(/^--mio-(?:neu|lg|pack)-/)).toEqual([]);
  });

  it("I1 & I2 回归：热注销已激活自定义包彻底清空全部 dataset 与内联变量，且注册表 Fail-Closed 拒绝原型污染与超长 ID", () => {
    const fluid = resolveStylePack("mio_fluid");
    const catalog = getColorCatalogFacade();
    const claudeDarkSunset = catalog.resolveBaseColorInput(
      "claude",
      true,
      null,
      "tonal_spot",
      "sunset_silk",
    );
    const hotPack: StylePack = {
      ...fluid,
      id: "custom_hot_unreg_pack",
      label: "热注销测试包",
      chromeMeta: {
        ...fluid.chromeMeta,
        bleedsLiveContent: true,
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
      resolveColors: (baseInput, tuning) => {
        const base = fluid.resolveColors(baseInput, tuning);
        return {
          ...base,
          bg: "#101218",
          packVars: {
            "--mio-pack-hot-rim": "rgba(255, 255, 255, 0.2)",
          },
        };
      },
    };

    registerStylePack(hotPack);
    applyResolvedStylePackToDocument(hotPack, claudeDarkSunset, {});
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
    expect(root.style.getPropertyValue("--mio-bg")).toBe(claudeDarkSunset.palette.bg);
    expect(collectInlinePropNames(/^--mio-(?:neu|lg|pack)-/)).toEqual([]);

    // I2 回归（Fail-Closed）：原型污染键、控制字符、空白与超长 ID 全部抛错拦截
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
      expect(() => registerStylePack({ ...fluid, id: badId })).toThrow(StylePackValidationError);
    }
    expect(getAllStylePacks().map((p) => p.id)).toEqual([
      "mio_fluid",
      "mio_neumorphism",
      "mio_liquid_glass",
      "mio_m3e",
    ]);
  });

  it("surfaces.css 彻底清除具体风格硬编码，且全仓零悬空 var(--mio-*) 引用", () => {
    const surfacesCss = fs.readFileSync(path.join(CORE_STYLES_DIR, "surfaces.css"), "utf8");
    expect(surfacesCss).not.toContain("--mio-lg-");
    expect(surfacesCss).not.toContain("--mio-neu-");
    expect(surfacesCss).not.toContain("liquid_glass_oled");
    expect(surfacesCss).not.toContain('[data-surface-canvas="monolith"]');
    expect(surfacesCss).toContain("--mio-canvas-bg");
    expect(surfacesCss).toContain("--mio-surface-opaque-bg");

    const defined = new Set<string>();
    for (const file of collectSourceFiles(SRC_ROOT, [".css", ".ts", ".tsx"])) {
      const rel = path.relative(SRC_ROOT, file).replace(/\\/g, "/");
      if (rel.startsWith("designsystem/packs/")) continue;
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
    }
    const catalog = getColorCatalogFacade();
    const lightInput = catalog.resolveBaseColorInput("claude", false, null, "tonal_spot", "standard");
    const darkInput = catalog.resolveBaseColorInput("claude", true, null, "tonal_spot", "standard");
    for (const pack of getAllStylePacks()) {
      for (const m of buildStyleKitCssRule(pack).matchAll(/(--mio-[a-z0-9-]+)\s*:/g)) {
        defined.add(m[1]);
      }
      for (const input of [lightInput, darkInput]) {
        applyResolvedStylePackToDocument(pack, input, {});
        for (let i = 0; i < document.documentElement.style.length; i++) {
          const prop = document.documentElement.style.item(i);
          if (prop.startsWith("--mio-")) defined.add(prop);
        }
      }
    }

    const dangling: string[] = [];
    for (const file of collectSourceFiles(SRC_ROOT, [".css", ".ts", ".tsx"])) {
      const content = fs.readFileSync(file, "utf8");
      const rel = path.relative(SRC_ROOT, file).replace(/\\/g, "/");
      for (const m of content.matchAll(/var\(\s*(--mio-[a-z0-9-]+)/g)) {
        if (/^--mio-(?:pack|neu|lg)-/.test(m[1])) continue;
        if (!defined.has(m[1])) {
          dangling.push(`${rel}: ${m[1]}`);
        }
      }
    }
    expect(dangling, `发现悬空 --mio-* 引用: ${dangling.join(", ")}`).toEqual([]);
  });
});
