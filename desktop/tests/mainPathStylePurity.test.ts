import fs from "node:fs";
import path from "node:path";
import { createRequire } from "node:module";
import { createElement } from "react";
import { act, cleanup, render } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import {
  applyResolvedStylePackToDocument,
  Button,
  ContentReveal,
  IconButton,
  registerStylePack,
  resolveStylePack,
  THEME_PRESETS,
  unregisterStylePack,
  type StylePack,
} from "@/designsystem";
import { buildStyleKitCssRule } from "@/designsystem/theme/styleKitCssCompiler";

const require = createRequire(import.meta.url);
const ts = require("typescript") as typeof import("typescript");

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

const AMBIENT_LOOP_KEYFRAMES = new Set([
  "mio-turn-pill-pulse",
  "mio-prose-anchor-flash",
  "mio-avatar-surge",
  "mio-shimmer-pulse",
  "mio-flow-dash",
  "mio-flow-wait-pulse",
]);

const BUTTON_COMPONENT_TAGS = new Set([
  "Button",
  "IconButton",
  "ButtonLabel",
  "DefaultButton",
  "DefaultIconButton",
]);

const TW_VARIANT_PREFIX_RE = /^(?:[a-z0-9_\-[\]=/&*]+:)+/i;
const ROUNDED_FULL_BASE_RE = /^rounded(?:-[trblse]{1,2})?-full$/;
const RAW_BORDER_BASE_RE = /^border(?:-[trblxyse])?(?:-[1-9]\d*|-\[[1-9]\d*px\])?$/;
const RAW_DIVIDE_BASE_RE = /^divide-[xy](?:-[1-9]\d*|-\[[1-9]\d*px\])?$/;
const RAW_MOTION_BASE_RE =
  /^(?:duration-(?:\d+|\[(?!var\(--mio-)[^\]]+\])|ease-(?:in|out|in-out|linear|\[(?!var\(--mio-)[^\]]+\])|delay-(?:[1-9]\d*|\[(?!var\(--mio-)[^\]]+\]))$/;
const NONZERO_DURATION_RE = /\b(?:[1-9]\d*(?:\.\d+)?|0?\.[1-9]\d*)(?:ms|s)\b/;

interface TsxPurityScanResult {
  roundedFull: string[];
  rawButtons: string[];
  rawBorders: string[];
  rawDivides: string[];
  rawMotion: string[];
  inlineTransitions: string[];
  pressableOnButtons: string[];
  rawFontFamily: string[];
}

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

function stripCssComments(source: string): string {
  return source.replace(/\/\*[\s\S]*?\*\//g, "");
}

function relFromSrc(absPath: string): string {
  return path.relative(srcRoot, absPath).replace(/\\/g, "/");
}

function collectMainPathTsFiles(): string[] {
  return MAIN_PATH_DIRS.flatMap((dir) => collectFiles(dir, [".ts", ".tsx"])).sort();
}

function stripTwVariants(token: string): string {
  return token.replace(TW_VARIANT_PREFIX_RE, "");
}

/**
 * 基于真实 TypeScript TSX AST 扫描（彻底规避 JSX 文本撇号如 `Don't` 错位吞并、注释与 import 误报），
 * 全覆盖任意 Tailwind 变体前缀（`lg:`/`md:`/`hover:`/`motion-safe:`/`data-[active=true]:` 等）。
 */
function scanTsxSourcePurity(rel: string, source: string): TsxPurityScanResult {
  const result: TsxPurityScanResult = {
    roundedFull: [],
    rawButtons: [],
    rawBorders: [],
    rawDivides: [],
    rawMotion: [],
    inlineTransitions: [],
    pressableOnButtons: [],
    rawFontFamily: [],
  };

  const sf = ts.createSourceFile(
    rel,
    source,
    ts.ScriptTarget.Latest,
    true,
    rel.endsWith(".tsx") ? ts.ScriptKind.TSX : ts.ScriptKind.TS,
  );

  const lineOf = (pos: number) => sf.getLineAndCharacterOfPosition(pos).line + 1;

  const inspectClassText = (text: string, pos: number) => {
    const line = lineOf(pos);
    for (const rawTok of text.split(/\s+/)) {
      if (!rawTok) continue;
      const base = stripTwVariants(rawTok);
      if (ROUNDED_FULL_BASE_RE.test(base)) result.roundedFull.push(`${rel}:${line} (${rawTok})`);
      if (RAW_BORDER_BASE_RE.test(base)) result.rawBorders.push(`${rel}:${line} (${rawTok})`);
      if (RAW_DIVIDE_BASE_RE.test(base)) result.rawDivides.push(`${rel}:${line} (${rawTok})`);
      if (RAW_MOTION_BASE_RE.test(base)) result.rawMotion.push(`${rel}:${line} (${rawTok})`);
    }
  };

  const visit = (node: import("typescript").Node) => {
    if (ts.isImportDeclaration(node) || ts.isExportDeclaration(node) || ts.isTypeNode(node)) return;

    if (ts.isJsxOpeningElement(node) || ts.isJsxSelfClosingElement(node)) {
      const tag = node.tagName.getText(sf);
      if (tag === "button" && !RAW_BUTTON_ALLOWED_FILES.has(rel)) {
        result.rawButtons.push(`${rel}:${lineOf(node.getStart(sf))} (<button>)`);
      }
      if (BUTTON_COMPONENT_TAGS.has(tag)) {
        for (const prop of node.attributes.properties) {
          if (ts.isJsxAttribute(prop) && prop.name.getText(sf) === "className" && prop.initializer) {
            if (/\bmio-pressable\b/.test(prop.initializer.getText(sf))) {
              result.pressableOnButtons.push(`${rel}:${lineOf(prop.getStart(sf))} (<${tag}> className 混挂 mio-pressable)`);
            }
          }
        }
      }
    }

    if (ts.isBinaryExpression(node) && node.operatorToken.kind === ts.SyntaxKind.EqualsToken) {
      if (/\.style\.transition$/.test(node.left.getText(sf))) {
        const rhs = node.right.getText(sf);
        if (NONZERO_DURATION_RE.test(rhs) || /cubic-bezier\s*\(/.test(rhs)) {
          result.inlineTransitions.push(`${rel}:${lineOf(node.getStart(sf))} (${rhs})`);
        }
      }
    }

    if (ts.isPropertyAssignment(node)) {
      const propName = node.name.getText(sf).replace(/^["']|["']$/g, "");
      if (propName === "transition") {
        const rhs = node.initializer.getText(sf);
        if (NONZERO_DURATION_RE.test(rhs) || /cubic-bezier\s*\(/.test(rhs)) {
          result.inlineTransitions.push(`${rel}:${lineOf(node.getStart(sf))} (transition: ${rhs})`);
        }
      } else if (
        propName === "fontFamily" &&
        !FONT_STACK_OWNER_FILES.has(rel) &&
        rel !== "designsystem/theme/gpuWarmup.ts" &&
        (ts.isStringLiteral(node.initializer) || ts.isNoSubstitutionTemplateLiteral(node.initializer))
      ) {
        const val = node.initializer.text.trim();
        if (!/^var\(--mio-(?:font-ui|font-mono|chat-font-family)\)$/.test(val)) {
          result.rawFontFamily.push(`${rel}:${lineOf(node.getStart(sf))} (fontFamily: ${val})`);
        }
      }
    }

    if (
      ts.isStringLiteral(node) ||
      ts.isNoSubstitutionTemplateLiteral(node) ||
      ts.isTemplateHead(node) ||
      ts.isTemplateMiddle(node) ||
      ts.isTemplateTail(node)
    ) {
      const parent = node.parent;
      const isKey =
        (ts.isPropertyAssignment(parent) && parent.name === node) || ts.isPropertySignature(parent);
      if (!isKey) {
        inspectClassText(node.text, node.getStart(sf));
      }
    }

    ts.forEachChild(node, visit);
  };

  visit(sf);
  return result;
}

/**
 * 扫描主路径 CSS 的硬编码动效（transition / animation / cubic-bezier / var(--mio-*, Nms)）。
 * 仅允许 0ms/0s/0.01ms 归零声明，以及已挂接 instant 归零的白名单持续性脉冲/光纤循环动画。
 */
function scanCssMotionPurity(rel: string, rawCss: string): string[] {
  const clean = stripCssComments(rawCss);
  const hits: string[] = [];

  for (const m of clean.matchAll(/(?<![a-z0-9-])(transition(?:-[a-z-]+)?|animation(?:-[a-z-]+)?)\s*:([^;]+);/gi)) {
    const prop = m[1].toLowerCase();
    const val = m[2].trim();
    if (/cubic-bezier\s*\(/i.test(val)) {
      hits.push(`${rel}: ${prop}: ${val}`);
      continue;
    }
    const strippedZero = val.replace(/\b0\.01ms\b/gi, "0ms");
    if (!NONZERO_DURATION_RE.test(strippedZero)) continue;

    if (prop.startsWith("transition")) {
      hits.push(`${rel}: ${prop}: ${val}`);
    } else if (prop.startsWith("animation")) {
      const keyframeName = val.split(/\s+/)[0];
      if (!AMBIENT_LOOP_KEYFRAMES.has(keyframeName)) {
        hits.push(`${rel}: ${prop}: ${val}`);
      }
    }
  }

  for (const m of clean.matchAll(/var\(\s*--mio-[a-z0-9-]+\s*,\s*\d+(?:\.\d+)?m?s\s*\)/gi)) {
    hits.push(`${rel}: fallback ${m[0]}`);
  }
  return hits;
}

describe("Task D6: Desktop 主路径 5 模块 + markdown.css 6 维视觉破功点清零守门", () => {
  const tempPackIds: string[] = [];

  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
    while (tempPackIds.length > 0) {
      unregisterStylePack(tempPackIds.pop()!);
    }
    document.documentElement.removeAttribute("style");
    for (const key of Object.keys(document.documentElement.dataset)) {
      delete document.documentElement.dataset[key];
    }
  });

  it("维度 1–2（形状与控件）：主路径零 rounded-full、零业务裸 <button>、零 <Button>/<IconButton> 混挂 mio-pressable", () => {
    const roundedHits: string[] = [];
    const buttonHits: string[] = [];
    const pressableHits: string[] = [];

    for (const file of collectMainPathTsFiles()) {
      const rel = relFromSrc(file);
      const scan = scanTsxSourcePurity(rel, fs.readFileSync(file, "utf8"));
      roundedHits.push(...scan.roundedFull);
      buttonHits.push(...scan.rawButtons);
      pressableHits.push(...scan.pressableOnButtons);
    }

    expect(roundedHits, `发现未清零 rounded-full:\n${roundedHits.join("\n")}`).toEqual([]);
    expect(buttonHits, `发现未清零裸 <button>:\n${buttonHits.join("\n")}`).toEqual([]);
    expect(pressableHits, `发现 Button/IconButton 混挂 mio-pressable:\n${pressableHits.join("\n")}`).toEqual([]);
  });

  it("维度 3（边框）：主路径 5 模块零固定 1px/2px 裸边框与分隔线，markdown.css 与 Tailwind v4 编译实证全通过", async () => {
    const borderHits: string[] = [];
    for (const file of collectMainPathTsFiles()) {
      const scan = scanTsxSourcePurity(relFromSrc(file), fs.readFileSync(file, "utf8"));
      borderHits.push(...scan.rawBorders, ...scan.rawDivides);
    }
    expect(borderHits, `发现固定宽度裸边框/分隔线:\n${borderHits.join("\n")}`).toEqual([]);

    const markdownCss = stripCssComments(
      fs.readFileSync(path.join(srcRoot, "shared/render/markdown.css"), "utf8"),
    );
    expect(markdownCss).toContain("var(--mio-border-hairline)");
    expect(markdownCss).toContain(".mio-markdown hr");
    expect(markdownCss).not.toMatch(/border(?:-(?:top|right|bottom|left))?(?:-width)?\s*:[^;]*\b1px\b/i);

    const tw = require("tailwindcss") as {
      compile: (
        css: string,
        opts: {
          base?: string;
          loadStylesheet: (id: string, base: string) => Promise<{ content: string; base: string }>;
        },
      ) => Promise<{ build: (candidates: string[]) => string }>;
    };
    const compiler = await tw.compile(fs.readFileSync(path.join(themeDir, "index.css"), "utf8"), {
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

  it("维度 4（动效）：全主路径 TSX/CSS 零硬编码动效时长与内联 style.transition，且 instant 模式全链路归零", () => {
    const tsxMotionHits: string[] = [];
    const inlineTransitionHits: string[] = [];
    for (const file of collectMainPathTsFiles()) {
      const scan = scanTsxSourcePurity(relFromSrc(file), fs.readFileSync(file, "utf8"));
      tsxMotionHits.push(...scan.rawMotion);
      inlineTransitionHits.push(...scan.inlineTransitions);
    }
    expect(tsxMotionHits, `发现硬编码 TSX 动效类:\n${tsxMotionHits.join("\n")}`).toEqual([]);
    expect(inlineTransitionHits, `发现内联 style.transition 硬编码时长:\n${inlineTransitionHits.join("\n")}`).toEqual([]);

    // 扫描全部主路径 CSS（含 features/chat/views/liveFlow.css 与 shared/render/markdown.css）
    const cssMotionHits: string[] = [];
    const allMainCss = [
      ...MAIN_PATH_DIRS.flatMap((dir) => collectFiles(dir, [".css"])),
      path.join(srcRoot, "shared/render/markdown.css"),
    ].sort();
    for (const file of allMainCss) {
      const rel = relFromSrc(file);
      if (rel === "designsystem/theme/tokens.css" || rel.startsWith("designsystem/theme/kits/")) continue;
      cssMotionHits.push(...scanCssMotionPurity(rel, fs.readFileSync(file, "utf8")));
    }
    expect(cssMotionHits, `发现主路径 CSS 硬编码动效:\n${cssMotionHits.join("\n")}`).toEqual([]);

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
    expect(baseCss).toMatch(/:root\[data-motion-mode="instant"\][\s\S]*?transition-duration:\s*0ms\s*!important/);
    expect(baseCss).toMatch(/:root\[data-motion-mode="instant"\][\s\S]*?transition-delay:\s*0ms\s*!important/);
    expect(baseCss).toMatch(/:root\[data-motion-mode="instant"\][\s\S]*?animation-duration:\s*0ms\s*!important/);
    expect(baseCss).toMatch(/:root\[data-motion-mode="instant"\][\s\S]*?animation-delay:\s*0ms\s*!important/);

    const liveFlowCss = stripCssComments(
      fs.readFileSync(path.join(srcRoot, "features/chat/views/liveFlow.css"), "utf8"),
    );
    expect(liveFlowCss).toContain("calc(var(--mio-motion-slow) * 2) var(--mio-ease-out)");
    expect(liveFlowCss).toMatch(/:root\[data-motion-mode="instant"\]\s*\.mio-flow-dash/);
    expect(liveFlowCss).toMatch(/:root\[data-motion-mode="instant"\]\s*\.mio-flow-motion-particle/);

    const overlaysCss = stripCssComments(fs.readFileSync(path.join(themeDir, "overlays.css"), "utf8"));
    expect(overlaysCss).toContain("--_sheet-radius: var(--mio-radius-xl);");

    // 编译器与运行时双验证：instant 模式下 --mio-press-duration / --mio-view-fade-duration / --mio-color-transition-duration 源头归零
    const basePack = resolveStylePack("mio_fluid");
    const instantPack: StylePack = {
      ...basePack,
      id: "custom_d6_instant_probe",
      tokens: {
        ...basePack.tokens,
        motion: { ...basePack.tokens.motion, paradigm: "instant", colorTransitionMs: 220 },
      },
    };
    const compiledInstantCss = buildStyleKitCssRule(instantPack);
    expect(compiledInstantCss).toContain("--mio-press-duration: 0ms;");
    expect(compiledInstantCss).toContain("--mio-view-fade-duration: 0ms;");
    expect(compiledInstantCss).toContain("--mio-color-transition-duration: 0ms;");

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
      const scan = scanTsxSourcePurity(relFromSrc(file), fs.readFileSync(file, "utf8"));
      fontHits.push(...scan.rawFontFamily);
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

  it("负向反安慰剂自测：9 类带变体前缀/撇号/内联过渡/混挂类/CSS 违规样本必红，合法重置类零误报", () => {
    const poisonedTsx = `
      export function BadDemo() {
        const el = document.createElement("div");
        el.style.transition = "height 180ms cubic-bezier(0.2, 0.8, 0.2, 1)";
        return (
          <div>
            <span>Don't swallow me</span>
            <div
              style={{ transition: "opacity 200ms ease", fontFamily: "Arial, sans-serif" }}
              className="sm:rounded-full lg:divide-x md:divide-y divide-y-2 hover:duration-200 motion-safe:duration-300 md:ease-out delay-150 border-s border-e border-[2px] data-[active=true]:border"
            />
            <button type="button">raw</button>
            <Button className="mio-pressable">bad btn</Button>
            <IconButton label="x" className="mio-pressable">x</IconButton>
          </div>
        );
      }
    `;
    const bad = scanTsxSourcePurity("features/chat/BadDemo.tsx", poisonedTsx);
    expect(bad.roundedFull).toHaveLength(1);
    expect(bad.rawDivides).toHaveLength(3); // lg:divide-x, md:divide-y, divide-y-2
    expect(bad.rawBorders).toHaveLength(4); // border-s, border-e, border-[2px], data-[active=true]:border
    expect(bad.rawMotion).toHaveLength(4); // hover:duration-200, motion-safe:duration-300, md:ease-out, delay-150
    expect(bad.rawButtons).toHaveLength(1);
    expect(bad.inlineTransitions).toHaveLength(2);
    expect(bad.pressableOnButtons).toHaveLength(2);
    expect(bad.rawFontFamily).toHaveLength(1);

    const poisonedCss = `
      .a { transition: opacity 160ms ease; }
      .b { animation: custom-fade 650ms cubic-bezier(0.22, 1, 0.36, 1) forwards; }
      .c { --x: var(--mio-motion-fast, 150ms); }
    `;
    const badCssHits = scanCssMotionPurity("features/chat/bad.css", poisonedCss);
    expect(badCssHits).toHaveLength(3);
    expect(badCssHits.some((h) => h.includes("160ms"))).toBe(true);
    expect(badCssHits.some((h) => h.includes("cubic-bezier"))).toBe(true);
    expect(badCssHits.some((h) => h.includes("fallback"))).toBe(true);

    const cleanTsx = `
      export function GoodDemo() {
        return (
          <div className="rounded-mio-pill border-b-mio-hairline border-0 lg:divide-x-mio-hairline lg:divide-y-0 duration-mio-fast ease-mio-out">
            <span>It's totally fine</span>
            <Button variant="ghost" pressFeedback="pressable">ok</Button>
          </div>
        );
      }
    `;
    const clean = scanTsxSourcePurity("features/chat/GoodDemo.tsx", cleanTsx);
    expect(clean).toEqual({
      roundedFull: [],
      rawButtons: [],
      rawBorders: [],
      rawDivides: [],
      rawMotion: [],
      inlineTransitions: [],
      pressableOnButtons: [],
      rawFontFamily: [],
    });
  });

  it("专项回归（修复 #1 / #2 / #4）：IconButton 材质保活、pressFeedback 互斥与 ContentReveal instant 零停滞", () => {
    // 修复 #1：controls.css 与 controlSockets.css 保护 background-image 与 ghost 无双层悬停接缝
    const controlsCss = stripCssComments(fs.readFileSync(path.join(themeDir, "controls.css"), "utf8"));
    const socketsCss = stripCssComments(fs.readFileSync(path.join(themeDir, "controlSockets.css"), "utf8"));
    const iconHoverBlock = controlsCss.match(/\.mio-icon-btn:hover:not\(:disabled\)\s*\{[^}]*\}/)?.[0] ?? "";
    expect(iconHoverBlock).toContain("background-color: var(--mio-hover-fill-strong);");
    expect(iconHoverBlock).not.toMatch(/(?<![a-z-])background\s*:/);
    expect(controlsCss).toMatch(/\.mio-tactile\.mio-pressable:active:not\(:disabled\)\s*\{\s*transform:\s*none;\s*\}/);
    expect(socketsCss).toMatch(/\.mio-icon-btn\.mio-action-orb:hover:not\(:disabled\)[\s\S]*?background-image:\s*var\(--mio-action-orb-bg-image\)/);
    const ghostHoverBlock = socketsCss.match(/\.mio-btn-ghost:hover:not\(:disabled\)\s*\{[^}]*\}/)?.[0] ?? "";
    expect(ghostHoverBlock).toContain("background-color: var(--mio-hover-fill);");
    expect(socketsCss).toMatch(/\.mio-btn-ghost\[data-press-feedback="none"\]:hover:not\(:disabled\)[\s\S]*?background-color:\s*transparent/);

    // 修复 #2：Button / IconButton 的 pressFeedback 互斥输出（绝不同时挂 mio-tactile 与 mio-pressable）
    const btnView = render(
      createElement(
        "div",
        null,
        createElement(Button, { "data-testid": "b-def" } as never, "默认"),
        createElement(Button, { pressFeedback: "pressable", "data-testid": "b-press" } as never, "行"),
        createElement(Button, { pressFeedback: "none", "data-testid": "b-none" } as never, "无"),
        createElement(IconButton, { label: "i-press", pressFeedback: "pressable" }, "x"),
        createElement(IconButton, { label: "i-none", pressFeedback: "none" }, "x"),
      ),
    );
    const bDef = btnView.getByTestId("b-def");
    const bPress = btnView.getByTestId("b-press");
    const bNone = btnView.getByTestId("b-none");
    const iPress = btnView.getByLabelText("i-press");
    const iNone = btnView.getByLabelText("i-none");
    expect(bDef.className).toContain("mio-tactile");
    expect(bDef.className).not.toContain("mio-pressable");
    expect(bPress.className).toContain("mio-pressable");
    expect(bPress.className).not.toContain("mio-tactile");
    expect(bNone.className).not.toContain("mio-tactile");
    expect(bNone.className).not.toContain("mio-pressable");
    expect(bNone.getAttribute("data-press-feedback")).toBe("none");
    expect(iPress.className).toContain("mio-pressable");
    expect(iPress.className).not.toContain("mio-tactile");
    expect(iNone.className).not.toContain("mio-tactile");
    expect(iNone.className).not.toContain("mio-pressable");
    btnView.unmount();

    // 修复 #4：ContentReveal 在 instant 风格包与 data-motion-mode="instant" 下零 rAF/定时器瞬时展开与卸载
    const rafSpy = vi.spyOn(window, "requestAnimationFrame").mockImplementation(() => 99);
    const timerSpy = vi.spyOn(window, "setTimeout");

    // 4a. paradigm="instant"
    const basePack = resolveStylePack("mio_fluid");
    const instantPack: StylePack = {
      ...basePack,
      id: "custom_d6_reveal_instant",
      tokens: { ...basePack.tokens, motion: { ...basePack.tokens.motion, paradigm: "instant" } },
    };
    tempPackIds.push(instantPack.id);
    registerStylePack(instantPack);
    act(() => {
      applyResolvedStylePackToDocument(instantPack, THEME_PRESETS.claude.light, false, {}, "standard");
    });

    const revealView = render(
      createElement(ContentReveal, { visible: false, releaseWhenClosed: true }, createElement("span", null, "payload")),
    );
    expect(revealView.container.firstChild).toBeNull();

    rafSpy.mockClear();
    timerSpy.mockClear();
    revealView.rerender(
      createElement(ContentReveal, { visible: true, releaseWhenClosed: true }, createElement("span", null, "payload")),
    );
    expect(rafSpy).not.toHaveBeenCalled();
    expect(timerSpy).not.toHaveBeenCalled();
    const rootEl = revealView.container.firstElementChild as HTMLElement;
    expect(rootEl.getAttribute("data-reveal-open")).toBe("true");
    expect(rootEl.firstElementChild?.className).toContain("overflow-visible");

    rafSpy.mockClear();
    timerSpy.mockClear();
    revealView.rerender(
      createElement(ContentReveal, { visible: false, releaseWhenClosed: true }, createElement("span", null, "payload")),
    );
    expect(timerSpy).not.toHaveBeenCalled();
    expect(revealView.container.firstChild).toBeNull();
    revealView.unmount();

    // 4b. data-motion-mode="instant"（在 smooth 风格包下依然被 DOM 标志接管）
    act(() => {
      applyResolvedStylePackToDocument(basePack, THEME_PRESETS.claude.light, false, {}, "standard");
      document.documentElement.dataset.motionMode = "instant";
    });
    const domView = render(
      createElement(ContentReveal, { visible: false, releaseWhenClosed: true }, createElement("span", null, "dom-payload")),
    );
    rafSpy.mockClear();
    timerSpy.mockClear();
    domView.rerender(
      createElement(ContentReveal, { visible: true, releaseWhenClosed: true }, createElement("span", null, "dom-payload")),
    );
    expect(rafSpy).not.toHaveBeenCalled();
    expect(timerSpy).not.toHaveBeenCalled();
    expect(domView.container.firstElementChild?.getAttribute("data-reveal-open")).toBe("true");
    expect(domView.container.firstElementChild?.firstElementChild?.className).toContain("overflow-visible");
    domView.unmount();
  });
});
