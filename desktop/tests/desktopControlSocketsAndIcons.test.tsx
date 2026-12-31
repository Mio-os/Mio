import fs from "node:fs";
import path from "node:path";
import { Profiler, createRef, memo, useRef, type ComponentType } from "react";
import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  applyResolvedStylePackToDocument,
  AppIcons,
  Badge,
  Button,
  CardGroup,
  ChoiceChip,
  EmptyState,
  EntityCard,
  getActiveAppliedStylePack,
  getColorCatalogFacade,
  IconButton,
  ListRow,
  ModalDialog,
  Popover,
  registerStylePack,
  resolveStylePack,
  SegmentedPill,
  SettingsSubTabs,
  showToast,
  StatusBanner,
  StylePackProvider,
  TactileSwitch,
  TextArea,
  TextInput,
  ToastHost,
  unregisterStylePack,
  type AppIconName,
  type ButtonProps,
  type CardGroupProps,
  type ChoiceChipProps,
  type ListRowProps,
  type SegmentedOption,
  type StylePack,
} from "@/designsystem";

const SRC_ROOT = path.resolve(__dirname, "../src");
const DS_DIR = path.join(SRC_ROOT, "designsystem");
const CORE_STYLES_DIR = path.join(DS_DIR, "core/styles");
const PACKS_DIR = path.join(DS_DIR, "packs");
const COMP_DIR = path.join(DS_DIR, "components");

const ORIGINAL_MATCH_MEDIA = window.matchMedia;

function mockMatchMedia(reducedMotion = false) {
  Object.defineProperty(window, "matchMedia", {
    configurable: true,
    writable: true,
    value: vi.fn((query: string) => ({
      matches: query.includes("prefers-reduced-motion") ? reducedMotion : false,
      media: query,
      onchange: null,
      addListener: vi.fn(),
      removeListener: vi.fn(),
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
      dispatchEvent: vi.fn(() => false),
    })),
  });
}

function extractLayerComponentsBlock(cssText: string): string {
  const marker = "@layer components";
  const start = cssText.indexOf(marker);
  if (start === -1) return "";
  const openBrace = cssText.indexOf("{", start);
  if (openBrace === -1) return "";
  let depth = 0;
  for (let i = openBrace; i < cssText.length; i++) {
    if (cssText[i] === "{") depth += 1;
    else if (cssText[i] === "}") {
      depth -= 1;
      if (depth === 0) return cssText.slice(openBrace + 1, i);
    }
  }
  return "";
}

function walkTsFiles(dir: string): string[] {
  const out: string[] = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) out.push(...walkTsFiles(full));
    else if (/\.(?:ts|tsx)$/.test(entry.name) && !entry.name.endsWith(".d.ts")) out.push(full);
  }
  return out;
}

function collectRuntimeValueImports(file: string, fileSet: ReadonlySet<string>): string[] {
  const code = fs.readFileSync(file, "utf8").replace(/\/\*[\s\S]*?\*\/|(?<![:\\])\/\/.*$/gm, "");
  const deps: string[] = [];
  const re = /(?:^|\n)\s*(?:import|export)\s+(?!type\b)([\s\S]*?)\s+from\s+["']([^"']+)["']/g;
  for (const m of code.matchAll(re)) {
    const clause = m[1].trim();
    const spec = m[2];
    if (!spec.startsWith(".")) continue;
    if (clause.startsWith("{")) {
      const inner = clause.slice(1, clause.lastIndexOf("}")).split(",").map((s) => s.trim()).filter(Boolean);
      if (inner.length > 0 && inner.every((s) => /^type\s+/.test(s))) continue;
    }
    const base = path.resolve(path.dirname(file), spec);
    for (const cand of [base, `${base}.ts`, `${base}.tsx`, path.join(base, "index.ts"), path.join(base, "index.tsx")]) {
      if (fileSet.has(cand)) {
        deps.push(cand);
        break;
      }
    }
  }
  return deps;
}

function activatePack(pack: StylePack) {
  const lightInput = getColorCatalogFacade().resolveBaseColorInput(
    "claude",
    false,
    null,
    "tonal_spot",
    "standard",
  );
  applyResolvedStylePackToDocument(pack, lightInput, null);
}

function makeCustomPack(overrides: Partial<StylePack> & { id: string }): StylePack {
  const base = resolveStylePack("mio_fluid");
  return {
    ...base,
    label: overrides.label ?? overrides.id,
    description: overrides.description ?? "D3 测试风格包",
    ...overrides,
  };
}

describe("Task D3 (T12): @layer components 根治正则、StylePack.controls、Neumorphism LED、Popover 动效与 AppIcons 106 键稳定代理", () => {
  const registeredIds: string[] = [];

  function registerTempPack(pack: StylePack) {
    registeredIds.push(pack.id);
    registerStylePack(pack);
  }

  beforeEach(() => {
    document.documentElement.removeAttribute("style");
    for (const key of Object.keys(document.documentElement.dataset)) {
      delete document.documentElement.dataset[key];
    }
    activatePack(resolveStylePack("mio_fluid"));
  });

  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
    Object.defineProperty(window, "matchMedia", {
      configurable: true,
      writable: true,
      value: ORIGINAL_MATCH_MEDIA,
    });
    while (registeredIds.length > 0) unregisterStylePack(registeredIds.pop()!);
    activatePack(resolveStylePack("mio_fluid"));
  });

  describe("1. AppIcons 106 键模块级固定稳定引用代理（严禁动态 JS Proxy）", () => {
    it("保留全部 106 键且模块级引用恒等，切包热替换覆写图标并保持未覆写图标零误重渲染，热注销自动回退", () => {
      const keys = Object.keys(AppIcons) as AppIconName[];
      expect(keys).toHaveLength(106);

      const initialRefs = new Map<AppIconName, unknown>();
      for (const k of keys) {
        const refA = AppIcons[k];
        const refB = AppIcons[k];
        expect(refA).toBe(refB);
        initialRefs.set(k, refA);
      }

      const sendRef = AppIcons.Send;
      const settingsRef = AppIcons.Settings;

      let settingsRenders = 0;
      let memoWrapperRenders = 0;

      const MemoSendHost = memo(function MemoSendHost({
        Icon,
      }: {
        Icon: ComponentType<{ className?: string }>;
      }) {
        memoWrapperRenders += 1;
        return (
          <div data-testid="memo-send-host">
            <Icon className="h-4 w-4" />
          </div>
        );
      });

      const CustomSendIcon = ({ className }: { className?: string }) => (
        <svg data-testid="custom-send-svg" data-custom-send="true" className={className} />
      );
      const ProviderSendIcon = ({ className }: { className?: string }) => (
        <svg data-testid="provider-send-svg" data-provider-send="true" className={className} />
      );

      const baseFluidIcons = resolveStylePack("mio_fluid").iconPack ?? {};
      const iconOverridePack = makeCustomPack({
        id: "custom_icon_pack_d3",
        iconPack: {
          ...baseFluidIcons,
          Send: CustomSendIcon,
        },
      });
      const providerPack = makeCustomPack({
        id: "custom_provider_icon_pack_d3",
        iconPack: {
          ...baseFluidIcons,
          Send: ProviderSendIcon,
        },
      });
      registerTempPack(iconOverridePack);

      const view = render(
        <div>
          <span data-testid="direct-send">
            <AppIcons.Send className="h-5 w-5" />
          </span>
          <MemoSendHost Icon={sendRef} />
          <Profiler
            id="unoverridden-settings-icon"
            onRender={() => {
              settingsRenders += 1;
            }}
          >
            <span data-testid="direct-settings">
              <AppIcons.Settings className="h-4 w-4" />
            </span>
          </Profiler>
          <StylePackProvider pack={providerPack}>
            <span data-testid="isolated-provider-send">
              <AppIcons.Send className="h-3.5 w-3.5" />
            </span>
          </StylePackProvider>
        </div>,
      );

      expect(screen.queryByTestId("custom-send-svg")).toBeNull();
      expect(screen.getByTestId("provider-send-svg")).toBeTruthy();
      expect(screen.getByTestId("direct-settings").querySelector("svg")).not.toBeNull();

      const settingsBeforeSwitch = settingsRenders;
      const memoBeforeSwitch = memoWrapperRenders;

      act(() => {
        activatePack(iconOverridePack);
      });

      // 切包前后全部 106 键引用严格恒等
      expect(AppIcons.Send).toBe(sendRef);
      expect(AppIcons.Settings).toBe(settingsRef);
      for (const k of keys) {
        expect(AppIcons[k]).toBe(initialRefs.get(k));
      }

      // 直接调用与模块级表保存的 sendRef 均热切为自定义图标，且外层 React.memo 不重渲染
      const customSvgs = screen.getAllByTestId("custom-send-svg");
      expect(customSvgs).toHaveLength(2);
      expect(customSvgs[0].getAttribute("class")).toContain("h-5");
      expect(customSvgs[1].getAttribute("class")).toContain("h-4");
      expect(memoWrapperRenders - memoBeforeSwitch).toBe(0);

      // 未覆写的 Settings 图标透明回退默认且窄订阅零重渲染
      expect(screen.getByTestId("direct-settings").querySelector("svg")).not.toBeNull();
      expect(settingsRenders - settingsBeforeSwitch).toBe(0);

      // StylePackProvider 隔离子树不受全局文档切包影响
      expect(screen.getByTestId("isolated-provider-send").querySelector("[data-provider-send='true']")).not.toBeNull();

      // 热注销自定义包后自动回退默认图标
      act(() => {
        unregisterStylePack(iconOverridePack.id);
      });
      expect(screen.queryByTestId("custom-send-svg")).toBeNull();
      expect(screen.getByTestId("direct-send").querySelector("svg")).not.toBeNull();

      view.unmount();
    });
  });

  describe("2. 5 基础组件零正则剥离 + @layer components 级联 + @theme inline 边框宽令牌", () => {
    it("5 基础组件源码彻底清除全部 HAS_*_CLS_RE 正则，外部 Tailwind 类原样保留且不与默认工具类冲突", () => {
      const fiveComponents = [
        "buttonBase.tsx",
        "Button.tsx",
        "IconButton.tsx",
        "Badge.tsx",
        "FormControls.tsx",
        "EmptyState.tsx",
      ] as const;

      for (const file of fiveComponents) {
        const src = fs.readFileSync(path.join(COMP_DIR, file), "utf8");
        expect(src, `${file} 仍残留 HAS_*_CLS_RE 类名正则`).not.toMatch(/\bHAS_[A-Z0-9_]+_CLS_RE\b/);
        expect(src, `${file} 仍残留针对 className 的正则检测`).not.toMatch(/\.test\s*\(\s*className\s*\)/);
      }

      const controlsCss = fs.readFileSync(path.join(CORE_STYLES_DIR, "controls.css"), "utf8");
      const indexCss = fs.readFileSync(path.join(CORE_STYLES_DIR, "index.css"), "utf8");
      const layerComponentsBody = extractLayerComponentsBlock(controlsCss);
      expect(layerComponentsBody.length).toBeGreaterThan(0);

      for (const cls of [
        ".mio-btn",
        ".mio-btn-md",
        ".mio-icon-btn",
        ".mio-icon-btn-md",
        ".mio-badge",
        ".mio-badge-sm",
        ".mio-field",
        ".mio-textarea",
        ".mio-empty-compact",
      ]) {
        expect(layerComponentsBody, `controls.css @layer components 块内缺少 ${cls}`).toContain(cls);
      }

      expect(indexCss).toContain("--border-width-mio-hairline: var(--mio-border-hairline);");
      expect(indexCss).toContain("--border-width-mio-strong: var(--mio-border-strong);");
      expect(indexCss).not.toContain("./packs/neumorphism/neumorphism.css");
      expect(indexCss).not.toContain("./packs/liquid_glass/liquidGlass.css");
      const mainTsx = fs.readFileSync(path.join(SRC_ROOT, "main.tsx"), "utf8");
      expect(mainTsx.indexOf('"@/designsystem/core/styles/index.css"')).toBeGreaterThan(-1);
      expect(mainTsx.indexOf('"@/designsystem/core/styles/index.css"')).toBeLessThan(
        mainTsx.indexOf('from "@/designsystem"'),
      );

      // 渲染 5 基础组件并传入外部 Tailwind 覆写类：外部类原样保留，默认几何走 @layer components 而非竞态工具类
      const view = render(
        <div>
          <Button className="rounded-mio-pill h-10 px-1 justify-between gap-1 text-mio-xs">
            自定义按钮
          </Button>
          <IconButton label="自定义圆钮" className="h-10 w-10 rounded-full">
            x
          </IconButton>
          <Badge tone="neutral" size="sm" className="px-1 py-1 text-mio-sm text-[var(--mio-text)]">
            自定义徽标
          </Badge>
          <TextInput aria-label="自定义输入" className="h-10 px-1 py-1 text-mio-xs" />
          <TextArea aria-label="自定义文本域" className="px-1 resize-none" />
          <EmptyState label="自定义空态" className="min-h-0 px-1 text-mio-xs" />
        </div>,
      );

      const btn = screen.getByRole("button", { name: "自定义按钮" });
      expect(btn.className).toContain("mio-btn");
      expect(btn.className).toContain("rounded-mio-pill");
      expect(btn.className).toContain("h-10");
      expect(btn.className).toContain("px-1");
      expect(btn.className).not.toContain("rounded-mio-sm");
      expect(btn.className).not.toContain("h-8");
      expect(btn.className).not.toContain("px-3.5");

      const iconBtn = screen.getByRole("button", { name: "自定义圆钮" });
      expect(iconBtn.className).toContain("mio-icon-btn");
      expect(iconBtn.className).toContain("h-10");
      expect(iconBtn.className).toContain("w-10");
      expect(iconBtn.className).toContain("rounded-full");
      expect(iconBtn.className).not.toContain("h-mio-control-");
      expect(iconBtn.className).not.toContain("w-mio-control-");
      expect(iconBtn.className).not.toContain("rounded-mio-sm");

      const badge = screen.getByText("自定义徽标");
      expect(badge.className).toContain("mio-badge");
      expect(badge.className).toContain("px-1");
      expect(badge.className).toContain("text-mio-sm");
      expect(badge.className).not.toContain("px-2.5");
      expect(badge.className).not.toContain("text-mio-xs");

      const input = screen.getByLabelText("自定义输入");
      expect(input.className).toContain("mio-field");
      expect(input.className).toContain("h-10");
      expect(input.className).toContain("px-1");
      expect(input.className).not.toContain("px-3");
      expect(input.className).not.toContain("py-mio-sm");

      const textarea = screen.getByLabelText("自定义文本域");
      expect(textarea.className).toContain("mio-textarea");
      expect(textarea.className).toContain("resize-none");
      expect(textarea.className).not.toContain("resize-y");

      const empty = screen.getByText("自定义空态");
      expect(empty.className).toContain("mio-empty-compact");
      expect(empty.className).toContain("min-h-0");
      expect(empty.className).toContain("text-mio-xs");
      expect(empty.className).not.toContain("min-h-mio-touch");
      expect(empty.className).not.toContain("text-mio-base");

      view.unmount();
    });
  });

  describe("3. StylePack.controls 覆盖表、NeumorphismControls 5px LED 与关闭按钮统一 IconButton", () => {
    it("自定义 StylePack.controls 完整委派 11 类控件并透传 ref/事件/无障碍属性，FormControls 与 ToastHost 关闭钮走 IconButton", () => {
      const btnRef = createRef<HTMLButtonElement>();
      const onBtnClick = vi.fn();
      const onIconBtnClick = vi.fn();
      const onDismissBanner = vi.fn();
      const onRowClick = vi.fn();
      const onModalClose = vi.fn();
      const onSegChange = vi.fn();
      const onTabChange = vi.fn();

      const baseFluidControls = resolveStylePack("mio_fluid").controls;
      const customPack = makeCustomPack({
        id: "custom_controls_pack_d3",
        controls: {
          ...baseFluidControls,
          Button: ({ children, className, ref, ...rest }: ButtonProps) => (
            <button ref={ref} data-custom-control="Button" className={className} {...rest}>{children}</button>
          ),
          IconButton: ({ label, children, onClick, className, ...rest }) => (
            <button type="button" aria-label={label} title={label} data-custom-control="IconButton" onClick={onClick} className={className} {...rest}>{children}</button>
          ),
          Badge: ({ children, ...rest }) => <span data-custom-control="Badge" {...rest}>{children}</span>,
          TactileSwitch: ({ checked, onChange, label }) => (
            <button type="button" role="switch" aria-checked={checked} aria-label={label} data-custom-control="TactileSwitch" onClick={() => onChange(!checked)} />
          ),
          ChoiceChip: ({ selected, onClick, children }: ChoiceChipProps) => (
            <button type="button" aria-pressed={selected} data-custom-control="ChoiceChip" onClick={onClick}>{children}</button>
          ),
          SegmentedPill: ({ value, options, onChange }) => (
            <div role="tablist" data-custom-control="SegmentedPill">
              {options.map((o) => (
                <button key={o.value} type="button" role="tab" aria-selected={o.value === value} onClick={() => onChange(o.value)}>{o.label}</button>
              ))}
            </div>
          ),
          CardGroup: ({ title, children }: CardGroupProps) => <section data-custom-control="CardGroup">{title}{children}</section>,
          EntityCard: ({ children, ...rest }) => <div data-custom-control="EntityCard" {...rest}>{children}</div>,
          ListRow: ({ title, onClick }: ListRowProps) => <button type="button" data-custom-control="ListRow" onClick={onClick}>{title}</button>,
          ModalDialog: ({ open, onClose, children }) =>
            open ? <div role="dialog" data-custom-control="ModalDialog" onClick={onClose}>{children}</div> : null,
          SettingsSubTabs: ({ value, options, onChange }) => (
            <div role="tablist" data-custom-control="SettingsSubTabs">
              {options.map((o) => (
                <button key={o.value} type="button" role="tab" aria-selected={o.value === value} onClick={() => onChange(o.value)}>{o.label}</button>
              ))}
            </div>
          ),
        },
      });
      registerTempPack(customPack);

      const segOptions: readonly SegmentedOption<"a" | "b">[] = [
        { value: "a", label: "甲" },
        { value: "b", label: "乙" },
      ];

      act(() => activatePack(customPack));

      const view = render(
        <div>
          <Button ref={btnRef} variant="primary" onClick={onBtnClick}>主操作</Button>
          <IconButton label="直接图标钮" onClick={onIconBtnClick}>i</IconButton>
          <Badge>标签</Badge>
          <TactileSwitch checked={true} onChange={() => {}} label="自定义开关" />
          <ChoiceChip selected={true}>芯片</ChoiceChip>
          <SegmentedPill value="a" options={segOptions} onChange={onSegChange} />
          <CardGroup title="卡片组"><EntityCard>实体卡</EntityCard></CardGroup>
          <ListRow title="列表行" onClick={onRowClick} />
          <ModalDialog open={true} onClose={onModalClose}>弹窗内容</ModalDialog>
          <SettingsSubTabs value="a" options={segOptions} onChange={onTabChange} />
          <StatusBanner notice="可关闭横幅" onDismiss={onDismissBanner} />
          <ToastHost />
        </div>,
      );

      act(() => showToast("可关闭吐司", "info", 60_000));
      expect(document.body.querySelector('[aria-live="polite"]')).not.toBeNull();

      const customBtn = screen.getByRole("button", { name: "主操作" });
      expect(customBtn.getAttribute("data-custom-control")).toBe("Button");
      expect(btnRef.current).toBe(customBtn);
      fireEvent.click(customBtn);
      expect(onBtnClick).toHaveBeenCalledTimes(1);

      expect(screen.getByText("标签").getAttribute("data-custom-control")).toBe("Badge");
      expect(screen.getByRole("switch", { name: "自定义开关" }).getAttribute("data-custom-control")).toBe(
        "TactileSwitch",
      );
      expect(screen.getByRole("button", { name: "芯片" }).getAttribute("data-custom-control")).toBe(
        "ChoiceChip",
      );
      expect(view.container.querySelector('[data-custom-control="SegmentedPill"]')).not.toBeNull();
      expect(view.container.querySelector('[data-custom-control="CardGroup"]')).not.toBeNull();
      expect(view.container.querySelector('[data-custom-control="EntityCard"]')).not.toBeNull();
      expect(view.container.querySelector('[data-custom-control="SettingsSubTabs"]')).not.toBeNull();

      const row = screen.getByRole("button", { name: "列表行" });
      expect(row.getAttribute("data-custom-control")).toBe("ListRow");
      fireEvent.click(row);
      expect(onRowClick).toHaveBeenCalledTimes(1);

      const modal = screen.getByRole("dialog");
      expect(modal.getAttribute("data-custom-control")).toBe("ModalDialog");
      fireEvent.click(modal);
      expect(onModalClose).toHaveBeenCalledTimes(1);

      const directIconBtn = screen.getByRole("button", { name: "直接图标钮" });
      expect(directIconBtn.getAttribute("data-custom-control")).toBe("IconButton");
      fireEvent.click(directIconBtn);
      expect(onIconBtnClick).toHaveBeenCalledTimes(1);

      // StatusBanner 与 ToastHost 关闭按钮均走所属风格包原生 IconButton 控件并触发关闭回调
      const bannerClose = screen.getByRole("button", { name: "关闭提示" });
      expect(bannerClose.className).toContain("mio-icon-btn");
      fireEvent.click(bannerClose);
      expect(onDismissBanner).toHaveBeenCalledTimes(1);

      const toastClose = screen.getByRole("button", { name: "关闭通知" });
      expect(toastClose.className).toContain("mio-icon-btn");
      fireEvent.click(toastClose);
      expect(screen.queryByText("可关闭吐司")).toBeNull();

      view.unmount();
    });

    it("mio_neumorphism 由 NeumorphismControls 渲染 5px LED，全局 controlSockets.css 彻底清除 LED 伪元素", () => {
      const socketsCss = fs.readFileSync(path.join(CORE_STYLES_DIR, "controlSockets.css"), "utf8");
      const neuCtrlSrc = fs.readFileSync(
        path.join(PACKS_DIR, "neumorphism/NeumorphismControls.tsx"),
        "utf8",
      );
      expect(neuCtrlSrc).not.toContain("rounded-full");
      expect(neuCtrlSrc).not.toContain("duration-150");
      expect(socketsCss).not.toContain(".mio-btn-primary::before");
      expect(socketsCss).not.toContain(".mio-tactile-switch-thumb::after");
      expect(socketsCss).not.toContain('.mio-segmented-tab[aria-selected="true"]::before');
      expect(socketsCss).not.toContain("--mio-btn-primary-dot-display");
      expect(socketsCss).not.toContain("--mio-switch-dot-display");
      expect(socketsCss).not.toContain("--mio-seg-dot-display");

      const segOptions: readonly SegmentedOption<"x" | "y">[] = [
        { value: "x", label: "选项一" },
        { value: "y", label: "选项二" },
      ];

      // mio_fluid 下不渲染任何新拟态 LED 指示灯
      const view = render(
        <div>
          <Button variant="primary">确认</Button>
          <Button variant="secondary">取消</Button>
          <TactileSwitch checked={true} onChange={() => {}} label="开关开" />
          <TactileSwitch checked={false} onChange={() => {}} label="开关关" />
          <SegmentedPill value="x" options={segOptions} onChange={() => {}} />
        </div>,
      );

      expect(view.container.querySelectorAll("[data-neu-led]")).toHaveLength(0);

      // 切换至 mio_neumorphism 后：主按钮、开关、激活分段项均渲染 5px LED 指示器
      act(() => activatePack(resolveStylePack("mio_neumorphism")));

      const primaryBtn = screen.getByRole("button", { name: "确认" });
      const secondaryBtn = screen.getByRole("button", { name: "取消" });
      const btnLed = primaryBtn.querySelector('[data-neu-led="button"]');
      expect(btnLed).not.toBeNull();
      expect(btnLed?.getAttribute("aria-hidden")).toBe("true");
      expect(secondaryBtn.querySelector('[data-neu-led="button"]')).toBeNull();

      const swOn = screen.getByRole("switch", { name: "开关开" });
      const swOff = screen.getByRole("switch", { name: "开关关" });
      expect(swOn.querySelector('[data-neu-led="switch"]')?.getAttribute("data-neu-led-lit")).toBe(
        "true",
      );
      expect(swOff.querySelector('[data-neu-led="switch"]')?.getAttribute("data-neu-led-lit")).toBe(
        "false",
      );

      const tabX = screen.getByRole("tab", { name: "选项一" });
      const tabY = screen.getByRole("tab", { name: "选项二" });
      expect(tabX.querySelector('[data-neu-led="segmented"]')).not.toBeNull();
      expect(tabY.querySelector('[data-neu-led="segmented"]')).toBeNull();

      view.unmount();
    });

    it("designsystem 运行时值导入图为严格 0 环 DAG，且 theme/packs/** 零值导入派发壳组件", () => {
      const files = walkTsFiles(DS_DIR);
      const fileSet = new Set(files);
      const graph = new Map(files.map((f) => [f, collectRuntimeValueImports(f, fileSet)]));
      const color = new Map<string, number>();
      const cycles: string[] = [];

      const dfs = (u: string, stack: string[]) => {
        color.set(u, 1);
        stack.push(u);
        for (const v of graph.get(u) ?? []) {
          if (color.get(v) === 1) {
            cycles.push(
              stack
                .slice(stack.indexOf(v))
                .concat(v)
                .map((p) => path.relative(DS_DIR, p).replace(/\\/g, "/"))
                .join(" -> "),
            );
          } else if (!color.get(v)) {
            dfs(v, stack);
          }
        }
        stack.pop();
        color.set(u, 2);
      };
      for (const f of files) if (!color.get(f)) dfs(f, []);
      expect(cycles, `designsystem 存在运行时值导入环: ${cycles.join("; ")}`).toEqual([]);

      const dispatchShells = new Set(
        [
          "Button", "IconButton", "Badge", "TactileSwitch", "ChoiceChip",
          "SegmentedPill", "CardGroup", "EntityCard", "ListRow", "ModalDialog",
          "SettingsSubTabs", "FormControls", "InteractiveSurfaceCard", "Select",
          "Popover", "ConfirmDialog", "OptionRow", "FormComposites", "ToastHost",
          "DetailPanelHeader", "EntityIcon", "ShimmerBox",
        ].map((name) => path.join(COMP_DIR, `${name}.tsx`)),
      );
      const packFiles = walkTsFiles(PACKS_DIR);
      const shellImports: string[] = [];
      for (const pf of packFiles) {
        for (const dep of graph.get(pf) ?? []) {
          if (dispatchShells.has(dep)) {
            shellImports.push(
              `${path.relative(DS_DIR, pf).replace(/\\/g, "/")} -> ${path.relative(DS_DIR, dep).replace(/\\/g, "/")}`,
            );
          }
        }
      }
      expect(shellImports, `packs/ 严禁运行时值导入派发壳组件: ${shellImports.join(", ")}`).toEqual([]);
    });
  });

  describe("4. Popover 三态动效协议（morph_spring / fade / instant）与 5 态 pressFeedback CSS 接线", () => {
    it("controls.css 完整接线 5 态 data-press-feedback，且 base.css instant 模式不屏蔽 hard_offset / invert_flash", () => {
      const controlsCss = fs.readFileSync(path.join(CORE_STYLES_DIR, "controls.css"), "utf8");
      const baseCss = fs.readFileSync(path.join(CORE_STYLES_DIR, "base.css"), "utf8");
      const layerBody = extractLayerComponentsBlock(controlsCss);
      for (const rule of [
        ':root[data-press-feedback="scale"] .mio-tactile:active:not(:disabled)',
        ':root[data-press-feedback="flip_inset"] .mio-tactile:active:not(:disabled)',
        ':root[data-press-feedback="hard_offset"] .mio-tactile:active:not(:disabled)',
        ':root[data-press-feedback="invert_flash"] .mio-tactile:active:not(:disabled)',
        ':root[data-press-feedback="none"] .mio-tactile:active:not(:disabled)',
      ]) {
        expect(layerBody, `controls.css @layer components 缺少 ${rule}`).toContain(rule);
      }
      expect(layerBody).toContain("--mio-slot-control-inset-shadow");
      expect(layerBody).toContain("translate(var(--mio-press-offset-x), var(--mio-press-offset-y))");
      expect(layerBody).toContain("filter: invert(1);");
      expect(layerBody).toContain(':root[data-press-feedback] .mio-tactile.mio-pressable:active:not(:disabled)');
      expect(layerBody).toContain(':root[data-press-feedback] .mio-tactile[data-press-feedback="none"]:active:not(:disabled)');
      // instant 动效模式仅禁用默认缩放动画，不屏蔽 hard_offset 位移与 invert_flash 反色
      expect(baseCss).toContain(':root[data-motion-mode="instant"]:not([data-press-feedback="hard_offset"])');
      expect(baseCss).not.toMatch(/:root\[data-motion-mode="instant"\]\s+\.mio-tactile:active:not\(:disabled\)\s*\{/);
    });

    it("morph_spring 启动 rAF 弹簧变形，fade 零 rAF 仅淡入淡出，instant 零延迟直达并保留关闭语义", () => {
      mockMatchMedia(false);
      const rafSpy = vi.spyOn(window, "requestAnimationFrame").mockImplementation(() => 42);
      vi.spyOn(window, "cancelAnimationFrame").mockImplementation(() => {});
      const owDesc = Object.getOwnPropertyDescriptor(HTMLElement.prototype, "offsetWidth");
      const ohDesc = Object.getOwnPropertyDescriptor(HTMLElement.prototype, "offsetHeight");
      Object.defineProperty(HTMLElement.prototype, "offsetWidth", { configurable: true, get: () => 220 });
      Object.defineProperty(HTMLElement.prototype, "offsetHeight", { configurable: true, get: () => 140 });

      const instantPack = makeCustomPack({
        id: "custom_instant_motion_d3",
        tokens: {
          ...resolveStylePack("mio_fluid").tokens,
          motion: { ...resolveStylePack("mio_fluid").tokens.motion, paradigm: "instant", popoverTransition: "instant" },
        },
      });
      registerTempPack(instantPack);

      function PopoverHarness({ open, onClose }: { open: boolean; onClose: () => void }) {
        const anchorRef = useRef<HTMLButtonElement>(null);
        return (
          <div>
            <button
              type="button"
              ref={(el) => {
                anchorRef.current = el;
                if (!el) return;
                el.getBoundingClientRect = () => ({
                  left: 400, top: 80, right: 436, bottom: 116, width: 36, height: 36, x: 400, y: 80, toJSON: () => ({}),
                });
              }}
            >
              触发锚点
            </button>
            <Popover open={open} onClose={onClose} anchorRef={anchorRef} align="right" side="bottom">
              <div>浮层内容</div>
            </Popover>
          </div>
        );
      }

      try {
        // 1) morph_spring（mio_liquid_glass）：进入 rAF 临界阻尼弹簧变形，首帧从锚点 36px 起步且 opacity=0
        act(() => activatePack(resolveStylePack("mio_liquid_glass")));
        const morphView = render(<PopoverHarness open={false} onClose={vi.fn()} />);
        rafSpy.mockClear();
        morphView.rerender(<PopoverHarness open={true} onClose={vi.fn()} />);
        expect(rafSpy).toHaveBeenCalled();
        const morphShell = document.body.querySelector(".mio-slot-dialog-surface") as HTMLElement;
        expect(morphShell.dataset.popoverTransition).toBe("morph_spring");
        expect(morphShell.style.opacity).toBe("0");
        expect(morphShell.style.width).toBe("36px");
        morphView.unmount();

        // 2) fade（mio_fluid & mio_neumorphism）：零 rAF、无圆形锚点缩放变形，走 opacity + translateY CSS 过渡
        for (const fadeId of ["mio_fluid", "mio_neumorphism"] as const) {
          act(() => activatePack(resolveStylePack(fadeId)));
          const fadeView = render(<PopoverHarness open={false} onClose={vi.fn()} />);
          rafSpy.mockClear();
          fadeView.rerender(<PopoverHarness open={true} onClose={vi.fn()} />);
          expect(rafSpy).not.toHaveBeenCalled();
          const fadeShell = document.body.querySelector(".mio-slot-dialog-surface") as HTMLElement;
          expect(fadeShell.dataset.popoverTransition).toBe("fade");
          expect(fadeShell.style.width).toBe("220px");
          expect(fadeShell.style.height).toBe("140px");
          expect(fadeShell.style.opacity).toBe("1");
          expect(fadeShell.style.transition).toContain("var(--mio-motion-fast)");
          expect(fadeShell.style.transition).toContain("var(--mio-ease-out)");
          expect(fadeShell.style.transform).toMatch(/^translate3d\(0(?:px)?,\s*0(?:px)?,\s*0(?:px)?\)$/);
          expect((fadeShell.firstElementChild as HTMLElement).style.transform).toContain("scale(1)");
          // 收起启动淡出并在 transitionend 后卸载（全程零 rAF）
          fadeView.rerender(<PopoverHarness open={false} onClose={vi.fn()} />);
          expect(rafSpy).not.toHaveBeenCalled();
          expect(fadeShell.style.opacity).toBe("0");
          fireEvent(fadeShell, Object.assign(new Event("transitionend"), { propertyName: "opacity" }));
          expect(document.body.querySelector(".mio-slot-dialog-surface")).toBeNull();
          fadeView.unmount();
        }

        // 3) instant：零 rAF、无过渡直达终态，Escape/外点击关闭及收起同步卸载完好
        act(() => activatePack(instantPack));
        const onCloseInstant = vi.fn();
        const instantView = render(<PopoverHarness open={false} onClose={onCloseInstant} />);
        rafSpy.mockClear();
        instantView.rerender(<PopoverHarness open={true} onClose={onCloseInstant} />);
        expect(rafSpy).not.toHaveBeenCalled();
        const shell = document.body.querySelector(".mio-slot-dialog-surface") as HTMLElement;
        expect(shell.dataset.motionMode).toBe("instant");
        expect(shell.dataset.popoverTransition).toBe("instant");
        expect(shell.style.opacity).toBe("1");
        expect(shell.style.width).toBe("220px");
        expect(shell.style.height).toBe("140px");
        expect(shell.style.top).toBe(
          `${116 + getActiveAppliedStylePack().tokens.baselines.anchorGapPx}px`,
        );
        expect(shell.style.transition).toBe("none");
        fireEvent.keyDown(window, { key: "Escape" });
        expect(onCloseInstant).toHaveBeenCalledTimes(1);
        instantView.rerender(<PopoverHarness open={false} onClose={onCloseInstant} />);
        expect(document.body.querySelector(".mio-slot-dialog-surface")).toBeNull();
        const onCloseOutside = vi.fn();
        instantView.rerender(<PopoverHarness open={true} onClose={onCloseOutside} />);
        fireEvent.pointerDown(document.body);
        expect(onCloseOutside).toHaveBeenCalledTimes(1);
        instantView.unmount();

        // 4) 兼容 DOM 级 data-motion-mode="instant" 强制降级为 instant
        act(() => {
          activatePack(resolveStylePack("mio_liquid_glass"));
          document.documentElement.dataset.motionMode = "instant";
        });
        const domInstantView = render(<PopoverHarness open={false} onClose={vi.fn()} />);
        rafSpy.mockClear();
        domInstantView.rerender(<PopoverHarness open={true} onClose={vi.fn()} />);
        expect(rafSpy).not.toHaveBeenCalled();
        const domShell = document.body.querySelector(".mio-slot-dialog-surface") as HTMLElement;
        expect(domShell.dataset.popoverTransition).toBe("instant");
        expect(domShell.style.opacity).toBe("1");
        expect(domShell.style.width).toBe("220px");
        domInstantView.unmount();
      } finally {
        if (owDesc) Object.defineProperty(HTMLElement.prototype, "offsetWidth", owDesc);
        if (ohDesc) Object.defineProperty(HTMLElement.prototype, "offsetHeight", ohDesc);
      }
    });
  });
});
