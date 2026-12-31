import fs from "node:fs";
import path from "node:path";
import { createRef, useState } from "react";
import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  APP_ICON_KEYS, AppIcons, Badge, Button, ButtonLabel, CardGroup, Checkbox, ChoiceChip, ConfirmDialog,
  DetailPanelHeader, EntityCard, EntityIcon, FieldLabel, IconButton,
  InteractiveSurfaceCard, ListRow, MenuDivider, MenuSubHeader, ModalDialog, NumberField,
  OptionRow, OptionSectionHeader, Popover, SegmentedPill, Select, SettingRow, SettingsSubTabs,
  ShimmerBox, showToast, Slider, StatusBanner, StatusDot, STYLE_PACK_COMPOSITE_KEYS,
  STYLE_PACK_CONTROL_KEYS, StylePackProvider, SwitchRow, TactileSwitch, TextArea, TextInput,
  ToastHost, type AppIconKey, type LockscreenModel, type ShellFrameModel, type StylePack,
} from "@/designsystem";
import { devBrutalistPack } from "@/designsystem/packs/dev/brutalist";
import { devEinkPack } from "@/designsystem/packs/dev/eink";
import { fluidPack } from "@/designsystem/packs/fluid";
import { liquidGlassPack } from "@/designsystem/packs/liquid_glass";
import { m3ePack } from "@/designsystem/packs/m3e";
import { neumorphismPack } from "@/designsystem/packs/neumorphism";

const ALL_SIX_PACKS: readonly StylePack[] = [
  fluidPack, neumorphismPack, liquidGlassPack, m3ePack, devBrutalistPack, devEinkPack,
];

const FIVE_WAVE5_PACKS: readonly StylePack[] = [
  fluidPack, neumorphismPack, liquidGlassPack, devBrutalistPack, devEinkPack,
];

function makeShellModel(pack: StylePack, overrides: Partial<ShellFrameModel> = {}): ShellFrameModel {
  const icons = pack.iconPack!;
  return {
    activeNavId: "chat",
    title: pack.label,
    navItems: [
      { id: "chat", navLabel: "对话", title: "对话", iconKey: "Chat", icon: icons.Chat!, labelWidthPx: 40 },
      { id: "settings", navLabel: "设置", title: "设置", iconKey: "Settings", icon: icons.Settings!, labelWidthPx: 40, showStatusDot: true },
    ],
    onSelectNav: vi.fn(),
    chromeMeta: pack.chromeMeta,
    fluid: {
      width: 1280, viewportWidth: 1280, isMobile: false, fluidT: 1, labelT: 1, labelOpacity: 1,
      titleT: 1, titleOpacity: 1, curveWidth: 28, leftEarWidth: 220, rightEarWidth: 220,
      framePadX: 12, framePadTop: 8, navHeight: 36, navGap: 8, buttonSize: 28, iconSize: 18,
      sidebarAllowed: true,
    },
    isMobile: false, isTauri: false, hideBottomNav: false, bleedsLiveContent: pack.chromeMeta.bleedsLiveContent,
    background: {
      bgMode: "default", bgSolidColor: "#FFFFFF", bgGradientId: "warm", bgOpacity: 1,
      activeImageUrl: "", isDark: false, supportsWallpaper: pack.capabilities.includes("wallpaper"),
    },
    windowControls: {
      isTauri: false, showWindowControls: true, windowControlsSide: "right", maximized: false,
      icons: {
        lock: icons.Lock!, minimize: icons.Minus!,
        maximize: icons.WindowMaximize!, restore: icons.WindowRestore!, close: icons.Close!,
      },
      onLockSession: vi.fn(), onMinimize: vi.fn(), onToggleMaximize: vi.fn(),
      onClose: vi.fn(), onHeaderMouseDown: vi.fn(),
    },
    ...overrides,
  };
}

function makeLockModel(pack: StylePack, overrides: Partial<LockscreenModel> = {}): LockscreenModel {
  const icons = pack.iconPack!;
  return {
    phase: "locked",
    status: {
      nodeName: "Mio-Node", displayName: pack.label,
      hasAvatar: false, avatarUrl: null, requiresSetupCode: false, totpEnabled: false,
    },
    nodeName: "Mio-Node", displayName: pack.label, avatarUrl: null, clockLabel: "10:24",
    hasWallpaper: false, isDark: false, isBusy: false, lockedOut: false, retryAfterSeconds: 0,
    loginOpen: false, errorMessage: null,
    onToggleColorMode: vi.fn(), onOpenLogin: vi.fn(), onCloseLogin: vi.fn(),
    onClearError: vi.fn(), onRetryBootstrap: vi.fn(),
    onUnlock: vi.fn(async () => true), onSetup: vi.fn(async () => true),
    onVerifyTotp: vi.fn(async () => true), onCancelTotp: vi.fn(),
    icons: {
      lightMode: icons.Light!, darkMode: icons.Dark!, lock: icons.Lock!,
      refresh: icons.Refresh!, loading: icons.Loading!, close: icons.Close!,
    },
    backgroundSlot: <div data-testid="lock-bg-slot" />,
    brandSlot: <div data-testid="lock-brand-slot">M</div>,
    formSlot: <div data-testid="lock-form-slot">Form</div>,
    ...overrides,
  };
}

function exerciseControlsAndComposites(pack: StylePack) {
  const btnClick = vi.fn();
  const iconClick = vi.fn();
  const switchChange = vi.fn();
  const segChange = vi.fn();
  const chipClick = vi.fn();
  const rowClick = vi.fn();
  const optionClick = vi.fn();
  const tabChange = vi.fn();
  const checkChange = vi.fn();
  const sliderChange = vi.fn();
  const numChange = vi.fn();
  const confirmOk = vi.fn();
  const confirmClose = vi.fn();
  const modalClose = vi.fn();
  const popoverClose = vi.fn();
  const dismissBanner = vi.fn();
  const anchorRef = createRef<HTMLButtonElement>();

  function PackHarness() {
    const [popoverOpen, setPopoverOpen] = useState(true);
    const [modalOpen, setModalOpen] = useState(true);
    const [confirmOpen, setConfirmOpen] = useState(true);
    return (
      <StylePackProvider pack={pack}>
        <div>
          <Button variant="primary" onClick={btnClick}>
            <ButtonLabel>确认提交</ButtonLabel>
          </Button>
          <IconButton label="快捷图标" onClick={iconClick}>
            <AppIcons.Send className="h-4 w-4" />
          </IconButton>
          <Badge tone="accent">在线</Badge>
          <StatusDot tone="success" />
          <TactileSwitch checked={true} onChange={switchChange} label="主开关" />
          <ChoiceChip selected={true} onClick={chipClick}>芯片一</ChoiceChip>
          <SegmentedPill
            value="a"
            options={[{ value: "a", label: "甲" }, { value: "b", label: "乙" }]}
            onChange={segChange}
          />
          <CardGroup title="分组标题">
            <EntityCard>
              <EntityIcon name="Mio" />
              <ListRow title="条目一" onClick={rowClick} />
            </EntityCard>
            <InteractiveSurfaceCard onClick={rowClick}>卡片交互</InteractiveSurfaceCard>
          </CardGroup>
          <SettingsSubTabs
            value="t1"
            options={[{ value: "t1", label: "常规" }, { value: "t2", label: "高级" }]}
            onChange={tabChange}
          />
          <FieldLabel label="输入字段" />
          <TextInput aria-label="文本输入" value="abc" onChange={() => {}} />
          <TextArea aria-label="多行文本" value="line1" onChange={() => {}} />
          <NumberField aria-label="数值框" value={42} onChange={numChange} />
          <Checkbox checked={true} onChange={checkChange} label="同意条款" />
          <Slider label="滑杆参数" min={0} max={100} step={5} value={50} onChange={sliderChange} />
          <Select
            aria-label="下拉选择"
            value="x"
            options={[{ value: "x", label: "项X" }, { value: "y", label: "项Y" }]}
            onChange={() => {}}
          />
          <SwitchRow label="复合开关行" checked={false} onChange={switchChange} />
          <SettingRow label="设置行" description="说明"><span>右侧</span></SettingRow>
          <StatusBanner notice="状态横幅" onDismiss={dismissBanner} />
          <DetailPanelHeader title="详情标题" onBack={rowClick} />
          <OptionSectionHeader label="区块头" />
          <OptionRow title="选项行" selected={true} onClick={optionClick} />
          <MenuSubHeader title="菜单子头" onBack={rowClick} />
          <MenuDivider />
          <ShimmerBox className="h-4 w-16" />
          <button ref={anchorRef} type="button">锚点</button>
          <Popover open={popoverOpen} anchorRef={anchorRef} onClose={() => { popoverClose(); setPopoverOpen(false); }}>
            <div data-testid="pack-popover-body">弹层内容</div>
          </Popover>
          <ModalDialog open={modalOpen} onClose={() => { modalClose(); setModalOpen(false); }}>模态正文</ModalDialog>
          <ConfirmDialog
            open={confirmOpen}
            title="二次确认"
            description="确认执行说明"
            confirmLabel="确定执行"
            cancelLabel="取消操作"
            onConfirm={confirmOk}
            onClose={() => { confirmClose(); setConfirmOpen(false); }}
          />
          <ToastHost />
        </div>
      </StylePackProvider>
    );
  }

  const view = render(<PackHarness />);

  // Verify valid DOM rendering (zero literal "undefined" class leakage) & real interactions
  expect(view.container.querySelector('[class*="undefined"]')).toBeNull();
  expect(screen.getByText(/区块头/)).toBeTruthy();
  expect(screen.getByText("菜单子头")).toBeTruthy();
  expect(screen.getByText("确认执行说明")).toBeTruthy();
  expect(document.body.querySelector(".mio-slot-dialog-surface")).not.toBeNull();

  fireEvent.click(screen.getByRole("button", { name: "确认提交" }));
  expect(btnClick).toHaveBeenCalledTimes(1);
  fireEvent.click(screen.getByRole("button", { name: "快捷图标" }));
  expect(iconClick).toHaveBeenCalledTimes(1);
  fireEvent.click(screen.getByRole("switch", { name: "主开关" }));
  expect(switchChange).toHaveBeenCalled();
  fireEvent.click(screen.getByRole("button", { name: "芯片一" }));
  expect(chipClick).toHaveBeenCalledTimes(1);
  fireEvent.click(screen.getByRole("tab", { name: "乙" }));
  expect(segChange).toHaveBeenCalledWith("b");
  fireEvent.click(screen.getByRole("tab", { name: "高级" }));
  expect(tabChange).toHaveBeenCalledWith("t2");
  fireEvent.click(screen.getByRole("checkbox", { name: "同意条款" }));
  expect(checkChange).toHaveBeenCalled();
  fireEvent.click(screen.getByText("选项行"));
  expect(optionClick).toHaveBeenCalledTimes(1);
  fireEvent.click(screen.getByRole("button", { name: "关闭提示" }));
  expect(dismissBanner).toHaveBeenCalledTimes(1);
  fireEvent.click(screen.getByRole("button", { name: "确定执行" }));
  expect(confirmOk).toHaveBeenCalledTimes(1);
  // Click Cancel closes ConfirmDialog -> then Escape closes ModalDialog -> then Escape closes Popover
  fireEvent.click(screen.getByRole("button", { name: "取消操作" }));
  expect(confirmClose).toHaveBeenCalledTimes(1);

  expect(screen.getByTestId("pack-popover-body")).toBeTruthy();
  fireEvent.keyDown(window, { key: "Escape" });
  expect(modalClose).toHaveBeenCalledTimes(1);
  fireEvent.keyDown(window, { key: "Escape" });
  expect(popoverClose).toHaveBeenCalledTimes(1);

  // ToastHost enqueue + real dismiss button click (zero leaked toast / zero no-op dismissToast())
  act(() => showToast(`${pack.id} 吐司提示`, "success", 60_000));
  expect(screen.getByText(`${pack.id} 吐司提示`)).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "关闭通知" }));
  expect(screen.queryByText(`${pack.id} 吐司提示`)).toBeNull();

  return view;
}

function exerciseAllChromeAndChatStage(
  pack: StylePack,
  expectedDesktopTestId: string,
  expectedMobileTestId: string,
  opts: { showBubble?: boolean; expectBleedAbsolute?: boolean; expectedLockTestId?: string } = {},
) {
  const Desk = pack.chrome!.DesktopShell!;
  const Mob = pack.chrome!.MobileShell!;
  const Lock = pack.chrome!.LockscreenShell!;
  const WinCtrl = pack.chrome!.WindowControls!;
  const Msg = pack.chatStage!.MessageFrame!;
  const Comp = pack.chatStage!.ComposerChrome!;
  const Side = pack.chatStage!.ChatSidebarFrame!;
  const Proc = pack.chatStage!.TurnProcessChrome!;
  const shellModel = makeShellModel(pack);
  const onToggleProc = vi.fn();

  const view = render(
    <StylePackProvider pack={pack}>
      <Desk {...shellModel}><span>Main_{pack.id}</span></Desk>
      <Mob {...makeShellModel(pack, { isMobile: true })}><span>Mob_{pack.id}</span></Mob>
      <Lock {...makeLockModel(pack)} />
      <WinCtrl {...shellModel.windowControls} />
      <Msg role="Assistant" messageId={`m-${pack.id}`} showBubble={opts.showBubble ?? true} proseAnchor={`pa-${pack.id}`}>
        Body_{pack.id}
      </Msg>
      <Comp
        bleedsLiveContent={pack.chromeMeta.bleedsLiveContent}
        inputSlot={<input aria-label={`in-${pack.id}`} />}
        actionsSlot={<button type="button">发</button>}
      />
      <Side headerSlot={<div>Hdr_{pack.id}</div>} contentSlot={<div>List_{pack.id}</div>} />
      <Proc variant="pill" label={`思考_${pack.id}`} running={false} expanded={false} onToggle={onToggleProc} />
      <Proc variant="step" label={`步骤_${pack.id}`} running={false} expanded={true} onToggle={() => {}} bodySlot={<div>详情</div>} />
    </StylePackProvider>,
  );

  expect(view.container.querySelector(`[data-testid="${expectedDesktopTestId}"]`)).not.toBeNull();
  expect(view.container.querySelector(`[data-testid="${expectedMobileTestId}"]`)).not.toBeNull();
  expect(view.container.querySelector(`[data-testid="${opts.expectedLockTestId ?? "auth-lock-screen"}"]`)).not.toBeNull();
  expect(view.container.querySelector(`[data-prose-anchor="pa-${pack.id}"]`)).not.toBeNull();
  const composer = view.container.querySelector('[data-chat-composer="true"]') as HTMLElement | null;
  expect(composer).not.toBeNull();
  if (opts.expectBleedAbsolute) {
    expect(composer!.parentElement?.className).toContain("absolute");
  }
  expect(screen.getByText(`Hdr_${pack.id}`)).toBeTruthy();
  expect(screen.getByText(`List_${pack.id}`)).toBeTruthy();
  expect(view.container.querySelector(".mio-turn-process-pill")).not.toBeNull();
  expect(view.container.querySelector('[data-process-entry="step"]')).not.toBeNull();
  fireEvent.click(screen.getByText(`思考_${pack.id}`));
  expect(onToggleProc).toHaveBeenCalledTimes(1);

  if (opts.showBubble === false) {
    expect(view.container.querySelector(".mio-slot-assistant-bubble")).toBeNull();
  }
  return view;
}

describe("Wave 5: Desktop 全 6 套 OS StylePack 888/888 原生自供与零回落矩阵 (T7–T10)", () => {
  beforeEach(() => vi.clearAllMocks());
  afterEach(() => {
    for (const btn of Array.from(document.body.querySelectorAll<HTMLButtonElement>('button[aria-label="关闭通知"]'))) {
      fireEvent.click(btn);
    }
    cleanup();
  });

  it("T7: 全 6 包 888/888 满额且跨 6 包严格互异（磁盘零 core/defaults / iconButtonBase / Mio*Vectors）", () => {
    const dsRoot = path.resolve(__dirname, "../src/designsystem");
    expect(fs.existsSync(path.join(dsRoot, "core/defaults"))).toBe(false);
    expect(fs.existsSync(path.join(dsRoot, "components/iconButtonBase.tsx"))).toBe(false);
    expect(fs.existsSync(path.join(dsRoot, "icons/MioVectors.tsx"))).toBe(false);

    expect(STYLE_PACK_CONTROL_KEYS).toHaveLength(19);
    expect(STYLE_PACK_COMPOSITE_KEYS).toHaveLength(15);
    expect(APP_ICON_KEYS).toHaveLength(106);

    const seenCtrl = new Map<string, Set<unknown>>();
    const seenComp = new Map<string, Set<unknown>>();
    const seenChrome = new Map<string, Set<unknown>>();
    const seenStage = new Map<string, Set<unknown>>();
    const seenIcon = new Map<string, Set<unknown>>();

    let totalVerifiedSlots = 0;
    for (const pack of ALL_SIX_PACKS) {
      for (const k of STYLE_PACK_CONTROL_KEYS) {
        const comp = pack.controls[k];
        expect(comp, `${pack.id}.controls.${k}`).toBeDefined();
        const bucket = seenCtrl.get(k) ?? new Set();
        expect(bucket.has(comp), `${pack.id}.controls.${k} shared`).toBe(false);
        bucket.add(comp);
        seenCtrl.set(k, bucket);
        totalVerifiedSlots += 1;
      }
      for (const k of STYLE_PACK_COMPOSITE_KEYS) {
        const comp = pack.composites[k];
        expect(comp, `${pack.id}.composites.${k}`).toBeDefined();
        const bucket = seenComp.get(k) ?? new Set();
        expect(bucket.has(comp), `${pack.id}.composites.${k} shared`).toBe(false);
        bucket.add(comp);
        seenComp.set(k, bucket);
        totalVerifiedSlots += 1;
      }
      for (const k of ["DesktopShell", "MobileShell", "LockscreenShell", "WindowControls"] as const) {
        const comp = pack.chrome[k];
        expect(comp, `${pack.id}.chrome.${k}`).toBeDefined();
        const bucket = seenChrome.get(k) ?? new Set();
        expect(bucket.has(comp), `${pack.id}.chrome.${k} shared`).toBe(false);
        bucket.add(comp);
        seenChrome.set(k, bucket);
        totalVerifiedSlots += 1;
      }
      for (const k of ["MessageFrame", "ComposerChrome", "ChatSidebarFrame", "TurnProcessChrome"] as const) {
        const comp = pack.chatStage[k];
        expect(comp, `${pack.id}.chatStage.${k}`).toBeDefined();
        const bucket = seenStage.get(k) ?? new Set();
        expect(bucket.has(comp), `${pack.id}.chatStage.${k} shared`).toBe(false);
        bucket.add(comp);
        seenStage.set(k, bucket);
        totalVerifiedSlots += 1;
      }
      expect(Object.keys(pack.iconPack)).toHaveLength(106);
      for (const key of APP_ICON_KEYS) {
        const iconComp = pack.iconPack[key];
        expect(iconComp, `${pack.id}.iconPack.${key}`).toBeDefined();
        expect(iconComp).not.toBe(AppIcons[key]);
        const bucket = seenIcon.get(key) ?? new Set();
        expect(bucket.has(iconComp), `${pack.id}.iconPack.${key} shared`).toBe(false);
        bucket.add(iconComp);
        seenIcon.set(key, bucket);
        totalVerifiedSlots += 1;
      }
    }
    for (const bucket of [
      ...seenCtrl.values(),
      ...seenComp.values(),
      ...seenChrome.values(),
      ...seenStage.values(),
      ...seenIcon.values(),
    ]) {
      expect(bucket.size).toBe(6);
    }
    expect(totalVerifiedSlots).toBe(888);
  });

  it("T8: 5 套新自供包 530/530 图标实渲产出合法 <svg viewBox='0 0 24 24'> 非空几何且零 console.error", () => {
    const iconKeys = Object.keys(AppIcons) as AppIconKey[];
    const errSpy = vi.spyOn(console, "error").mockImplementation(() => {});
    try {
      let renderedCount = 0;
      for (const pack of FIVE_WAVE5_PACKS) {
        const view = render(
          <StylePackProvider pack={pack}>
            <div data-testid={`icons-${pack.id}`}>
              {iconKeys.map((k) => {
                const Icon = AppIcons[k];
                return <span key={k} data-icon-key={k}><Icon size={18} absoluteStrokeWidth /></span>;
              })}
            </div>
          </StylePackProvider>,
        );
        const svgs = view.getByTestId(`icons-${pack.id}`).querySelectorAll("svg");
        expect(svgs.length, `${pack.id} icon count`).toBe(106);
        for (const svg of svgs) {
          expect(svg.getAttribute("viewBox")).toBe("0 0 24 24");
          expect(svg.hasAttribute("absoluteStrokeWidth")).toBe(false);
          expect(svg.hasAttribute("absolutestrokewidth")).toBe(false);
          expect(svg.querySelector("path, circle, rect, line, polyline, polygon")).not.toBeNull();
          renderedCount += 1;
        }
        view.unmount();
      }
      expect(renderedCount).toBe(530);
      expect(errSpy).not.toHaveBeenCalled();
    } finally {
      errSpy.mockRestore();
    }
  });

  it("T9: mio_fluid 与 mio_neumorphism 全 19 控件/15 复合/4 壳/4 舞台真渲与 LED/交互验证", () => {
    exerciseControlsAndComposites(fluidPack).unmount();
    exerciseAllChromeAndChatStage(fluidPack, "desktop-folder-frame", "mobile-shell-frame").unmount();

    const neuView = exerciseControlsAndComposites(neumorphismPack);
    expect(neuView.container.querySelectorAll("[data-neu-led]").length).toBeGreaterThanOrEqual(3);
    neuView.unmount();
    exerciseAllChromeAndChatStage(neumorphismPack, "desktop-monolith-frame", "mobile-monolith-frame").unmount();
  });

  it("T10: mio_liquid_glass、dev_brutalist、dev_eink 全控件/复合/4 壳/4 舞台与不变量验证", () => {
    exerciseControlsAndComposites(liquidGlassPack).unmount();
    exerciseAllChromeAndChatStage(
      liquidGlassPack,
      "desktop-floating-islands-frame",
      "mobile-liquid-glass-frame",
      { expectBleedAbsolute: true },
    ).unmount();

    const brutView = exerciseControlsAndComposites(devBrutalistPack);
    expect(brutView.container.querySelector('[data-dev-brutalist-icon="Send"]')).not.toBeNull();
    brutView.unmount();
    exerciseAllChromeAndChatStage(
      devBrutalistPack,
      "dev-brutalist-desktop-shell",
      "dev-brutalist-mobile-shell",
      { expectedLockTestId: "dev-brutalist-lockscreen" },
    ).unmount();

    exerciseControlsAndComposites(devEinkPack).unmount();
    exerciseAllChromeAndChatStage(
      devEinkPack,
      "dev-eink-desktop-shell",
      "mobile-shell-frame",
      { showBubble: false },
    ).unmount();
    // EinkLockscreenShell must NOT prematurely mount auth-lock-screen during idle/checking
    const EinkLock = devEinkPack.chrome!.LockscreenShell!;
    const idleLock = render(
      <StylePackProvider pack={devEinkPack}>
        <EinkLock {...makeLockModel(devEinkPack, { phase: "checking" })} />
      </StylePackProvider>,
    );
    expect(idleLock.container.querySelector('[data-testid="auth-lock-screen"]')).toBeNull();
    idleLock.unmount();
    expect(devEinkPack.tokens.motion.paradigm).toBe("instant");
    expect(devEinkPack.tokens.motion.fastMs).toBe(0);
  });
});
