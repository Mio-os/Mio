import fs from "node:fs";
import path from "node:path";
import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { initializeDesktopStyleSystem } from "@/bootstrapStyleSystem";
import {
  applyResolvedStylePackToDocument,
  buildStyleKitCssRule,
  getAllStylePacks,
  getColorCatalogFacade,
  getPrimaryStylePackId,
  registerStylePack,
  resolveStylePack,
  StylePackValidationError,
  unregisterStylePack,
  type StylePack,
} from "@/designsystem";
import { ShellFrameHost } from "@/shell/ShellFrameHost";
import { computeWindowFluid } from "@/shell/useWindowTier";
import { useThemeStore } from "@/store/themeStore";

const SRC_ROOT = path.resolve(__dirname, "../src");
const DS_ROOT = path.join(SRC_ROOT, "designsystem");

function walkFiles(dir: string, exts: readonly string[]): string[] {
  if (!fs.existsSync(dir)) return [];
  const out: string[] = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    if (entry.name === "generated") continue;
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      out.push(...walkFiles(full, exts));
    } else if (exts.some((ext) => entry.name.endsWith(ext)) && !entry.name.endsWith(".d.ts")) {
      out.push(full);
    }
  }
  return out;
}

function collectRuntimeImportSpecifiers(filePath: string): string[] {
  const code = fs
    .readFileSync(filePath, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(?<![:\\])\/\/.*$/gm, "");
  const specs: string[] = [];
  const re = /(?:^|\n)\s*(?:import|export)\s+(?!type\b)[\s\S]*?\s+from\s+["']([^"']+)["']/g;
  for (const m of code.matchAll(re)) {
    const clause = m[0];
    const braceMatch = clause.match(/\{([\s\S]*?)\}/);
    if (braceMatch) {
      const members = braceMatch[1]
        .split(",")
        .map((s) => s.trim())
        .filter(Boolean);
      if (members.length > 0 && members.every((item) => /^type\s+/.test(item))) {
        continue;
      }
    }
    specs.push(m[1]);
  }
  const sideEffectRe = /(?:^|\n)\s*import\s+["']([^"']+)["']/g;
  for (const m of code.matchAll(sideEffectRe)) {
    specs.push(m[1]);
  }
  const dynamicRe = /\bimport\s*\(\s*["']([^"']+)["']\s*\)/g;
  for (const m of code.matchAll(dynamicRe)) {
    specs.push(m[1]);
  }
  return specs;
}

function collectAllImportSpecifiers(filePath: string): string[] {
  const code = fs
    .readFileSync(filePath, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(?<![:\\])\/\/.*$/gm, "");
  const specs: string[] = [];
  const re = /(?:^|\n)\s*(?:import|export)\s+(?:type\s+)?[\s\S]*?\s+from\s+["']([^"']+)["']/g;
  for (const m of code.matchAll(re)) {
    specs.push(m[1]);
  }
  const sideEffectRe = /(?:^|\n)\s*import\s+["']([^"']+)["']/g;
  for (const m of code.matchAll(sideEffectRe)) {
    specs.push(m[1]);
  }
  const dynamicRe = /\bimport\s*\(\s*["']([^"']+)["']\s*\)/g;
  for (const m of code.matchAll(dynamicRe)) {
    specs.push(m[1]);
  }
  return specs;
}

function resolveRelativeTsFile(fromFile: string, spec: string, fileSet: ReadonlySet<string>): string | null {
  if (spec.startsWith("@/")) {
    const abs = path.join(SRC_ROOT, spec.slice(2));
    for (const c of [abs, `${abs}.ts`, `${abs}.tsx`, path.join(abs, "index.ts"), path.join(abs, "index.tsx")]) {
      if (fileSet.has(c)) return c;
    }
    return null;
  }
  if (!spec.startsWith(".")) return null;
  const base = path.resolve(path.dirname(fromFile), spec);
  for (const c of [base, `${base}.ts`, `${base}.tsx`, path.join(base, "index.ts"), path.join(base, "index.tsx")]) {
    if (fileSet.has(c)) return c;
  }
  return null;
}

describe("Track B1 (T-D07 / T-D11 / T-D12): 中性默认外壳、全仓 --mio-* 零悬空与三层无环 DAG", () => {
  const tempIds: string[] = [];

  afterEach(() => {
    cleanup();
    initializeDesktopStyleSystem();
    while (tempIds.length > 0) {
      unregisterStylePack(tempIds.pop()!);
    }
    localStorage.clear();
    useThemeStore.getState().reloadFromStorage();
    useThemeStore.getState().setStyleKitId(getPrimaryStylePackId());
  });

  it("T-D07: ShellFrameHost 零 DefaultDesktopShell 回退、chrome 必填 Fail-Closed 且内置桌面壳保持零 data-tauri-drag-region", () => {
    const hostSrc = fs.readFileSync(path.join(SRC_ROOT, "shell/ShellFrameHost.tsx"), "utf8");
    expect(hostSrc).not.toContain("FluidDesktopShell");
    expect(hostSrc).not.toContain("DefaultDesktopShell");
    expect(fs.existsSync(path.join(DS_ROOT, "core/defaults"))).toBe(false);

    const fluid = resolveStylePack(getPrimaryStylePackId());
    const missingChromePack = {
      ...fluid,
      id: "custom_minimal_no_chrome_d07",
      label: "非法无壳包",
      chrome: undefined,
    } as unknown as StylePack;
    expect(() => registerStylePack(missingChromePack)).toThrow(StylePackValidationError);

    const customChromePack: StylePack = {
      ...fluid,
      id: "custom_chrome_d07",
      label: "自定义极简壳包",
      chrome: {
        ...fluid.chrome,
        DesktopShell: ({ children }) => (
          <div data-testid="custom-minimal-desktop-shell">{children}</div>
        ),
      },
    };
    tempIds.push(customChromePack.id);
    registerStylePack(customChromePack);

    const desktopFluid = computeWindowFluid(1440);
    act(() => useThemeStore.getState().setStyleKitId(customChromePack.id));
    const view = render(
      <ShellFrameHost activePage="chat" onSelectPage={() => {}} fluid={desktopFluid}>
        <div data-testid="neutral-shell-child">Custom Body</div>
      </ShellFrameHost>,
    );
    expect(screen.getByTestId("custom-minimal-desktop-shell")).toBeInTheDocument();
    expect(screen.queryByTestId("desktop-folder-frame")).toBeNull();
    expect(view.container.querySelector("clipPath")).toBeNull();
    expect(view.container.querySelector("[data-tauri-drag-region]")).toBeNull();
    expect(screen.getByTestId("neutral-shell-child")).toHaveTextContent("Custom Body");

    // I1 回归：FluidDesktopShell 在 isTauri=true 下零 data-tauri-drag-region 且双击顶栏不重复触发 onToggleMaximize（统一由 onHeaderMouseDown 处理）
    const FluidDesk = fluid.chrome.DesktopShell;
    const onHeaderMouseDown = vi.fn();
    const onToggleMaximize = vi.fn();
    const tauriView = render(
      <FluidDesk
        activeNavId="chat"
        title="Mio"
        navItems={[]}
        onSelectNav={() => {}}
        chromeMeta={fluid.chromeMeta}
        fluid={desktopFluid}
        isMobile={false}
        isTauri={true}
        hideBottomNav={false}
        bleedsLiveContent={false}
        background={{
          bgMode: "default",
          bgSolidColor: "#FAF9F5",
          bgGradientId: "warm_paper",
          bgOpacity: 1,
          activeImageUrl: "",
          isDark: false,
          supportsWallpaper: true,
        }}
        windowControls={{
          isTauri: true,
          maximized: false,
          windowControlsSide: "right",
          showWindowControls: false,
          icons: {
            lock: () => null,
            minimize: () => null,
            maximize: () => null,
            restore: () => null,
            close: () => null,
          },
          onHeaderMouseDown,
          onMinimize: () => {},
          onToggleMaximize,
          onClose: () => {},
        }}
      >
        <div>body</div>
      </FluidDesk>,
    );
    expect(tauriView.container.querySelector("[data-tauri-drag-region]")).toBeNull();
    const header = tauriView.container.querySelector("header")!;
    expect(header).not.toBeNull();
    fireEvent.mouseDown(header);
    expect(onHeaderMouseDown).toHaveBeenCalledTimes(1);
    fireEvent.doubleClick(header);
    expect(onToggleMaximize).not.toHaveBeenCalled();
    tauriView.unmount();

    act(() => useThemeStore.getState().setStyleKitId("mio_fluid"));
    view.rerender(
      <ShellFrameHost activePage="chat" onSelectPage={() => {}} fluid={desktopFluid}>
        <div data-testid="neutral-shell-child">Fluid Body</div>
      </ShellFrameHost>,
    );
    expect(screen.getByTestId("desktop-folder-frame")).toBeInTheDocument();
    view.unmount();
  });

  it("T-D11: 全仓 --mio-* 零悬空引用（tokens.css + styleKitCssCompiler + stylePackApplier + surfaceEngine 真输出联合闭环）", () => {
    const defined = new Set<string>();
    const tokensCss = fs.readFileSync(path.join(DS_ROOT, "core/styles/tokens.css"), "utf8");
    for (const m of tokensCss.matchAll(/(--mio-[a-z0-9-]+)\s*:/g)) defined.add(m[1]);

    // 真实运行所有内置风格包的明暗两态 CSS 编译 + DOM 派发，收集运行时真实产出的全部 --mio-* 变量
    const facade = getColorCatalogFacade();
    for (const pack of getAllStylePacks()) {
      const compiledCss = buildStyleKitCssRule(pack);
      for (const m of compiledCss.matchAll(/(--mio-[a-z0-9-]+)\s*:/g)) defined.add(m[1]);
      for (const isDark of [false, true]) {
        const baseInput = facade.resolveBaseColorInput("claude", isDark, null, "tonal_spot", "standard");
        applyResolvedStylePackToDocument(pack, baseInput, null);
        const rootStyle = document.documentElement.style;
        for (let i = 0; i < rootStyle.length; i++) {
          const prop = rootStyle.item(i);
          if (prop.startsWith("--mio-")) defined.add(prop);
        }
      }
    }

    // 额外收集非 packs/ 组件内联自定义变量（如 --mio-swatch-* / --mio-ink-card-*；排除 packs/ 防掩盖核心变量缺失）
    for (const file of walkFiles(SRC_ROOT, [".ts", ".tsx", ".css"])) {
      const rel = path.relative(SRC_ROOT, file).replace(/\\/g, "/");
      if (rel.startsWith("designsystem/packs/")) continue;
      const content = fs.readFileSync(file, "utf8");
      for (const m of content.matchAll(/["'](--mio-[a-z0-9-]+)["']\s*:/g)) defined.add(m[1]);
      for (const m of content.matchAll(/setProperty\(\s*["'](--mio-[a-z0-9-]+)["']/g)) {
        defined.add(m[1]);
      }
    }

    const dangling: string[] = [];
    for (const file of walkFiles(SRC_ROOT, [".css", ".ts", ".tsx"])) {
      const content = fs.readFileSync(file, "utf8");
      const rel = path.relative(SRC_ROOT, file).replace(/\\/g, "/");
      for (const m of content.matchAll(/var\(\s*(--mio-[a-z0-9-]+)/g)) {
        if (/^--mio-(?:pack|neu|lg)-/.test(m[1])) continue;
        if (m[1] === "--mio-top-fade-color") continue;
        if (!defined.has(m[1])) {
          dangling.push(`${rel}: ${m[1]}`);
        }
      }
    }
    expect(dangling, `存在悬空 --mio-* 引用: ${dangling.join(", ")}`).toEqual([]);
  });

  it("T-D12: designsystem/ 严格三层无环 DAG（color ↛ core/packs、core ↛ color/packs、packs ↛ color，index.ts 封口零 L1/L2B 泄露）", () => {
    const dsFiles = walkFiles(DS_ROOT, [".ts", ".tsx"]);
    const fileSet = new Set(dsFiles);
    const layerOf = (abs: string): string => {
      const rel = path.relative(DS_ROOT, abs).replace(/\\/g, "/");
      if (rel === "index.ts") return "barrel";
      return rel.split("/")[0];
    };

    const layerViolations: string[] = [];
    const runtimeGraph = new Map<string, string[]>();

    for (const file of dsFiles) {
      const srcLayer = layerOf(file);
      const srcRel = path.relative(DS_ROOT, file).replace(/\\/g, "/");
      for (const spec of collectAllImportSpecifiers(file)) {
        const target = resolveRelativeTsFile(file, spec, fileSet);
        if (!target) continue;
        const dstLayer = layerOf(target);
        const dstRel = path.relative(DS_ROOT, target).replace(/\\/g, "/");
        if (srcLayer === "color" && dstLayer !== "color") {
          layerViolations.push(`${srcRel} -> ${dstRel} (color 不得依赖 ${dstLayer})`);
        }
        if (srcLayer === "core" && (dstLayer === "color" || dstLayer === "packs")) {
          layerViolations.push(`${srcRel} -> ${dstRel} (core 不得静态依赖 ${dstLayer})`);
        }
        if (srcLayer === "packs" && dstLayer === "color") {
          layerViolations.push(`${srcRel} -> ${dstRel} (packs 不得依赖 color)`);
        }
        if ((srcLayer === "components" || srcLayer === "icons") && (dstLayer === "color" || dstLayer === "packs")) {
          layerViolations.push(`${srcRel} -> ${dstRel} (${srcLayer} 不得依赖 ${dstLayer})`);
        }
        if (srcLayer === "barrel" && (dstLayer === "color" || dstLayer === "packs")) {
          layerViolations.push(`${srcRel} -> ${dstRel} (index.ts 不得暴露 ${dstLayer})`);
        }
      }

      const runtimeDeps: string[] = [];
      for (const spec of collectRuntimeImportSpecifiers(file)) {
        const target = resolveRelativeTsFile(file, spec, fileSet);
        if (target) runtimeDeps.push(target);
      }
      runtimeGraph.set(file, runtimeDeps);
    }
    expect(layerViolations).toEqual([]);

    const color = new Map<string, number>();
    const cycles: string[] = [];
    const dfs = (u: string, stack: string[]) => {
      color.set(u, 1);
      stack.push(u);
      for (const v of runtimeGraph.get(u) ?? []) {
        if (color.get(v) === 1) {
          cycles.push(
            stack
              .slice(stack.indexOf(v))
              .concat(v)
              .map((p) => path.relative(DS_ROOT, p).replace(/\\/g, "/"))
              .join(" -> "),
          );
        } else if (!color.get(v)) {
          dfs(v, stack);
        }
      }
      stack.pop();
      color.set(u, 2);
    };
    for (const f of dsFiles) {
      if (!color.get(f)) dfs(f, []);
    }
    expect(cycles).toEqual([]);

    const barrelSrc = fs.readFileSync(path.join(DS_ROOT, "index.ts"), "utf8");
    for (const retired of [
      "THEME_PRESETS",
      "THEME_PRESET_LIST",
      "resolveThemePalette",
      "generateM3Palette",
      "INK_PACK_LIST",
      "INK_PACK_MAP",
      "applyInkPackToDocument",
      "applyMioThemeToDocument",
      "fluidPack",
      "neumorphismPack",
      "liquidGlassPack",
      "FluidDesktopShell",
      "MonolithDesktopShell",
      "FloatingIslandsDesktopShell",
      "DEFAULT_STYLE_PACK_ID",
      "BUILTIN_STYLE_PACKS",
      "STYLE_PACK_LIST",
      "ShellVariant",
      "DEFAULT_CUSTOM_SEED_HEX",
      "getColorSource",
      "getNeutralPreviewShadowPins",
      "DefaultDesktopShell",
      "DefaultMobileShell",
      "DefaultLockscreenShell",
      "WindowControlsCluster",
      "DefaultChatMessageFrame",
      "DefaultChatComposerChrome",
      "DefaultChatSidebarFrame",
      "DefaultChatTurnProcessChrome",
    ]) {
      expect(barrelSrc, `designsystem/index.ts 不得再导出已撤除符号: ${retired}`).not.toMatch(
        new RegExp(`\\b${retired}\\b`),
      );
    }
  });
});
