import fs from "node:fs";
import path from "node:path";
import { createRequire } from "node:module";
import { cleanup } from "@testing-library/react";
import { afterEach, describe, expect, it } from "vitest";
import {
  applyResolvedStylePackToDocument,
  registerStylePack,
  resolveStylePack,
  THEME_PRESETS,
  unregisterStylePack,
  type StylePack,
} from "@/designsystem";

const require = createRequire(import.meta.url);
const srcRoot = path.resolve(__dirname, "../src");
const themeDir = path.join(srcRoot, "designsystem/theme");
const MAIN_PATH_DIRS = [
  "designsystem",
  "shell",
  "features/chat",
  "features/home",
  "features/settings",
] as const;

const RAW_BUTTON_ALLOWED_FILES = new Set([
  // 底层设计系统交互原语自身（派发底座）
  "designsystem/components/buttonBase.tsx",
  "designsystem/components/IconButton.tsx",
  "designsystem/components/ChoiceChip.tsx",
  "designsystem/components/SegmentedPill.tsx",
  "designsystem/components/TactileSwitch.tsx",
  "designsystem/components/ListRow.tsx",
  "designsystem/components/OptionRow.tsx",
  "designsystem/components/Select.tsx",
  "designsystem/components/SettingsSubTabs.tsx",
  // 风格包私有原生控件/壳体实现（0 环 DAG，严禁反向导入派发壳）
  "designsystem/theme/packs/neumorphism/NeumorphismControls.tsx",
  "designsystem/theme/packs/fluid/FluidDesktopShell.tsx",
  "designsystem/theme/packs/liquid_glass/FloatingIslandsDesktopShell.tsx",
  "designsystem/theme/packs/neumorphism/MonolithDesktopShell.tsx",
  "designsystem/theme/packs/shared/DefaultChatStage.tsx",
  "designsystem/theme/packs/shared/DefaultLockscreenShell.tsx",
  "designsystem/theme/packs/shared/DefaultMobileShell.tsx",
  "designsystem/theme/packs/shared/WindowControlsCluster.tsx",
]);

const FONT_STACK_OWNER_FILES = new Set([
  "designsystem/theme/tokens.css",
  "designsystem/theme/stylePackApplier.ts",
  "designsystem/theme/styleKitCssCompiler.ts",
  "designsystem/theme/styleKits.ts",
  "designsystem/theme/packs/fluid/index.ts",
  "designsystem/theme/packs/neumorphism/index.ts",
  "designsystem/theme/packs/liquid_glass/index.ts",
]);

const ROUNDED_FULL_RE = /\brounded(?:-[trblse]{1,2})?-full\b/g;
const RAW_BUTTON_RE = /<button(?:\s|>|$)/g;
const RAW_BORDER_RE =
  /(?<![\w:-])(?:(?:sm|md|lg|xl|2xl|hover|focus|focus-visible|active|disabled|dark|group-hover|peer-hover|before|after|first|last):)*(?:border(?:-[trblxy])?(?=(?:[\s"'`}]|$))|border(?:-[trblxy])?-\[1px\]|border(?:-[trblxy])?-2(?![\w-]))/g;
const RAW_DIVIDE_RE = /(?<![\w:-])divide-[xy](?=(?:[\s"'`}]|$))/g;
const RAW_DURATION_EASE_RE =
  /(?<![\w:-])(?:duration-(?:\d+|\[(?!var\(--mio-)[^\]]+\])|ease-(?:in|out|in-out|linear)(?![\w-])|ease-\[(?!var\(--mio-)[^\]]+\])/g;

function collectFiles(relDir: string, exts: readonly string[]): string[] {
  const fullDir = path.join(srcRoot, relDir);
  const out: string[] = [];
  for (const entry of fs.readdirSync(fullDir, { withFileTypes: true })) {
    if (entry.name === "__tests__" || entry.name === "generated") continue;
    const full = path.join(fullDir, entry.name);
    if (entry.isDirectory()) {
      out.push(...collectFiles(path.relative(srcRoot, full), exts));
    } else if (exts.some((ext) => entry.name.endsWith(ext))) {
      out.push(full);
    }
  }
  return out;
}

function stripTsComments(source: string): string {
  return source.replace(/\/\*[\s\S]*?\*\/|(?<![:\\])\/\/.*$/gm, "");
}

function stripCssComments(source: string): string {
  return source.replace(/\/\*[\s\S]*?\*\//g, "");
}

function relFromSrc(absPath: string): string {
  return path.relative(srcRoot, absPath).replace(/\\/g, "/");
}

function collectMainPathTsFiles(): string[] {
  return MAIN_PATH_DIRS.flatMap((dir) => collectFiles(dir, [".ts", ".tsx"])).sort();
}

function scanQuotedClassMatches(filePath: string, re: RegExp): string[] {
  const rel = relFromSrc(filePath);
  const raw = stripTsComments(fs.readFileSync(filePath, "utf8"));
  // 扫描单引号、双引号与跨行模板字面量（剥离 import/type 行避免误报），确保多行 className 模板零盲区
  const code = raw
    .split(/\r?\n/)
    .map((line) => (/^\s*(?:import|export type|interface|type)\b/.test(line) ? "" : line))
    .join("\n");
  const hits: string[] = [];
  const strRe = /"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|`(?:\\.|[^`\\])*`/g;
  for (const m of code.matchAll(strRe)) {
    const chunk = m[0];
    const found = chunk.match(re);
    if (!found) continue;
    const lineNo = code.slice(0, m.index ?? 0).split("\n").length;
    hits.push(`${rel}:${lineNo} (${found.join(", ")})`);
  }
  return hits;
}

describe("Task D6: Desktop 主路径 5 模块 + markdown.css 6 维视觉破功点清零守门", () => {
  const tempPackIds: string[] = [];

  afterEach(() => {
    cleanup();
    while (tempPackIds.length > 0) {
      unregisterStylePack(tempPackIds.pop()!);
    }
    document.documentElement.removeAttribute("style");
    for (const key of Object.keys(document.documentElement.dataset)) {
      delete document.documentElement.dataset[key];
    }
  });

  it("维度 1（形状）：主路径 5 模块零硬编码 rounded-full（全员消费 rounded-mio-pill）", () => {
    const hits: string[] = [];
    for (const file of collectMainPathTsFiles()) {
      const rel = relFromSrc(file);
      const code = stripTsComments(fs.readFileSync(file, "utf8"));
      const matches = code.match(ROUNDED_FULL_RE);
      if (matches) {
        hits.push(`${rel} (${matches.length})`);
      }
    }
    expect(hits, `发现未清零 rounded-full:\n${hits.join("\n")}`).toEqual([]);
  });

  it("维度 2（控件）：主路径业务/壳层与非原语设计系统组件零裸 <button>", () => {
    const hits: string[] = [];
    for (const file of collectMainPathTsFiles()) {
      const rel = relFromSrc(file);
      if (RAW_BUTTON_ALLOWED_FILES.has(rel)) continue;
      const code = stripTsComments(fs.readFileSync(file, "utf8"));
      const matches = code.match(RAW_BUTTON_RE);
      if (matches) {
        hits.push(`${rel} (${matches.length})`);
      }
    }
    expect(hits, `发现未清零裸 <button>:\n${hits.join("\n")}`).toEqual([]);
  });

  it("维度 3（边框）：主路径 5 模块零固定 1px 裸 border/border-{t,r,b,l,x,y}/divide-{x,y}，markdown.css 全消费 var(--mio-border-hairline)", async () => {
    const borderHits: string[] = [];
    for (const file of collectMainPathTsFiles()) {
      borderHits.push(...scanQuotedClassMatches(file, RAW_BORDER_RE));
      borderHits.push(...scanQuotedClassMatches(file, RAW_DIVIDE_RE));
    }
    expect(borderHits, `发现固定 1px 裸边框/分隔线:\n${borderHits.join("\n")}`).toEqual([]);

    const markdownCss = stripCssComments(
      fs.readFileSync(path.join(srcRoot, "shared/render/markdown.css"), "utf8"),
    );
    expect(markdownCss).toContain("var(--mio-border-hairline)");
    expect(markdownCss).toContain(".mio-markdown hr");
    expect(markdownCss).not.toMatch(/border(?:-(?:top|right|bottom|left))?(?:-width)?\s*:[^;]*\b1px\b/i);

    // 真实调用本地 tailwindcss v4 编译器验证方向边框与分割线语义类均生成 border-*-style + var(--mio-border-hairline)
    const tw = require("tailwindcss") as {
      compile: (
        css: string,
        opts: {
          base?: string;
          loadStylesheet: (id: string, base: string) => Promise<{ content: string; base: string }>;
        },
      ) => Promise<{ build: (candidates: string[]) => string }>;
    };
    const indexCssPath = path.join(themeDir, "index.css");
    const indexCss = fs.readFileSync(indexCssPath, "utf8");
    const compiler = await tw.compile(indexCss, {
      base: themeDir,
      loadStylesheet: async (id, base) => {
        if (id === "tailwindcss") {
          const p = require.resolve("tailwindcss/index.css");
          return { content: fs.readFileSync(p, "utf8"), base: path.dirname(p) };
        }
        if (id.startsWith(".")) {
          const p = path.resolve(base || themeDir, id);
          return { content: fs.readFileSync(p, "utf8"), base: path.dirname(p) };
        }
        const resolved = require.resolve(id);
        return { content: fs.readFileSync(resolved, "utf8"), base: path.dirname(resolved) };
      },
    });
    const built = compiler.build([
      "border-mio-hairline",
      "border-t-mio-hairline",
      "border-r-mio-hairline",
      "border-b-mio-hairline",
      "border-l-mio-hairline",
      "divide-y-mio-hairline",
      "divide-x-mio-hairline",
      "duration-mio-fast",
      "duration-mio-normal",
      "duration-mio-slow",
      "ease-mio-out",
      "transition-colors",
    ]);

    expect(built).toMatch(/\.border-mio-hairline\s*\{[^}]*border-style:\s*var\(--tw-border-style\)[^}]*border-width:\s*var\(--mio-border-hairline\)/s);
    expect(built).toMatch(/\.border-t-mio-hairline\s*\{[^}]*border-top-style:\s*var\(--tw-border-style\)[^}]*border-top-width:\s*var\(--mio-border-hairline\)/s);
    expect(built).toMatch(/\.border-r-mio-hairline\s*\{[^}]*border-right-style:\s*var\(--tw-border-style\)[^}]*border-right-width:\s*var\(--mio-border-hairline\)/s);
    expect(built).toMatch(/\.border-b-mio-hairline\s*\{[^}]*border-bottom-style:\s*var\(--tw-border-style\)[^}]*border-bottom-width:\s*var\(--mio-border-hairline\)/s);
    expect(built).toMatch(/\.border-l-mio-hairline\s*\{[^}]*border-left-style:\s*var\(--tw-border-style\)[^}]*border-left-width:\s*var\(--mio-border-hairline\)/s);
    expect(built).toMatch(/\.divide-y-mio-hairline[\s\S]*?var\(--mio-border-hairline\)/);
    expect(built).toMatch(/\.divide-x-mio-hairline[\s\S]*?var\(--mio-border-hairline\)/);
    expect(built).toMatch(/\.duration-mio-fast\s*\{[^}]*transition-duration:\s*var\(--mio-motion-fast\)/s);
    expect(built).toMatch(/\.duration-mio-normal\s*\{[^}]*transition-duration:\s*var\(--mio-motion-normal\)/s);
    expect(built).toMatch(/\.duration-mio-slow\s*\{[^}]*transition-duration:\s*var\(--mio-motion-slow\)/s);
    expect(built).toMatch(/\.ease-mio-out\s*\{[^}]*transition-timing-function:\s*var\(--mio-ease-out\)/s);
    expect(built).toMatch(/\.transition-colors\s*\{[^}]*transition-duration:\s*var\(--tw-duration,\s*var\(--mio-motion-fast\)\)/s);
  });

  it("维度 4（动效）：主路径零硬编码 duration-*/ease-* 与核心 CSS 过渡时长，且 data-motion-mode=instant 一键归零", () => {
    const tsxMotionHits: string[] = [];
    for (const file of collectMainPathTsFiles()) {
      tsxMotionHits.push(...scanQuotedClassMatches(file, RAW_DURATION_EASE_RE));
    }
    expect(tsxMotionHits, `发现硬编码 TSX 动效类:\n${tsxMotionHits.join("\n")}`).toEqual([]);

    const tokensCss = stripCssComments(fs.readFileSync(path.join(themeDir, "tokens.css"), "utf8"));
    for (const tokenDecl of [
      "--mio-motion-fast: 140ms;",
      "--mio-motion-normal: 200ms;",
      "--mio-motion-slow: 300ms;",
      "--mio-press-duration: 160ms;",
      "--mio-ease-out:",
    ]) {
      expect(tokensCss, `tokens.css 缺少动效变量 ${tokenDecl}`).toContain(tokenDecl);
    }

    const baseCss = stripCssComments(fs.readFileSync(path.join(themeDir, "base.css"), "utf8"));
    expect(baseCss).toContain(':root[data-motion-mode="instant"]');
    expect(baseCss).toMatch(/:root\[data-motion-mode="instant"\][\s\S]*?--mio-motion-fast:\s*0ms/);
    expect(baseCss).toMatch(/:root\[data-motion-mode="instant"\][\s\S]*?--mio-motion-normal:\s*0ms/);
    expect(baseCss).toMatch(/:root\[data-motion-mode="instant"\][\s\S]*?--mio-motion-slow:\s*0ms/);
    expect(baseCss).toMatch(/:root\[data-motion-mode="instant"\][\s\S]*?--mio-press-duration:\s*0ms/);
    expect(baseCss).toMatch(/:root\[data-motion-mode="instant"\][\s\S]*?transition-duration:\s*0ms\s*!important/);
    expect(baseCss).toMatch(/:root\[data-motion-mode="instant"\][\s\S]*?animation-duration:\s*0ms\s*!important/);

    // 检查核心主题 CSS 规则中的 transition 属性零硬编码字面量时长（排除 prefers-reduced-motion 与 instant 归零块）
    const cssMotionHits: string[] = [];
    for (const cssFile of [
      "base.css",
      "surfaces.css",
      "controls.css",
      "controlSockets.css",
      "overlays.css",
      "lockscreen.css",
      "swatchDeck.css",
    ]) {
      const clean = stripCssComments(fs.readFileSync(path.join(themeDir, cssFile), "utf8"));
      // 剥离 @media (prefers-reduced-motion: reduce) { ... } 尾块后扫描 transition 声明
      const reducedIdx = clean.indexOf("@media (prefers-reduced-motion: reduce)");
      const activeSection = reducedIdx >= 0 ? clean.slice(0, reducedIdx) : clean;
      for (const m of activeSection.matchAll(/transition\s*:([^;]+);/g)) {
        const val = m[1];
        if (/\b(?:[1-9]\d*(?:\.\d+)?|0?\.[1-9]\d*)(?:ms|s)\b/.test(val)) {
          cssMotionHits.push(`${cssFile}: transition: ${val.trim()}`);
        }
      }
      for (const m of activeSection.matchAll(/var\(\s*--mio-[a-z0-9-]+\s*,\s*\d+ms\s*\)/g)) {
        cssMotionHits.push(`${cssFile}: fallback ${m[0]}`);
      }
    }
    expect(cssMotionHits, `发现核心 CSS 硬编码过渡时长:\n${cssMotionHits.join("\n")}`).toEqual([]);

    // 运行时验证：paradigm='instant' 风格包写入 data-motion-mode="instant" 且色板过渡时长归零
    const basePack = resolveStylePack("mio_fluid");
    const instantPack: StylePack = {
      ...basePack,
      id: "custom_d6_instant_probe",
      tokens: {
        ...basePack.tokens,
        motion: {
          ...basePack.tokens.motion,
          paradigm: "instant",
          colorTransitionMs: 220,
        },
      },
    };
    tempPackIds.push(instantPack.id);
    registerStylePack(instantPack);
    applyResolvedStylePackToDocument(instantPack, THEME_PRESETS.claude.light, false, {}, "standard");
    expect(document.documentElement.dataset.motionMode).toBe("instant");
    expect(document.documentElement.style.getPropertyValue("--mio-color-transition-duration")).toBe("0ms");
  });

  it("维度 5（字体）：主路径 5 模块与 markdown.css 零硬编码 UI/代码 font-family（仅保留色卡艺术字白名单）", () => {
    const fontHits: string[] = [];
    const cssFiles = [
      ...MAIN_PATH_DIRS.flatMap((dir) => collectFiles(dir, [".css"])),
      path.join(srcRoot, "shared/render/markdown.css"),
    ].sort();

    for (const file of cssFiles) {
      const rel = relFromSrc(file);
      if (FONT_STACK_OWNER_FILES.has(rel) || rel.startsWith("designsystem/theme/kits/")) continue;
      const clean = stripCssComments(fs.readFileSync(file, "utf8"));
      // 剥离 swatchDeck.css 色卡艺术展示字白名单选择器块（.mio-swatch-wordmark / .mio-ink-wordmark）
      const checkable =
        rel === "designsystem/theme/swatchDeck.css"
          ? clean.replace(/\.mio-(?:swatch|ink)-wordmark\s*\{[^}]*\}/g, "")
          : clean;
      for (const m of checkable.matchAll(/font-family\s*:([^;]+);/g)) {
        const val = m[1].trim();
        if (!/^var\(--mio-(?:font-ui|font-mono|chat-font-family)\)$/.test(val)) {
          fontHits.push(`${rel}: font-family: ${val}`);
        }
      }
    }

    for (const file of collectMainPathTsFiles()) {
      const rel = relFromSrc(file);
      if (FONT_STACK_OWNER_FILES.has(rel) || rel === "designsystem/theme/gpuWarmup.ts") continue;
      const code = stripTsComments(fs.readFileSync(file, "utf8"));
      for (const m of code.matchAll(/fontFamily\s*:\s*["'`]([^"'`]+)["'`]/g)) {
        const val = m[1].trim();
        if (!/^var\(--mio-(?:font-ui|font-mono|chat-font-family)\)$/.test(val)) {
          fontHits.push(`${rel}: fontFamily: ${val}`);
        }
      }
    }

    expect(fontHits, `发现硬编码 UI/代码字体栈:\n${fontHits.join("\n")}`).toEqual([]);
  });

  it("维度 6（DOM/性能契约与行数红线）：聊天核心锚点、React.memo 与生产文件 <= 600 行零退化", () => {
    const timelineSrc = fs.readFileSync(
      path.join(srcRoot, "features/chat/timeline/MessageTimeline.tsx"),
      "utf8",
    );
    const bubbleSrc = fs.readFileSync(
      path.join(srcRoot, "features/chat/timeline/MessageBubble.tsx"),
      "utf8",
    );
    const composerSrc = fs.readFileSync(
      path.join(srcRoot, "features/chat/composer/ComposerBar.tsx"),
      "utf8",
    );

    const defaultChatStageSrc = fs.readFileSync(
      path.join(srcRoot, "designsystem/theme/packs/shared/DefaultChatStage.tsx"),
      "utf8",
    );

    expect(timelineSrc).toContain("mio-message-row");
    expect(timelineSrc).toContain("data-message-id");
    expect(timelineSrc).toContain("data-prose-anchor");
    expect(defaultChatStageSrc).toContain("data-prose-anchor");
    expect(bubbleSrc).toMatch(/memo\s*\(/);
    expect(composerSrc).toContain('data-chat-composer="true"');

    const overLimit: string[] = [];
    const allProdFiles = [
      ...MAIN_PATH_DIRS.flatMap((dir) => collectFiles(dir, [".ts", ".tsx", ".css"])),
      path.join(srcRoot, "shared/render/markdown.css"),
    ];
    for (const file of allProdFiles) {
      const lineCount = fs.readFileSync(file, "utf8").split(/\r?\n/).length;
      if (lineCount > 600) {
        overLimit.push(`${relFromSrc(file)} (${lineCount})`);
      }
    }
    expect(overLimit, `发现超 600 行生产文件:\n${overLimit.join("\n")}`).toEqual([]);
  });
});
