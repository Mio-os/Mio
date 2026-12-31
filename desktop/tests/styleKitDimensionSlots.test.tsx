import fs from "node:fs";
import path from "node:path";
import { render } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import {
  applyResolvedStylePackToDocument,
  Badge,
  buildStyleKitCssRule,
  Button,
  EmptyState,
  getAllStylePacks,
  getColorCatalogFacade,
  IconButton,
  SwitchRow,
  TextArea,
  TextInput,
  Z_LAYER,
  resolveStylePack,
} from "@/designsystem";
import {
  BARE_VAR_FONT_SIZE_RE,
  findCssHardcodedSizes,
  findDesktopStyleSocketLeaks,
  findTsxHardcodedSizes,
} from "../scripts/check-gates.mjs";

const srcRoot = path.resolve(__dirname, "../src");
const coreStylesDir = path.join(srcRoot, "designsystem/core/styles");
const tokensCss = fs.readFileSync(path.join(coreStylesDir, "tokens.css"), "utf8");
const indexCss = fs.readFileSync(path.join(coreStylesDir, "index.css"), "utf8");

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

describe("StylePack 尺寸槽位契约一致性（L1 风格槽位 + L2 系统底线）", () => {
  it("全部 3 套内置 StylePack 经 buildStyleKitCssRule 编译产出完整 G1~G7 及动效槽位，且 --mio-density 真实驱动间距", () => {
    for (const pack of getAllStylePacks()) {
      const compiledCss = buildStyleKitCssRule(pack);
      const { tokens, chromeMeta } = pack;
      const exactEntries: Array<[string, string]> = [
        ["--mio-density", String(tokens.density)],
        ["--mio-top-bar-inset", `${chromeMeta.topBarHeightPx}px`],
        ["--mio-frame-outer-radius", `${chromeMeta.frameOuterRadiusPx}px`],
        ...Object.entries(tokens.typography.scale).map(([k, v]): [string, string] => [
          `--mio-text-${k}`,
          `${v}px`,
        ]),
        ...Object.entries(tokens.radii).map(([k, v]): [string, string] => [
          `--mio-radius-${k}`,
          `${v}px`,
        ]),
        ...Object.entries(tokens.icons).map(([k, v]): [string, string] => [
          `--mio-icon-${k}`,
          `${v}px`,
        ]),
        ...Object.entries(tokens.controls).map(([k, v]): [string, string] => [
          `--mio-control-h-${k}`,
          `${v}px`,
        ]),
        ["--mio-dialog-ideal-sm", `${tokens.overlays.dialogIdealSm}px`],
        ["--mio-dialog-ideal-md", `${tokens.overlays.dialogIdealMd}px`],
        ["--mio-dialog-ideal-lg", `${tokens.overlays.dialogIdealLg}px`],
        ["--mio-dialog-ideal-max-h", `${tokens.overlays.dialogIdealMaxH}px`],
        ["--mio-popover-ideal-sm", `${tokens.overlays.popoverIdealSm}px`],
        ["--mio-popover-ideal-md", `${tokens.overlays.popoverIdealMd}px`],
        ["--mio-popover-ideal-lg", `${tokens.overlays.popoverIdealLg}px`],
        ["--mio-popover-ideal-max-h", `${tokens.overlays.popoverIdealMaxH}px`],
        ["--mio-border-hairline", `${tokens.borders.hairline}px`],
        ["--mio-border-strong", `${tokens.borders.strong}px`],
        ["--mio-touch-min", `${tokens.baselines.touchTargetMinPx}px`],
        ["--mio-page-side-inset", `${tokens.baselines.pageSideInsetPx}px`],
        ["--mio-anchor-gap", `${tokens.baselines.anchorGapPx}px`],
        ["--mio-viewport-edge-gap", `${tokens.baselines.viewportEdgeGapPx}px`],
        ["--mio-avatar-size", `${tokens.baselines.avatarSizePx}px`],
        ["--mio-chat-avatar-size", `${tokens.baselines.chatAvatarSizePx}px`],
        ["--mio-motion-fast", `${tokens.motion.fastMs ?? 140}ms`],
        ["--mio-motion-normal", `${tokens.motion.normalMs ?? 200}ms`],
        ["--mio-motion-slow", `${tokens.motion.slowMs ?? 300}ms`],
        ["--mio-press-duration", `${tokens.motion.pressDurationMs}ms`],
        ["--mio-press-scale", String(tokens.motion.pressScale)],
        ["--mio-view-fade-duration", `${tokens.motion.viewFadeDurationMs}ms`],
      ];

      for (const [varName, value] of exactEntries) {
        const pattern = new RegExp(`${varName}\\s*:\\s*${value.replace(".", "\\.")}\\s*;`);
        expect(compiledCss, `${pack.id} 编译结果缺少或值不一致: ${varName}: ${value}`).toMatch(
          pattern,
        );
      }

      // G3 间距必须经 calc(Xpx * var(--mio-density)) 真实消费 --mio-density，杜绝假抽象死变量
      for (const [k, v] of Object.entries(tokens.spacing)) {
        const pattern = new RegExp(
          `--mio-space-${k}\\s*:\\s*calc\\(${v}px\\s*\\*\\s*var\\(--mio-density\\)\\)\\s*;`,
        );
        expect(compiledCss, `${pack.id} 未将 --mio-density 接入 --mio-space-${k}`).toMatch(
          pattern,
        );
      }
    }
  });

  it("tokens.css 锁死 L2 系统硬底线护栏（零静态 baselines 兜底），index.css 通过 @theme inline 暴露全部语义类", () => {
    for (const invariant of [
      "--mio-safe-top",
      "--mio-safe-bottom",
      "--mio-dialog-w-sm",
      "--mio-dialog-w-md",
      "--mio-dialog-w-lg",
      "--mio-dialog-max-h",
      "--mio-popover-w-sm",
      "--mio-popover-w-md",
      "--mio-popover-w-lg",
      "--mio-popover-max-h",
    ]) {
      expect(tokensCss, `tokens.css 缺少硬底线变量 ${invariant}`).toContain(`${invariant}:`);
    }
    expect(tokensCss).not.toContain("--mio-touch-min:");
    expect(tokensCss).not.toContain("--mio-viewport-edge-gap:");
    // 验证 --mio-viewport-edge-gap 被真实消费，而非悬空死变量
    expect(tokensCss).toContain("calc(100vw - var(--mio-viewport-edge-gap) * 2)");

    for (const themeVar of [
      "--text-mio-2xs",
      "--text-mio-xs",
      "--text-mio-sm",
      "--text-mio-base",
      "--text-mio-md",
      "--text-mio-lg",
      "--text-mio-xl",
      "--text-mio-2xl",
      "--radius-mio-xs",
      "--radius-mio-sm",
      "--radius-mio-md",
      "--radius-mio-lg",
      "--radius-mio-xl",
      "--radius-mio-pill",
      "--spacing-mio-icon-md",
      "--spacing-mio-control-md",
      "--spacing-mio-touch",
    ]) {
      expect(indexCss, `index.css @theme inline 缺少 ${themeVar}`).toContain(`${themeVar}:`);
    }
  });

  it("applyResolvedStylePackToDocument 仅切换有效语义 dataset 且零几何内联覆写，不写死属性 data-shell-variant/data-canvas-theme", () => {
    document.documentElement.removeAttribute("style");
    for (const key of Object.keys(document.documentElement.dataset)) {
      delete document.documentElement.dataset[key];
    }
    const claudeLight = getColorCatalogFacade().resolveBaseColorInput(
      "claude",
      false,
      null,
      "tonal_spot",
      "standard",
    );
    applyResolvedStylePackToDocument(resolveStylePack("mio_fluid"), claudeLight, {});
    expect(document.documentElement.dataset.styleKit).toBe("mio_fluid");
    expect(document.documentElement.dataset.shellVariant).toBeUndefined();
    expect(document.documentElement.dataset.canvasTheme).toBeUndefined();
    expect(document.documentElement.style.getPropertyValue("--mio-radius-md")).toBe("");
    expect(document.documentElement.style.getPropertyValue("--mio-top-bar-inset")).toBe("");
  });

  it("lockscreen.css 坚持 L3 私有变量 `--_capsule-*` + clamp() 响应式，并用 margin: auto 防矮屏截顶", () => {
    const lockCss = fs.readFileSync(path.join(coreStylesDir, "lockscreen.css"), "utf8");
    expect(lockCss).toMatch(/--_capsule-w\s*:\s*clamp\(/);
    expect(lockCss).toMatch(/--_capsule-h\s*:\s*clamp\(/);
    expect(lockCss).toContain("width: min(100%, var(--mio-dialog-w-sm));");
    expect(lockCss).toContain("max-height: var(--mio-dialog-max-h);");
    expect(lockCss).toContain("overflow-y: auto;");
    expect(lockCss).toContain("margin: auto;");
    // 反例守门：禁止回流固定高度，禁止在 overflow-y: auto 容器用 align-items: center + justify-content: center 截顶
    expect(lockCss).not.toMatch(/^\s*min-height\s*:\s*468px\s*;/m);
    expect(lockCss).not.toMatch(/\.mio-lock-stage\s*\{[^}]*justify-content\s*:\s*center/s);
    expect(lockCss).not.toMatch(/\.mio-lock-modal-backdrop\s*\{[^}]*justify-content\s*:\s*center/s);
  });

  it("真实扫描全仓 src/**/*.{ts,tsx,css}：所有引用的 --mio-* 变量均有声明来源（零悬空拼写/死引用）", () => {
    const defined = new Set<string>();
    const defRe = /(--mio-[a-z0-9-]+)\s*:/g;
    for (const file of collectSourceFiles(srcRoot, [".css", ".ts", ".tsx"])) {
      const content = fs.readFileSync(file, "utf8");
      for (const m of content.matchAll(defRe)) {
        defined.add(m[1]);
      }
      // React inline style 对象属性 `"--mio-...": value`（含引号）
      for (const m of content.matchAll(/["'](--mio-[a-z0-9-]+)["']\s*:/g)) {
        defined.add(m[1]);
      }
      // JS setProperty("--mio-...", ...) 写入的运行时变量
      for (const m of content.matchAll(/setProperty\(\s*["'](--mio-[a-z0-9-]+)["']/g)) {
        defined.add(m[1]);
      }
    }
    // 真实运行编译产物与运行时派发器，采集全部由编译器/StylePack 写入的变量
    const catalog = getColorCatalogFacade();
    const lightInput = catalog.resolveBaseColorInput("claude", false, null, "tonal_spot", "standard");
    const darkInput = catalog.resolveBaseColorInput("claude", true, null, "tonal_spot", "standard");
    for (const pack of getAllStylePacks()) {
      for (const m of buildStyleKitCssRule(pack).matchAll(defRe)) {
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
    const refRe = /var\(\s*(--mio-[a-z0-9-]+)/g;
    for (const file of collectSourceFiles(srcRoot, [".css", ".ts", ".tsx"])) {
      const content = fs.readFileSync(file, "utf8");
      const rel = path.relative(srcRoot, file).replace(/\\/g, "/");
      for (const m of content.matchAll(refRe)) {
        if (!defined.has(m[1])) {
          dangling.push(`${rel}: ${m[1]}`);
        }
      }
    }
    expect(dangling, `发现未声明的悬空 --mio-* 变量引用: ${dangling.join(", ")}`).toEqual([]);
  });

  it("反安慰剂门禁验证：Gate #14 与 Gate #23（TSX + CSS）对非法裸像素必拦截、对合规语义类与 --_* 必放行", () => {
    // Gate #14：text-[var(--mio-text-2xl)] 必须被拦（Tailwind v4 会错判为 color）
    expect(BARE_VAR_FONT_SIZE_RE.test('className="text-[var(--mio-text-2xl)]"')).toBe(true);
    expect(BARE_VAR_FONT_SIZE_RE.test('className="text-mio-2xl"')).toBe(false);

    // Gate #23a（TSX）：反例必须命中
    for (const bad of [
      'className="text-[13px]"',
      'className="text-[length:13px]"',
      'className="text-[0.875rem]"',
      'className="text-[.875rem]"',
      'className="rounded-[12px]"',
      'className="-mt-[10px]"',
      'className="ps-[12px]"',
      'className="size-[18px]"',
      'className="h-[36px]"',
      'className="min-h-[44px]"',
      'className="max-w-[780px]"',
      'style={{ paddingTop: "max(12px, env(safe-area-inset-top))" }}',
    ]) {
      expect(findTsxHardcodedSizes(bad).length, `Gate #23a 漏放了非法 TSX: ${bad}`).toBeGreaterThan(0);
    }

    // Gate #23a（TSX）：正例必须放行
    for (const good of [
      'className="text-mio-base rounded-mio-md p-mio-base h-mio-control-md min-h-mio-touch"',
      'className="max-w-[var(--mio-dialog-w-lg)] w-[var(--mio-popover-w-md)]"',
      'className="max-w-[min(calc(100vw-var(--mio-space-2xl)),780px)]"',
    ]) {
      expect(findTsxHardcodedSizes(good), `Gate #23a 误杀了合规 TSX: ${good}`).toEqual([]);
    }

    // Gate #23b（CSS）：单行/多行/嵌套 @media/字符串内含 "//"/空 keyframes 后泄漏/var 回退夹带像素/rem/未命名自定义变量/border 必须全部命中
    for (const badCss of [
      ".a { width: 200px; }",
      ".a {\n  padding:\n    12px 16px;\n}",
      ".a { display: flex; gap: 16px; }",
      ".a { width: 200px }",
      "@keyframes empty {}\n.bad { width: 200px; }",
      ".card { @media (max-width: 480px) { width: 300px; padding: 20px; } }",
      '.card { content: "//"; width: 200px; }',
      ".a { width: var(--mio-x, 240px); }",
      ".a { font-size: 1.25rem; }",
      ".a { font-size: .75rem; }",
      ".a { border: 1px solid red; }",
      ".a { outline-offset: 2px; }",
      ".a { --foo: 20px; width: var(--foo); }",
    ]) {
      expect(findCssHardcodedSizes(badCss).length, `Gate #23b 漏放了非法 CSS: ${badCss}`).toBeGreaterThan(0);
    }

    // Gate #23b（CSS）：合规 var(--mio-*) / var(--_*) / 0px / @keyframes 内位移必须放行
    const goodCss = `
      @keyframes pop {
        from { transform: translateY(8px); }
        to { transform: translateY(0px); }
      }
      .ok {
        --_capsule-w: clamp(164px, 44vw, 214px);
        width: var(--_capsule-w);
        padding: 0 var(--mio-space-lg);
        margin: 0.0px 0.0rem .0px 0px;
        border: var(--mio-border-hairline) solid var(--mio-border);
        border-radius: var(--mio-radius-xl);
      }
    `;
    expect(findCssHardcodedSizes(goodCss)).toEqual([]);

    // Gate #24（CPU 风格插槽守门）：反例必拦、正例必放行
    expect(
      findDesktopStyleSocketLeaks(
        "features/settings/Bad.tsx",
        'const x = s.activeSurfaceRecipe.baseKind === "monolith"; const y = id === "mio_neumorphism";',
      ).length,
    ).toBe(2);
    expect(
      findDesktopStyleSocketLeaks(
        "shell/BadFrame.tsx",
        '<div className="mio-lg-island" style={{ color: "var(--mio-neu-base)" }} />',
      ).length,
    ).toBe(2);
    expect(
      findDesktopStyleSocketLeaks(
        "designsystem/packs/custom/custom.css",
        ':root[data-style-kit="custom"] .mio-btn-primary { color: red; }',
      ).length,
    ).toBe(1);
    expect(
      findDesktopStyleSocketLeaks(
        "designsystem/packs/custom/custom.css",
        ".mio-neu-ctrl { box-shadow: none; }",
      ).length,
    ).toBe(1);
    expect(
      findDesktopStyleSocketLeaks(
        "designsystem/packs/custom/custom.css",
        ':root[data-style-kit="custom"] { --mio-density: 1; .mio-btn-primary { color: red; } }',
      ).length,
    ).toBe(1);
    expect(
      findDesktopStyleSocketLeaks(
        "designsystem/core/styles/surfaces.css",
        ':root[data-style-kit="mio_liquid_glass"] .mio-bg-canvas { background: black; }',
      ).length,
    ).toBe(1);
    expect(
      findDesktopStyleSocketLeaks(
        "features/settings/Good.tsx",
        "const supports = useThemeStore((s) => s.supportsWallpaper);",
      ),
    ).toEqual([]);
    // 退役目录 theme/ 与 kits/ 已物理清退并 Fail-Closed 拦截复辟，即便内容为合法 :root 引脚表也必报红
    expect(
      findDesktopStyleSocketLeaks(
        "designsystem/theme/kits/custom.css",
        ':root[data-style-kit="custom"] { --mio-btn-primary-bg: var(--mio-neu-base); }',
      ).length,
    ).toBeGreaterThan(0);
    expect(
      findDesktopStyleSocketLeaks(
        "designsystem/packs/custom/custom.css",
        ':root[data-style-kit="custom"] { --mio-btn-primary-bg: var(--mio-neu-base); }',
      ),
    ).toEqual([]);
    expect(
      findDesktopStyleSocketLeaks(
        "designsystem/packs/custom/custom.css",
        ':root[data-style-kit="custom"][data-mode="dark"] { --mio-canvas-bg: #000000; }',
      ),
    ).toEqual([]);
  });

  it("Tailwind v4 级联防反压回归：5 基础组件默认几何归入 @layer components，外部覆写类零正则干净生效", () => {
    const iconView = render(
      <IconButton label="圆钮" className="h-8 w-8 rounded-full">
        x
      </IconButton>,
    );
    const iconBtn = iconView.getByRole("button", { name: "圆钮" });
    expect(iconBtn.className).toContain("mio-icon-btn");
    expect(iconBtn.className).toContain("rounded-full");
    expect(iconBtn.className).not.toContain("rounded-mio-sm");
    expect(iconBtn.className).not.toContain("h-mio-control-");
    expect(iconBtn.className).not.toContain("w-mio-control-");
    iconView.unmount();

    const pillView = render(<Button pill>胶囊</Button>);
    const pillBtn = pillView.getByRole("button", { name: "胶囊" });
    expect(pillBtn.className).toContain("mio-btn");
    expect(pillBtn.className).toContain("mio-btn-pill");
    expect(pillBtn.className).not.toContain("rounded-mio-sm");
    pillView.unmount();

    const emptyView = render(<EmptyState label="空" className="min-h-0 text-mio-xs" />);
    const emptyEl = emptyView.getByText("空");
    expect(emptyEl.className).toContain("mio-empty-compact");
    expect(emptyEl.className).toContain("min-h-0");
    expect(emptyEl.className).not.toContain("min-h-mio-touch");
    expect(emptyEl.className).toContain("text-mio-xs");
    expect(emptyEl.className).not.toContain("text-mio-base");
    emptyView.unmount();

    const inputView = render(<TextInput aria-label="输入框" className="py-1 text-mio-xs" />);
    const inputEl = inputView.getByLabelText("输入框");
    expect(inputEl.className).toContain("mio-field");
    expect(inputEl.className).toContain("py-1");
    expect(inputEl.className).not.toContain("py-mio-sm");
    expect(inputEl.className).not.toContain("text-mio-base");
    inputView.unmount();

    // 单侧 pl-8 / 单角 rounded-t-mio-sm 仅覆写对应侧，基础几何由 @layer components (.mio-field / .mio-btn-md) 兜底保留
    const searchInput = render(<TextInput aria-label="搜索框" className="pl-8" />);
    expect(searchInput.getByLabelText("搜索框").className).toContain("mio-field");
    expect(searchInput.getByLabelText("搜索框").className).toContain("pl-8");
    searchInput.unmount();

    const tabBtn = render(<Button className="rounded-t-mio-sm">单角</Button>);
    expect(tabBtn.getByRole("button", { name: "单角" }).className).toContain("mio-btn-md");
    expect(tabBtn.getByRole("button", { name: "单角" }).className).toContain("rounded-t-mio-sm");
    tabBtn.unmount();

    const badgeView = render(
      <Badge tone="neutral" size="sm" className="px-3 py-1 font-semibold text-mio-sm text-[var(--mio-text)]">
        徽标
      </Badge>,
    );
    const badgeEl = badgeView.getByText("徽标");
    expect(badgeEl.className).toContain("mio-badge");
    expect(badgeEl.className).toContain("mio-badge-sm");
    expect(badgeEl.className).toContain("text-mio-sm");
    expect(badgeEl.className).toContain("text-[var(--mio-text)]");
    expect(badgeEl.className).not.toContain("text-[var(--mio-text-muted)]");
    expect(badgeEl.className).not.toContain("text-mio-xs");
    expect(badgeEl.className).not.toContain("px-2.5");
    expect(badgeEl.className).not.toContain("py-0.5");
    badgeView.unmount();

    const truncBadge = render(
      <Badge tone="neutral" size="sm" mono className="truncate">
        mcp__very_long_tool_name
      </Badge>,
    );
    const truncEl = truncBadge.getByText("mcp__very_long_tool_name");
    expect(truncEl.className).toContain("mio-badge");
    expect(truncEl.className).toContain("truncate");
    expect(truncEl.className).not.toContain("shrink-0");
    expect(truncEl.className).not.toContain("whitespace-nowrap");
    truncBadge.unmount();

    const betweenBtn = render(
      <Button className="w-full justify-between gap-1">分布</Button>,
    );
    expect(betweenBtn.getByRole("button", { name: "分布" }).className).toContain("mio-btn");
    expect(betweenBtn.getByRole("button", { name: "分布" }).className).toContain("justify-between");
    expect(betweenBtn.getByRole("button", { name: "分布" }).className).not.toContain("justify-center");
    expect(betweenBtn.getByRole("button", { name: "分布" }).className).not.toContain("gap-1.5");
    betweenBtn.unmount();

    const tightSwitch = render(
      <SwitchRow label="紧凑开关" checked={false} onChange={() => {}} className="gap-3 py-0" />,
    );
    const switchRoot = tightSwitch.container.firstElementChild as HTMLElement;
    expect(switchRoot.className).toContain("mio-switch-row");
    expect(switchRoot.className).not.toContain("py-1.5");
    expect(switchRoot.className).not.toContain("gap-4");
    tightSwitch.unmount();

    expect(findTsxHardcodedSizes('<div className="rounded-lg text-sm" />').length).toBeGreaterThan(0);

    const areaView = render(<TextArea aria-label="文本域" className="resize-none" />);
    expect(areaView.getByLabelText("文本域").className).toContain("mio-textarea");
    expect(areaView.getByLabelText("文本域").className).toContain("resize-none");
    expect(areaView.getByLabelText("文本域").className).not.toContain("resize-y");
    areaView.unmount();

    // controls.css 必须将 5 基础组件与控件类包裹在 @layer components 中，同时保留 .mio-pressable:hover 无层悬停反馈
    const controlsCss = fs.readFileSync(path.join(coreStylesDir, "controls.css"), "utf8");
    expect(controlsCss).toContain("@layer components {");
    expect(controlsCss).toContain(".mio-badge.truncate");
    const layerEndIdx = controlsCss.indexOf("\n}\n\n/* 列表行/卡片通用悬停底色");
    const pressableHoverIdx = controlsCss.indexOf(".mio-pressable:hover:not(:disabled)");
    expect(layerEndIdx).toBeGreaterThan(0);
    expect(pressableHoverIdx).toBeGreaterThan(layerEndIdx);
  });

  it("T06: tokens.css 11 个 --mio-z-* 与 Z_LAYER 1:1 对齐，清除 4 处 CSS 魔法 z-index、硬阴影/模糊与非 scale 强缩放", () => {
    const zTokenPairs: ReadonlyArray<[string, number]> = [
      ["--mio-z-canvas", Z_LAYER.canvas],
      ["--mio-z-content", Z_LAYER.content],
      ["--mio-z-floating", Z_LAYER.floating],
      ["--mio-z-frame", Z_LAYER.frame],
      ["--mio-z-drawer", Z_LAYER.drawer],
      ["--mio-z-header", Z_LAYER.header],
      ["--mio-z-pet", Z_LAYER.pet],
      ["--mio-z-popover", Z_LAYER.popover],
      ["--mio-z-modal", Z_LAYER.modal],
      ["--mio-z-modal-popover", Z_LAYER.modalPopover],
      ["--mio-z-toast", Z_LAYER.toast],
    ];
    for (const [cssVar, expectedVal] of zTokenPairs) {
      const m = tokensCss.match(new RegExp(`${cssVar}\\s*:\\s*(\\d+)\\s*;`));
      expect(m, `tokens.css 缺少 ${cssVar}`).not.toBeNull();
      expect(Number(m![1]), `${cssVar} 与 Z_LAYER 不一致`).toBe(expectedVal);
    }

    const baseCss = fs.readFileSync(path.join(coreStylesDir, "base.css"), "utf8");
    const controlsCss = fs.readFileSync(path.join(coreStylesDir, "controls.css"), "utf8");
    const socketsCss = fs.readFileSync(path.join(coreStylesDir, "controlSockets.css"), "utf8");
    const lockCss = fs.readFileSync(path.join(coreStylesDir, "lockscreen.css"), "utf8");
    const swatchCss = fs.readFileSync(path.join(coreStylesDir, "swatchDeck.css"), "utf8");

    // 4 处 CSS 非零魔法 z-index 全部清零（仅允许 0 / 1 / auto / var(--mio-z-*)）
    for (const [name, css] of [
      ["base.css", baseCss],
      ["controls.css", controlsCss],
      ["controlSockets.css", socketsCss],
      ["lockscreen.css", lockCss],
      ["swatchDeck.css", swatchCss],
    ] as const) {
      const clean = css.replace(/\/\*[\s\S]*?\*\//g, "");
      const magicZ: string[] = [];
      for (const m of clean.matchAll(/z-index\s*:\s*([^;]+);/gi)) {
        const val = m[1].trim();
        if (!/^(?:0|1|auto|var\(--mio-z-[a-z-]+\))$/.test(val)) {
          magicZ.push(`${name}: z-index: ${val}`);
        }
      }
      expect(magicZ, `${name} 存在魔法 z-index`).toEqual([]);
    }

    expect(lockCss).toContain("z-index: var(--mio-z-content);");
    expect(lockCss).toContain("z-index: var(--mio-z-modal);");

    // 语义引脚已从 tokens.css 内聚至 styleKitCssCompiler.ts 与 ResolvedStyleColors.flow，按包作用域编译与派发
    const fluidCompiledCss = buildStyleKitCssRule(resolveStylePack("mio_fluid"));
    for (const pin of [
      "--mio-select-surface-shadow",
      "--mio-btn-danger-solid-shadow",
      "--mio-lock-orb-blur",
      "--mio-lock-capsule-shadow",
      "--mio-lock-capsule-recessed-filter",
      "--mio-lock-capsule-recessed-transform",
      "--mio-lock-avatar-shadow",
      "--mio-lock-cta-shadow",
      "--mio-lock-cta-hover-shadow",
      "--mio-lock-modal-shadow",
      "--mio-swatch-deck-filter",
      "--mio-swatch-deck-card-shadow",
      "--mio-swatch-deck-pill-shadow",
      "--mio-swatch-deck-pill-front-shadow",
      "--mio-swatch-deck-dot-shadow",
      "--mio-swatch-deck-wordmark-shadow",
      "--mio-swatch-deck-wordmark-active-shadow",
    ]) {
      expect(fluidCompiledCss, `buildStyleKitCssRule(mio_fluid) 缺少语义引脚 ${pin}`).toContain(
        `${pin}:`,
      );
      expect(tokensCss, `tokens.css 不得保留静态风格引脚 ${pin}`).not.toContain(`${pin}:`);
    }
    const claudeLight = getColorCatalogFacade().resolveBaseColorInput(
      "claude",
      false,
      null,
      "tonal_spot",
      "standard",
    );
    applyResolvedStylePackToDocument(resolveStylePack("mio_fluid"), claudeLight, {});
    expect(
      document.documentElement.style.getPropertyValue("--mio-flow-pin-glow"),
    ).toMatch(/^#[0-9A-Fa-f]{6}$/);
    expect(tokensCss, "tokens.css 不得残留零消费死变量 --mio-shadow-accent-btn").not.toContain(
      "--mio-shadow-accent-btn",
    );

    const cleanSwatchCss = swatchCss.replace(/\/\*[\s\S]*?\*\//g, "");
    expect(cleanSwatchCss).toContain("filter: var(--mio-swatch-deck-filter);");
    expect(cleanSwatchCss).toContain("box-shadow: var(--mio-swatch-deck-card-shadow);");
    expect(cleanSwatchCss).toContain("box-shadow: var(--mio-swatch-deck-pill-shadow);");
    expect(cleanSwatchCss).toContain("box-shadow: var(--mio-swatch-deck-pill-front-shadow);");
    expect(cleanSwatchCss).toContain("box-shadow: var(--mio-swatch-deck-dot-shadow);");
    expect(cleanSwatchCss).toContain("text-shadow: var(--mio-swatch-deck-wordmark-shadow);");
    expect(cleanSwatchCss).toContain("text-shadow: var(--mio-swatch-deck-wordmark-active-shadow);");
    const hardcodedSwatchShadows = Array.from(
      cleanSwatchCss.matchAll(/(?:box|text)-shadow\s*:\s*([^;]+);/gi),
      (m) => m[1].trim(),
    ).filter((v) => !/^var\(--mio-swatch-deck-[a-z-]+\)$/.test(v));
    expect(hardcodedSwatchShadows, "swatchDeck.css 不得残留硬编码阴影").toEqual([]);

    const selectSurfaceBlock = controlsCss.match(/\.mio-select-surface\s*\{[^}]*\}/)?.[0] ?? "";
    expect(selectSurfaceBlock).toContain("var(--mio-select-surface-shadow)");
    expect(selectSurfaceBlock).not.toContain("rgba(");

    const selectInlineFocusBlock =
      controlsCss.match(/\.mio-select-inline:focus-visible\s*\{[^}]*\}/)?.[0] ?? "";
    expect(selectInlineFocusBlock).toContain("box-shadow: var(--mio-field-focus-shadow);");

    const dangerSolidBlock = socketsCss.match(/\.mio-btn-danger-solid\s*\{[^}]*\}/)?.[0] ?? "";
    expect(dangerSolidBlock).toContain("var(--mio-btn-danger-solid-shadow)");
    expect(dangerSolidBlock).not.toContain("rgba(");

    const cleanLockCss = lockCss.replace(/\/\*[\s\S]*?\*\//g, "");
    expect(cleanLockCss).toContain("blur(var(--mio-lock-orb-blur))");
    expect(cleanLockCss).toContain("box-shadow: var(--mio-lock-capsule-shadow);");
    expect(cleanLockCss).toContain("filter: var(--mio-lock-capsule-recessed-filter);");
    expect(cleanLockCss).toContain("transform: var(--mio-lock-capsule-recessed-transform);");
    expect(cleanLockCss).toContain("box-shadow: var(--mio-lock-avatar-shadow);");
    expect(cleanLockCss).toContain("box-shadow: var(--mio-lock-cta-shadow);");
    expect(cleanLockCss).toContain("box-shadow: var(--mio-lock-cta-hover-shadow);");
    expect(cleanLockCss).toContain("box-shadow: var(--mio-lock-modal-shadow);");
    expect(cleanLockCss).not.toContain("rgba(");
    expect(cleanLockCss).not.toContain("blur(5px)");
    expect(cleanLockCss).not.toContain("72px");

    // 缩放反馈严格门控于 :root[data-press-feedback="scale"]:not([data-motion-mode="instant"])
    const scaleGate = ':root[data-press-feedback="scale"]:not([data-motion-mode="instant"])';
    expect(controlsCss).toMatch(
      /:root\[data-press-feedback="scale"\]:not\(\[data-motion-mode="instant"\]\)\s+\.mio-option-row:active:not\(:disabled\)/,
    );
    expect(controlsCss).not.toMatch(/^\s*\.mio-option-row:active:not\(:disabled\)\s*\{/m);

    expect(socketsCss).toMatch(
      /:root\[data-press-feedback="scale"\]:not\(\[data-motion-mode="instant"\]\)\s+\.mio-slider:active:not\(:disabled\)::-webkit-slider-thumb/,
    );
    expect(socketsCss).not.toMatch(/^\s*\.mio-slider:active:not\(:disabled\)::-webkit-slider-thumb\s*\{/m);

    expect(swatchCss).toContain(scaleGate);
    expect(swatchCss).toMatch(
      /:root\[data-press-feedback="scale"\]:not\(\[data-motion-mode="instant"\]\)\s+\.mio-swatch-card:active:not\(:disabled\)/,
    );
    expect(swatchCss).toMatch(
      /:root\[data-press-feedback="scale"\]:not\(\[data-motion-mode="instant"\]\)\s+\.mio-ink-card:active:not\(:disabled\)/,
    );
    expect(swatchCss).toMatch(
      /:root\[data-press-feedback="scale"\]:not\(\[data-motion-mode="instant"\]\)\s+\.mio-swatch-card:hover\s+\.mio-swatch-pill/,
    );
    expect(swatchCss).toMatch(
      /:root\[data-press-feedback="scale"\]:not\(\[data-motion-mode="instant"\]\)\s+\.mio-ink-card:hover\s+\.mio-ink-pill/,
    );
    expect(swatchCss).not.toMatch(/^\s*\.mio-swatch-card:active:not\(:disabled\)\s*\{\s*transform:\s*scale\(/m);
    expect(swatchCss).not.toMatch(/^\s*\.mio-ink-card:active:not\(:disabled\)\s*\{\s*transform:\s*scale\(/m);
    expect(swatchCss).not.toMatch(/^\s*\.mio-swatch-card:hover \.mio-swatch-pill\s*\{\s*transform:\s*translateY\(/m);
    expect(swatchCss).not.toMatch(/^\s*\.mio-ink-card:hover \.mio-ink-pill\s*\{\s*transform:\s*translateY\(/m);
  });
});
