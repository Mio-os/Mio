import fs from "node:fs";
import path from "node:path";
import { createRequire } from "node:module";
import { createElement } from "react";
import { act, cleanup, render } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import {
  applyResolvedStylePackToDocument,
  buildStyleKitCssRule,
  Button,
  ContentReveal,
  getColorCatalogFacade,
  IconButton,
  registerStylePack,
  resolveStylePack,
  unregisterStylePack,
  type StylePack,
} from "@/designsystem";
// @ts-expect-error ESM 门禁扫描脚本无 .d.ts 声明
import { isStylePurityExcludedPath, scanStylePurityForFile } from "../scripts/stylePurityScanner.mjs";

const require = createRequire(import.meta.url);

const srcRoot = path.resolve(__dirname, "../src");
const coreStylesDir = path.join(srcRoot, "designsystem/core/styles");

function relFromSrc(absPath: string): string {
  return path.relative(srcRoot, absPath).replace(/\\/g, "/");
}

function stripCssComments(source: string): string {
  return source.replace(/\/\*[\s\S]*?\*\//g, "");
}

function collectAllProductionFiles(exts: readonly string[]): string[] {
  const out: string[] = [];
  const walk = (dir: string) => {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const full = path.join(dir, entry.name);
      const rel = relFromSrc(full);
      if (entry.isDirectory()) {
        if (entry.name === "__tests__" || entry.name === "generated") continue;
        walk(full);
      } else if (!isStylePurityExcludedPath(rel) && exts.some((ext) => entry.name.endsWith(ext))) {
        out.push(full);
      }
    }
  };
  walk(srcRoot);
  return out.sort();
}

describe("Task D5 (T08): Desktop 全仓生产源码视觉纯度单源守门 + markdown.css / Tailwind v4 / 动效 / 控件回归", () => {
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

  it("单源全仓扫描（stylePurityScanner.mjs）：desktop/src/ 全部生产 TS/TSX/CSS 严格 0 违规", () => {
    const allFiles = collectAllProductionFiles([".ts", ".tsx", ".css"]);
    expect(allFiles.length).toBeGreaterThan(50);

    const violations: string[] = [];
    for (const file of allFiles) {
      const rel = relFromSrc(file);
      violations.push(...(scanStylePurityForFile(rel, fs.readFileSync(file, "utf8")) as string[]));
    }

    expect(
      violations,
      `单源扫描器检出全仓视觉纯度违规（${violations.length} 条）:\n${violations.join("\n")}`,
    ).toEqual([]);
  });

  it("边框与编译实证：markdown.css 消费 --mio-border-hairline 且 Tailwind v4 正确产出 12 条令牌语义类", async () => {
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
    const compiler = await tw.compile(fs.readFileSync(path.join(coreStylesDir, "index.css"), "utf8"), {
      base: coreStylesDir,
      loadStylesheet: async (id, base) => {
        if (id === "tailwindcss") {
          const p = require.resolve("tailwindcss/index.css");
          return { content: fs.readFileSync(p, "utf8"), base: path.dirname(p) };
        }
        if (id.startsWith(".")) {
          const p = path.resolve(base || coreStylesDir, id);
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

    expect(built).toMatch(
      /\.border-mio-hairline\s*\{[^}]*border-style:\s*var\(--tw-border-style\)[^}]*border-width:\s*var\(--mio-border-hairline\)/s,
    );
    expect(built).toMatch(
      /\.border-t-mio-hairline\s*\{[^}]*border-top-style:\s*var\(--tw-border-style\)[^}]*border-top-width:\s*var\(--mio-border-hairline\)/s,
    );
    expect(built).toMatch(
      /\.border-r-mio-hairline\s*\{[^}]*border-right-style:\s*var\(--tw-border-style\)[^}]*border-right-width:\s*var\(--mio-border-hairline\)/s,
    );
    expect(built).toMatch(
      /\.border-b-mio-hairline\s*\{[^}]*border-bottom-style:\s*var\(--tw-border-style\)[^}]*border-bottom-width:\s*var\(--mio-border-hairline\)/s,
    );
    expect(built).toMatch(
      /\.border-l-mio-hairline\s*\{[^}]*border-left-style:\s*var\(--tw-border-style\)[^}]*border-left-width:\s*var\(--mio-border-hairline\)/s,
    );
    expect(built).toMatch(/\.divide-y-mio-hairline[\s\S]*?var\(--mio-border-hairline\)/);
    expect(built).toMatch(/\.divide-x-mio-hairline[\s\S]*?var\(--mio-border-hairline\)/);
    expect(built).toMatch(/\.duration-mio-fast\s*\{[^}]*transition-duration:\s*var\(--mio-motion-fast\)/s);
    expect(built).toMatch(/\.duration-mio-normal\s*\{[^}]*transition-duration:\s*var\(--mio-motion-normal\)/s);
    expect(built).toMatch(/\.duration-mio-slow\s*\{[^}]*transition-duration:\s*var\(--mio-motion-slow\)/s);
    expect(built).toMatch(/\.ease-mio-out\s*\{[^}]*transition-timing-function:\s*var\(--mio-ease-out\)/s);
    expect(built).toMatch(
      /\.transition-colors\s*\{[^}]*transition-duration:\s*var\(--tw-duration,\s*var\(--mio-motion-fast\)\)/s,
    );
  });

  it("动效契约：styleKitCssCompiler / base.css / liveFlow.css / overlays.css 与 instant 模式编译器及运行时全链路归零", () => {
    const fluidPack = resolveStylePack("mio_fluid");
    const fluidCompiledCss = buildStyleKitCssRule(fluidPack);
    for (const tokenDecl of [
      "--mio-motion-fast: 140ms;",
      "--mio-motion-normal: 200ms;",
      "--mio-motion-slow: 300ms;",
      "--mio-press-duration: 160ms;",
      "--mio-ease-out:",
    ]) {
      expect(fluidCompiledCss, `mio_fluid 编译 CSS 缺少动效变量 ${tokenDecl}`).toContain(tokenDecl);
    }

    const baseCss = stripCssComments(fs.readFileSync(path.join(coreStylesDir, "base.css"), "utf8"));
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

    const overlaysCss = stripCssComments(fs.readFileSync(path.join(coreStylesDir, "overlays.css"), "utf8"));
    expect(overlaysCss).toContain("--_sheet-radius: var(--mio-radius-xl);");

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
    const lightInput = getColorCatalogFacade().resolveBaseColorInput(
      "claude",
      false,
      null,
      "tonal_spot",
      "standard",
    );
    applyResolvedStylePackToDocument(instantPack, lightInput, {});
    expect(document.documentElement.dataset.motionMode).toBe("instant");
    expect(document.documentElement.style.getPropertyValue("--mio-color-transition-duration")).toBe("0ms");
  });

  it("DOM/性能契约与行数红线：聊天核心锚点、React.memo 与全仓生产文件 <= 600 行零退化", () => {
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
    const fluidChatStageSrc = fs.readFileSync(
      path.join(srcRoot, "designsystem/packs/fluid/chatStage/FluidChatStage.tsx"),
      "utf8",
    );

    expect(fs.existsSync(path.join(srcRoot, "designsystem/core/defaults"))).toBe(false);
    expect(timelineSrc).toContain("mio-message-row");
    expect(timelineSrc).toContain("data-message-id");
    expect(timelineSrc).toContain("data-prose-anchor");
    expect(fluidChatStageSrc).toContain("data-prose-anchor");
    expect(bubbleSrc).toMatch(/memo\s*\(/);
    expect(composerSrc).toContain('data-chat-composer="true"');

    const overLimit: string[] = [];
    for (const file of collectAllProductionFiles([".ts", ".tsx", ".css"])) {
      const lineCount = fs.readFileSync(file, "utf8").split(/\r?\n/).length;
      if (lineCount > 600) {
        overLimit.push(`${relFromSrc(file)} (${lineCount})`);
      }
    }
    expect(overLimit, `发现超 600 行生产文件:\n${overLimit.join("\n")}`).toEqual([]);
  });

  it("单源扫描器负向反安慰剂回归：带变体前缀/撇号/内联过渡/混挂/CSS/裸 rounded/裸 shadow/<Surface as='button'> 必红，合法样本零误报", () => {
    const poisonedTsx = `
      export function BadDemo() {
        const el = document.createElement("div");
        el.style.transition = "height 180ms cubic-bezier(0.2, 0.8, 0.2, 1)";
        return (
          <div>
            <span>Don't swallow me</span>
            <div
              style={{ transition: "opacity 200ms ease", fontFamily: "Arial, sans-serif" }}
              className="sm:rounded-full rounded shadow-md lg:divide-x md:divide-y divide-y-2 hover:duration-200 motion-safe:duration-300 md:ease-out delay-150 border-s border-e border-[2px] data-[active=true]:border"
            />
            <Surface slot="card" as="button">bad surface</Surface>
            <button type="button">raw</button>
            <Button className="mio-pressable">bad btn</Button>
            <IconButton label="x" className="mio-pressable">x</IconButton>
          </div>
        );
      }
    `;
    const hits = scanStylePurityForFile("features/chat/BadDemo.tsx", poisonedTsx) as string[];
    for (const tag of [
      "[rounded-full]",
      "[bare-rounded]",
      "[raw-shadow]",
      "[surface-as-button]",
      "[raw-button]",
      "[pressable-on-button]",
      "[border]",
      "[divide]",
      "[motion]",
      "[inline-transition]",
      "[font]",
    ]) {
      expect(hits.some((h) => h.includes(tag)), `单源扫描器漏报 ${tag}`).toBe(true);
    }

    const poisonedCss = `
      .a { transition: opacity 160ms ease; }
      .b { animation: custom-fade 650ms cubic-bezier(0.22, 1, 0.36, 1) forwards; }
      .c { --x: var(--mio-motion-fast, 150ms); }
    `;
    const badCssHits = scanStylePurityForFile("features/chat/bad.css", poisonedCss) as string[];
    expect(badCssHits.some((h) => h.includes("160ms"))).toBe(true);
    expect(badCssHits.some((h) => h.includes("cubic-bezier"))).toBe(true);
    expect(badCssHits.some((h) => h.includes("[css-motion-fallback]"))).toBe(true);

    const cleanTsx = `
      export function GoodDemo({ shape = "rounded" }: { shape?: "rounded" | "pill" }) {
        return (
          <div className="rounded-mio-pill shadow-none shadow-[var(--mio-shadow-card)] border-b-mio-hairline border-0 lg:divide-x-mio-hairline lg:divide-y-0 duration-mio-fast ease-mio-out">
            <span>It's totally fine</span>
            <Surface slot="card" as="div">ok</Surface>
            <IconButton label="ok" shape="rounded">{shape}</IconButton>
            <Button variant="ghost" pressFeedback="pressable">ok</Button>
          </div>
        );
      }
    `;
    expect(scanStylePurityForFile("features/chat/GoodDemo.tsx", cleanTsx)).toEqual([]);
  });

  it("专项回归（修复 #1 / #2 / #4）：IconButton 材质保活、pressFeedback 互斥与 ContentReveal instant 零停滞", () => {
    const controlsCss = stripCssComments(fs.readFileSync(path.join(coreStylesDir, "controls.css"), "utf8"));
    const socketsCss = stripCssComments(fs.readFileSync(path.join(coreStylesDir, "controlSockets.css"), "utf8"));
    const iconHoverBlock = controlsCss.match(/\.mio-icon-btn:hover:not\(:disabled\)\s*\{[^}]*\}/)?.[0] ?? "";
    expect(iconHoverBlock).toContain("background-color: var(--mio-hover-fill-strong);");
    expect(iconHoverBlock).not.toMatch(/(?<![a-z-])background\s*:/);
    expect(controlsCss).toMatch(/\.mio-tactile\.mio-pressable:active:not\(:disabled\)\s*\{\s*transform:\s*none;\s*\}/);
    expect(socketsCss).toMatch(
      /\.mio-icon-btn\.mio-action-orb:hover:not\(:disabled\)[\s\S]*?background-image:\s*var\(--mio-action-orb-bg-image\)/,
    );
    const ghostHoverBlock = socketsCss.match(/\.mio-btn-ghost:hover:not\(:disabled\)\s*\{[^}]*\}/)?.[0] ?? "";
    expect(ghostHoverBlock).toContain("background-color: var(--mio-hover-fill);");
    expect(socketsCss).toMatch(
      /\.mio-btn-ghost\[data-press-feedback="none"\]:hover:not\(:disabled\)[\s\S]*?background-color:\s*transparent/,
    );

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

    const rafSpy = vi.spyOn(window, "requestAnimationFrame").mockImplementation(() => 99);
    const timerSpy = vi.spyOn(window, "setTimeout");

    const basePack = resolveStylePack("mio_fluid");
    const instantPack: StylePack = {
      ...basePack,
      id: "custom_d6_reveal_instant",
      tokens: { ...basePack.tokens, motion: { ...basePack.tokens.motion, paradigm: "instant" } },
    };
    tempPackIds.push(instantPack.id);
    registerStylePack(instantPack);
    const lightInput = getColorCatalogFacade().resolveBaseColorInput(
      "claude",
      false,
      null,
      "tonal_spot",
      "standard",
    );
    act(() => {
      applyResolvedStylePackToDocument(instantPack, lightInput, {});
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

    act(() => {
      applyResolvedStylePackToDocument(basePack, lightInput, {});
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
