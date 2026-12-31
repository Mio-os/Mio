import fs from "node:fs";
import path from "node:path";
import { createRef, forwardRef, memo } from "react";
import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  APP_ICON_KEYS, AppIcons, Badge, Button, ButtonLabel, CardGroup, Checkbox, ChoiceChip, ConfirmDialog,
  DetailPanelHeader, dismissToast, EntityCard, EntityIcon, FieldLabel, IconButton,
  InteractiveSurfaceCard, isStylePackId, ListRow, MenuDivider, MenuSubHeader, ModalDialog,
  NumberField, OptionRow, OptionSectionHeader, Popover, registerStylePack, resolveStylePack,
  SegmentedPill, Select, SettingRow, SettingsSubTabs, ShimmerBox, showToast, Slider,
  StatusBanner, StatusDot, STYLE_PACK_COMPOSITE_KEYS, STYLE_PACK_CONTROL_KEYS,
  StylePackProvider, StylePackValidationError, SwitchRow, TactileSwitch, TextArea, TextInput,
  ToastHost, unregisterStylePack, validateStylePackDefinition,
  type AppIconKey, type LockscreenModel, type ShellFrameModel, type StylePack,
} from "@/designsystem";
import { fluidPack } from "@/designsystem/packs/fluid";
import {
  M3E_CHAT_STAGE, M3E_CHROME, M3E_COMPOSITES, M3E_CONTROLS, M3E_ICON_PACK, m3ePack,
} from "@/designsystem/packs/m3e";

function makeShellModel(overrides: Partial<ShellFrameModel> = {}): ShellFrameModel {
  return {
    activeNavId: "chat",
    title: "Mio M3E",
    navItems: [
      { id: "chat", navLabel: "对话", title: "对话", iconKey: "Chat", icon: M3E_ICON_PACK.Chat, labelWidthPx: 40 },
      { id: "settings", navLabel: "设置", title: "设置", iconKey: "Settings", icon: M3E_ICON_PACK.Settings, labelWidthPx: 40, showStatusDot: true },
    ],
    onSelectNav: vi.fn(),
    chromeMeta: m3ePack.chromeMeta,
    fluid: {
      width: 1280, viewportWidth: 1280, isMobile: false, fluidT: 1, labelT: 1, labelOpacity: 1,
      titleT: 1, titleOpacity: 1, curveWidth: 28, leftEarWidth: 220, rightEarWidth: 220,
      framePadX: 12, framePadTop: 8, navHeight: 36, navGap: 8, buttonSize: 28, iconSize: 18,
      sidebarAllowed: true,
    },
    isMobile: false, isTauri: false, hideBottomNav: false, bleedsLiveContent: false,
    background: {
      bgMode: "default", bgSolidColor: "#FFFFFF", bgGradientId: "warm", bgOpacity: 1,
      activeImageUrl: "", isDark: false, supportsWallpaper: true,
    },
    windowControls: {
      isTauri: false, showWindowControls: true, windowControlsSide: "right", maximized: false,
      icons: {
        lock: M3E_ICON_PACK.Lock, minimize: M3E_ICON_PACK.Minus,
        maximize: M3E_ICON_PACK.WindowMaximize, restore: M3E_ICON_PACK.WindowRestore,
        close: M3E_ICON_PACK.Close,
      },
      onLockSession: vi.fn(), onMinimize: vi.fn(), onToggleMaximize: vi.fn(),
      onClose: vi.fn(), onHeaderMouseDown: vi.fn(),
    },
    ...overrides,
  };
}

function makeLockModel(overrides: Partial<LockscreenModel> = {}): LockscreenModel {
  return {
    phase: "locked",
    status: {
      nodeName: "Mio-Node", displayName: "Mio Expressive",
      hasAvatar: false, avatarUrl: null, requiresSetupCode: false, totpEnabled: false,
    },
    nodeName: "Mio-Node", displayName: "Mio Expressive", avatarUrl: null, clockLabel: "10:24",
    hasWallpaper: false, isDark: false, isBusy: false, lockedOut: false, retryAfterSeconds: 0,
    loginOpen: false, errorMessage: null,
    onToggleColorMode: vi.fn(), onOpenLogin: vi.fn(), onCloseLogin: vi.fn(),
    onClearError: vi.fn(), onRetryBootstrap: vi.fn(),
    onUnlock: vi.fn(async () => true), onSetup: vi.fn(async () => true),
    onVerifyTotp: vi.fn(async () => true), onCancelTotp: vi.fn(),
    icons: {
      lightMode: M3E_ICON_PACK.Light, darkMode: M3E_ICON_PACK.Dark, lock: M3E_ICON_PACK.Lock,
      refresh: M3E_ICON_PACK.Refresh, loading: M3E_ICON_PACK.Loading, close: M3E_ICON_PACK.Close,
    },
    backgroundSlot: <div data-testid="m3e-lock-bg" />,
    brandSlot: <div data-testid="m3e-lock-brand">M</div>,
    formSlot: <div data-testid="m3e-lock-form">Form</div>,
    ...overrides,
  };
}

describe("Wave 4: Desktop mio_m3e 148/148 原生自供与零回落契约 (T5–T10)", () => {
  const tempPackIds: string[] = [];

  beforeEach(() => vi.clearAllMocks());
  afterEach(() => {
    cleanup();
    while (tempPackIds.length > 0) unregisterStylePack(tempPackIds.pop()!);
  });

  describe("T5: 148 / 148 槽位全满额与零 L2A 默认文件身份契约", () => {
    it("m3ePack 精确装配 19 controls + 15 composites + 4 chrome + 4 chatStage + 106 iconPack = 148 槽且全独立于 fluidPack 与已物理删除的 L2A 默认层", () => {
      const dsRoot = path.resolve(__dirname, "../src/designsystem");
      expect(fs.existsSync(path.join(dsRoot, "core/defaults"))).toBe(false);
      expect(fs.existsSync(path.join(dsRoot, "components/iconButtonBase.tsx"))).toBe(false);
      expect(validateStylePackDefinition(m3ePack)).toEqual([]);
      expect(resolveStylePack("mio_m3e")).toBe(m3ePack);

      const controlKeys = Object.keys(m3ePack.controls);
      const compositeKeys = Object.keys(m3ePack.composites);
      const chromeKeys = Object.keys(m3ePack.chrome);
      const chatStageKeys = Object.keys(m3ePack.chatStage);
      const iconKeys = Object.keys(m3ePack.iconPack);

      expect(controlKeys).toHaveLength(19);
      expect(new Set(controlKeys)).toEqual(new Set(STYLE_PACK_CONTROL_KEYS));
      expect(compositeKeys).toHaveLength(15);
      expect(new Set(compositeKeys)).toEqual(new Set(STYLE_PACK_COMPOSITE_KEYS));
      expect(chromeKeys.sort()).toEqual(["DesktopShell", "LockscreenShell", "MobileShell", "WindowControls"]);
      expect(chatStageKeys.sort()).toEqual(["ChatSidebarFrame", "ComposerChrome", "MessageFrame", "TurnProcessChrome"]);
      expect(APP_ICON_KEYS).toHaveLength(106);
      expect(iconKeys).toHaveLength(106);
      expect(new Set(iconKeys)).toEqual(new Set(APP_ICON_KEYS));
      expect(controlKeys.length + compositeKeys.length + chromeKeys.length + chatStageKeys.length + iconKeys.length).toBe(148);

      for (const k of STYLE_PACK_CONTROL_KEYS) {
        expect(M3E_CONTROLS[k]).toBeTypeOf("function");
        expect(M3E_CONTROLS[k]).not.toBe(fluidPack.controls[k]);
      }

      for (const k of STYLE_PACK_COMPOSITE_KEYS) {
        expect(M3E_COMPOSITES[k]).toBeTypeOf("function");
        expect(M3E_COMPOSITES[k]).not.toBe(fluidPack.composites[k]);
      }

      expect(M3E_CHROME.DesktopShell).not.toBe(fluidPack.chrome.DesktopShell);
      expect(M3E_CHROME.MobileShell).not.toBe(fluidPack.chrome.MobileShell);
      expect(M3E_CHROME.LockscreenShell).not.toBe(fluidPack.chrome.LockscreenShell);
      expect(M3E_CHROME.WindowControls).not.toBe(fluidPack.chrome.WindowControls);
      expect(M3E_CHAT_STAGE.MessageFrame).not.toBe(fluidPack.chatStage.MessageFrame);
      expect(M3E_CHAT_STAGE.ComposerChrome).not.toBe(fluidPack.chatStage.ComposerChrome);
      expect(M3E_CHAT_STAGE.ChatSidebarFrame).not.toBe(fluidPack.chatStage.ChatSidebarFrame);
      expect(M3E_CHAT_STAGE.TurnProcessChrome).not.toBe(fluidPack.chatStage.TurnProcessChrome);

      for (const key of APP_ICON_KEYS) {
        expect(M3E_ICON_PACK[key]).toBeTypeOf("function");
        expect(M3E_ICON_PACK[key]).not.toBe(AppIcons[key]);
        expect(M3E_ICON_PACK[key]).not.toBe(fluidPack.iconPack[key]);
      }
    });
  });

  describe("T6: 19 / 19 原生 M3E Controls 真入口渲染与真实交互", () => {
    it("在 StylePackProvider(mio_m3e) 下 19 项控件全部触发回调、转发 ref 并保持 mio-btn-pill 级联与键盘关闭", () => {
      const btnRef = createRef<HTMLButtonElement>();
      const inputRef = createRef<HTMLInputElement>();
      const areaRef = createRef<HTMLTextAreaElement>();
      const [onBtn, onIconBtn, onSwitch, onChip, onSeg, onRow, onTrailing, onOption, onModalClose, onSubTab, onText, onArea, onNum, onSelect, onCheck, onSlide] =
        Array.from({ length: 16 }, () => vi.fn());

      const manyOptions = Array.from({ length: 10 }, (_, i) => ({
        value: `opt-${i}`,
        label: i === 9 ? "Target Expressive" : `Option ${i}`,
      }));

      render(
        <StylePackProvider packId="mio_m3e">
          <Button ref={btnRef} variant="primary" className="rounded-mio-md" onClick={onBtn}>主按钮</Button>
          <Button variant="ghost">幽灵按钮</Button>
          <ButtonLabel htmlFor="m3e-file-upload">上传文件</ButtonLabel>
          <IconButton label="刷新动作" onClick={onIconBtn}><span>R</span></IconButton>
          <Badge tone="accent" mono>v4</Badge>
          <TactileSwitch checked={true} onChange={onSwitch} label="弹性开关" />
          <ChoiceChip selected={true} showCheck onClick={onChip}>表达芯片</ChoiceChip>
          <SegmentedPill value="a" options={[{ value: "a", label: "分段甲" }, { value: "b", label: "分段乙" }]} onChange={onSeg} />
          <CardGroup title="分组标题" divided><EntityCard interactive active>实体卡片正文</EntityCard></CardGroup>
          <ListRow title="列表条目" subtitle="副标题" onClick={onRow} stopTrailingPropagation trailing={<Button size="xs" onClick={onTrailing}>行尾动作</Button>} />
          <OptionRow role="option" selected title="下拉选项" onClick={onOption} />
          <ModalDialog open={true} onClose={onModalClose} dialogTestId="m3e-modal"><div>弹窗正文</div></ModalDialog>
          <SettingsSubTabs value="t1" options={[{ value: "t1", label: "子页一" }, { value: "t2", label: "子页二" }]} onChange={onSubTab} />
          <TextInput ref={inputRef} aria-label="文本输入" defaultValue="" onChange={onText} />
          <TextArea ref={areaRef} aria-label="多行文本" defaultValue="" onChange={onArea} />
          <NumberField aria-label="数字输入" suffix="ms" defaultValue={100} onChange={onNum} />
          <Select aria-label="表达选择器" value="opt-0" options={manyOptions} onValueChange={onSelect} />
          <Checkbox checked={false} onChange={onCheck} label="同意条款" />
          <Slider value={30} min={0} max={100} onChange={onSlide} label="强度滑条" />
        </StylePackProvider>,
      );

      const primaryBtn = screen.getByRole("button", { name: "主按钮" });
      expect(btnRef.current).toBe(primaryBtn);
      expect(primaryBtn.className).toContain("mio-btn-pill");
      expect(primaryBtn.className).toContain("rounded-mio-md");
      expect(screen.getByRole("button", { name: "幽灵按钮" }).className).not.toContain("mio-btn-pill");
      fireEvent.click(primaryBtn);
      expect(onBtn).toHaveBeenCalledTimes(1);

      expect(screen.getByText("上传文件").tagName).toBe("LABEL");
      fireEvent.click(screen.getByRole("button", { name: "刷新动作" }));
      expect(onIconBtn).toHaveBeenCalledTimes(1);
      expect(screen.getByText("v4")).toBeInTheDocument();

      fireEvent.click(screen.getByRole("switch", { name: "弹性开关" }));
      expect(onSwitch).toHaveBeenCalledWith(false);
      fireEvent.click(screen.getByRole("button", { name: "表达芯片" }));
      expect(onChip).toHaveBeenCalledTimes(1);
      fireEvent.click(screen.getByRole("tab", { name: "分段乙" }));
      expect(onSeg).toHaveBeenCalledWith("b");
      expect(screen.getByText("分组标题")).toBeInTheDocument();
      expect(screen.getByText("实体卡片正文")).toBeInTheDocument();

      fireEvent.click(screen.getByRole("button", { name: "行尾动作" }));
      expect(onTrailing).toHaveBeenCalledTimes(1);
      expect(onRow).not.toHaveBeenCalled();
      fireEvent.click(screen.getByText("列表条目"));
      expect(onRow).toHaveBeenCalledTimes(1);

      fireEvent.click(screen.getByRole("option", { name: "下拉选项" }));
      expect(onOption).toHaveBeenCalledTimes(1);
      expect(screen.getByTestId("m3e-modal")).toBeInTheDocument();
      fireEvent.keyDown(window, { key: "Escape" });
      expect(onModalClose).toHaveBeenCalledTimes(1);

      fireEvent.click(screen.getByRole("tab", { name: "子页二" }));
      expect(onSubTab).toHaveBeenCalledWith("t2");
      const textInput = screen.getByLabelText("文本输入");
      expect(inputRef.current).toBe(textInput);
      fireEvent.change(textInput, { target: { value: "abc" } });
      expect(onText).toHaveBeenCalled();
      const textArea = screen.getByLabelText("多行文本");
      expect(areaRef.current).toBe(textArea);
      fireEvent.change(textArea, { target: { value: "xyz" } });
      expect(onArea).toHaveBeenCalled();
      expect(screen.getByText("ms")).toBeInTheDocument();
      fireEvent.change(screen.getByLabelText("数字输入"), { target: { value: "250" } });
      expect(onNum).toHaveBeenCalled();

      fireEvent.click(screen.getByRole("combobox", { name: "表达选择器" }));
      fireEvent.change(screen.getByLabelText("搜索选项…"), { target: { value: "Expressive" } });
      fireEvent.click(screen.getByRole("option", { name: "Target Expressive" }));
      expect(onSelect).toHaveBeenCalledWith("opt-9");

      fireEvent.click(screen.getByLabelText("同意条款"));
      expect(onCheck).toHaveBeenCalledWith(true);
      fireEvent.change(screen.getByLabelText("强度滑条"), { target: { value: "75" } });
      expect(onSlide).toHaveBeenCalledWith(75);
    });
  });

  describe("T7: 15 / 15 原生 M3E Composites 真入口交互与 ToastHost 热切保真", () => {
    it("在 StylePackProvider(mio_m3e) 下 15 项复合组件全部可交互且 ToastHost 切包不丢队列", () => {
      const [onPopoverClose, onConfirm, onConfirmClose, onBack, onCard, onSwitchRow, onBannerDismiss, onMenuBack] =
        Array.from({ length: 8 }, () => vi.fn());

      const renderComposites = (confirmOpen: boolean) => (
        <StylePackProvider packId="mio_m3e">
          <ToastHost />
          <Popover open={true} onClose={onPopoverClose}><div>浮层正文</div></Popover>
          <ConfirmDialog open={confirmOpen} title="确认删除" description="删除后不可恢复" danger onConfirm={onConfirm} onClose={onConfirmClose} />
          <DetailPanelHeader title="详情标题" subtitle="详情说明" onBack={onBack} />
          <InteractiveSurfaceCard onClick={onCard}>可点击表面卡</InteractiveSurfaceCard>
          <EntityIcon name="OpenAI" brandType="provider" />
          <FieldLabel label="字段名" hint="字段提示"><span>字段槽</span></FieldLabel>
          <SettingRow label="设置项" description="说明文字"><span>右侧控件</span></SettingRow>
          <SwitchRow label="开关项" checked={false} onChange={onSwitchRow} />
          <StatusBanner notice="操作成功" noticeTone="success" onDismiss={onBannerDismiss} />
          <StatusDot tone="success" label="在线" />
          <OptionSectionHeader label="提供商分组" first />
          <MenuDivider />
          <MenuSubHeader title="返回上级" onBack={onMenuBack} />
          <ShimmerBox />
        </StylePackProvider>
      );

      const view = render(<StylePackProvider packId="mio_fluid"><ToastHost /></StylePackProvider>);
      act(() => showToast("M3E 热切保真消息", "success", 60_000));
      expect(screen.getByText("M3E 热切保真消息")).toBeInTheDocument();

      view.rerender(renderComposites(true));
      expect(document.body.querySelector('[data-m3e-toast-host="true"]')).not.toBeNull();
      expect(screen.getByText("M3E 热切保真消息")).toBeInTheDocument();
      fireEvent.click(screen.getByRole("button", { name: "关闭通知" }));
      expect(screen.queryByText("M3E 热切保真消息")).toBeNull();

      fireEvent.click(screen.getByRole("button", { name: "确认" }));
      expect(onConfirm).toHaveBeenCalledTimes(1);
      fireEvent.click(screen.getByRole("button", { name: "取消" }));
      expect(onConfirmClose).toHaveBeenCalledTimes(1);

      // 关闭 ConfirmDialog 后，Popover 位于 Escape 栈顶并响应关闭
      expect(document.body.querySelector('[data-m3e-popover="true"]')).not.toBeNull();
      view.rerender(renderComposites(false));
      fireEvent.keyDown(window, { key: "Escape" });
      expect(onPopoverClose).toHaveBeenCalledTimes(1);

      fireEvent.click(screen.getByRole("button", { name: "返回" }));
      expect(onBack).toHaveBeenCalledTimes(1);
      fireEvent.click(screen.getByRole("button", { name: "可点击表面卡" }));
      expect(onCard).toHaveBeenCalledTimes(1);
      expect(view.container.querySelector("[data-entity-icon-mode]")).not.toBeNull();
      expect(screen.getByText("字段提示")).toBeInTheDocument();
      expect(screen.getByText("设置项")).toBeInTheDocument();
      fireEvent.click(screen.getByText("开关项"));
      expect(onSwitchRow).toHaveBeenCalledWith(true);
      fireEvent.click(screen.getByRole("button", { name: "关闭提示" }));
      expect(onBannerDismiss).toHaveBeenCalledTimes(1);
      expect(screen.getByLabelText("在线")).toBeInTheDocument();
      expect(screen.getByText("提供商分组")).toBeInTheDocument();
      fireEvent.click(screen.getByRole("button", { name: "返回上级" }));
      expect(onMenuBack).toHaveBeenCalledTimes(1);
      expect(view.container.querySelector(".mio-shimmer")).not.toBeNull();
      act(() => dismissToast(0));
    });
  });

  describe("T8: 106 / 106 Material Symbols Rounded 图标无告警实渲", () => {
    it("在 mio_m3e 下渲染全部 106 枚 AppIcons（传 size={18} + absoluteStrokeWidth），产出合法 SVG 且 0 console.error", () => {
      const consoleErrorSpy = vi.spyOn(console, "error").mockImplementation(() => {});
      const allKeys = Object.keys(AppIcons) as AppIconKey[];
      expect(allKeys).toHaveLength(106);

      const { container } = render(
        <StylePackProvider packId="mio_m3e">
          <div>
            {allKeys.map((key) => {
              const Icon = AppIcons[key];
              return (
                <span key={key} data-icon-key={key}>
                  <Icon size={18} absoluteStrokeWidth />
                </span>
              );
            })}
          </div>
        </StylePackProvider>,
      );

      expect(container.querySelectorAll("svg")).toHaveLength(106);
      for (const key of allKeys) {
        const svg = container.querySelector(`[data-icon-key="${key}"] svg`);
        expect(svg, `Icon ${key}`).not.toBeNull();
        expect(svg?.getAttribute("viewBox")).toBe("0 0 24 24");
        expect(svg?.getAttribute("width")).toBe("18");
        expect(svg?.getAttribute("height")).toBe("18");
        expect(svg?.hasAttribute("absoluteStrokeWidth") || svg?.hasAttribute("absolutestrokewidth")).toBe(false);
        expect(svg?.querySelectorAll("path, circle, rect").length ?? 0).toBeGreaterThan(0);
      }
      expect(consoleErrorSpy).not.toHaveBeenCalled();
      consoleErrorSpy.mockRestore();
    });
  });

  describe("T9: M3E_CHROME (4) + M3E_CHAT_STAGE (4) DOM 契约回归", () => {
    it("M3eDesktopShell / M3eWindowControls / M3eMobileShell / M3eLockscreenShell 满足全部壳体 DOM 契约", () => {
      const desktopModel = makeShellModel();
      const desktopView = render(<M3E_CHROME.DesktopShell {...desktopModel}><div>Desktop Body</div></M3E_CHROME.DesktopShell>);
      const stage = screen.getByTestId("m3e-main-stage");
      expect(stage.className).toContain("bg-[var(--mio-bg)]");
      expect(stage.className).not.toContain("mio-slot-card");
      expect(desktopView.container.querySelector('[data-m3e-window-controls="true"]')).not.toBeNull();
      expect(desktopView.container.querySelectorAll("[data-tauri-drag-region]")).toHaveLength(0);
      fireEvent.click(screen.getByRole("button", { name: "最小化" }));
      expect(desktopModel.windowControls.onMinimize).toHaveBeenCalledTimes(1);
      fireEvent.click(screen.getByRole("button", { name: "最大化窗口" }));
      expect(desktopModel.windowControls.onToggleMaximize).toHaveBeenCalledTimes(1);
      fireEvent.click(screen.getByRole("button", { name: "关闭窗口" }));
      expect(desktopModel.windowControls.onClose).toHaveBeenCalledTimes(1);
      fireEvent.click(screen.getByRole("button", { name: "锁屏" }));
      expect(desktopModel.windowControls.onLockSession).toHaveBeenCalledTimes(1);
      desktopView.unmount();

      const mobileModel = makeShellModel({ isMobile: true, hideBottomNav: false });
      const mobileView = render(<M3E_CHROME.MobileShell {...mobileModel}><div>Mobile Body</div></M3E_CHROME.MobileShell>);
      expect(screen.getByRole("navigation", { name: "移动端主导航" })).toBeInTheDocument();
      expect(mobileView.container.querySelector("main")?.style.getPropertyValue("--mio-top-bar-inset")).toBe("0px");
      fireEvent.click(screen.getByRole("button", { name: /设置/ }));
      expect(mobileModel.onSelectNav).toHaveBeenCalledWith("settings");
      mobileView.rerender(<M3E_CHROME.MobileShell {...makeShellModel({ isMobile: true, hideBottomNav: true })}><div>Mobile Body</div></M3E_CHROME.MobileShell>);
      expect(screen.queryByRole("navigation", { name: "移动端主导航" })).toBeNull();
      mobileView.unmount();

      for (const busyPhase of ["idle", "checking"] as const) {
        const v = render(<M3E_CHROME.LockscreenShell {...makeLockModel({ phase: busyPhase })} />);
        expect(v.container.querySelector('[aria-busy="true"]')).not.toBeNull();
        v.unmount();
      }
      for (const formPhase of ["setup_required", "totp_required"] as const) {
        const v = render(<M3E_CHROME.LockscreenShell {...makeLockModel({ phase: formPhase })} />);
        expect(screen.getByTestId("lock-theme-toggle")).toBeInTheDocument();
        expect(screen.getByTestId("m3e-lock-form")).toBeInTheDocument();
        v.unmount();
      }
      const lockErr = render(<M3E_CHROME.LockscreenShell {...makeLockModel({ phase: "locked", status: null, errorMessage: "连接失败" })} />);
      expect(screen.getByTestId("lock-bootstrap-error")).toHaveTextContent("连接失败");
      expect(screen.getByTestId("lock-retry-bootstrap-btn")).toBeInTheDocument();
      lockErr.unmount();

      const lockView = render(<M3E_CHROME.LockscreenShell {...makeLockModel({ phase: "locked", loginOpen: false, errorMessage: "会话已过期" })} />);
      expect(screen.getByTestId("lock-status-error")).toHaveTextContent("会话已过期");
      expect(screen.getByTestId("lock-open-login-btn")).toBeInTheDocument();
      expect(lockView.container.querySelector("section")?.getAttribute("data-recessed")).toBe("false");
      lockView.rerender(<M3E_CHROME.LockscreenShell {...makeLockModel({ phase: "locked", loginOpen: true })} />);
      expect(lockView.container.querySelector("section")?.getAttribute("data-recessed")).toBe("true");
      expect(screen.getByTestId("m3e-lock-form")).toBeInTheDocument();
      lockView.unmount();
    });

    it("M3E_CHAT_STAGE 4 槽满足 <div> 根 + data-prose-anchor + data-chat-composer='true' + 折叠与切换交互", () => {
      const onTogglePill = vi.fn();
      const onToggleStep = vi.fn();
      const { container } = render(
        <div>
          <M3E_CHAT_STAGE.MessageFrame role="Assistant" messageId="m-1" showBubble={true} proseAnchor="turn-1-p0">
            <span>消息内容</span>
          </M3E_CHAT_STAGE.MessageFrame>
          <M3E_CHAT_STAGE.ComposerChrome bleedsLiveContent={false} inputSlot={<textarea aria-label="输入槽" />} actionsSlot={<span>动作槽</span>} />
          <M3E_CHAT_STAGE.ChatSidebarFrame collapsed={true} widthPx={260} contentSlot={<div>侧栏列表</div>} />
          <M3E_CHAT_STAGE.TurnProcessChrome variant="pill" label="思考中" running={true} expanded={false} onToggle={onTogglePill} testId="m3e-proc-pill" />
          <M3E_CHAT_STAGE.TurnProcessChrome variant="step" label="读取文件" running={false} expanded={true} onToggle={onToggleStep} hasNextStep={true} testId="m3e-proc-step" />
        </div>,
      );

      const frame = container.querySelector('[data-prose-anchor="turn-1-p0"]');
      expect(frame?.tagName).toBe("DIV");
      expect(container.querySelector('[data-chat-composer="true"]')).not.toBeNull();
      const sidebar = container.querySelector('[data-m3e-sidebar-frame="true"]');
      expect(sidebar?.tagName).toBe("ASIDE");
      expect(sidebar?.getAttribute("data-sidebar-collapsed")).toBe("true");
      fireEvent.click(screen.getByTestId("m3e-proc-pill"));
      expect(onTogglePill).toHaveBeenCalledTimes(1);
      fireEvent.click(screen.getByTestId("m3e-proc-step"));
      expect(onToggleStep).toHaveBeenCalledTimes(1);
      expect(container.querySelector('[data-step-connector="true"]')).not.toBeNull();
    });
  });

  describe("T10: validateStylePackRenderers 扩展校验（chrome/chatStage/iconPack）与环状 React.memo 深度护栏", () => {
    it("拒绝 chrome/chatStage/iconPack 的非法值、未知键、原型键与自循环 React.memo，零脏注册", () => {
      const cyclicMemo: Record<string, unknown> = { $$typeof: Symbol.for("react.memo") };
      cyclicMemo.type = cyclicMemo;
      const protoChrome = Object.defineProperty({}, "__proto__", { value: () => null, enumerable: true });

      const invalidCases: Array<{ id: string; patch: Record<string, unknown>; expectedPath: string }> = [
        { id: "w4_bad_chrome_val", patch: { chrome: { DesktopShell: "not-a-fn" } }, expectedPath: "chrome.DesktopShell" },
        { id: "w4_bad_chrome_key", patch: { chrome: { FakeShell: () => null } }, expectedPath: "chrome.FakeShell" },
        { id: "w4_bad_chrome_proto", patch: { chrome: protoChrome }, expectedPath: "chrome.__proto__" },
        { id: "w4_bad_stage_val", patch: { chatStage: { MessageFrame: 123 } }, expectedPath: "chatStage.MessageFrame" },
        { id: "w4_bad_stage_key", patch: { chatStage: { constructor: () => null } }, expectedPath: "chatStage.constructor" },
        { id: "w4_bad_icon_val", patch: { iconPack: { Send: {} } }, expectedPath: "iconPack.Send" },
        { id: "w4_bad_icon_key", patch: { iconPack: { NotARealIconKey: () => null } }, expectedPath: "iconPack.NotARealIconKey" },
        { id: "w4_bad_cyclic_memo", patch: { iconPack: { Home: cyclicMemo } }, expectedPath: "iconPack.Home" },
      ];

      for (const tc of invalidCases) {
        const badPack: StylePack = { ...m3ePack, id: tc.id, ...(tc.patch as Partial<StylePack>) };
        const issues = validateStylePackDefinition(badPack);
        expect(issues.some((i) => i.path === tc.expectedPath), tc.id).toBe(true);
        expect(() => registerStylePack(badPack)).toThrow(StylePackValidationError);
        expect(isStylePackId(tc.id)).toBe(false);
      }

      const ValidMemoIcon = memo(
        forwardRef<SVGSVGElement, { className?: string }>(function ValidMemoIcon(props, ref) {
          return <svg ref={ref} className={props.className} />;
        }),
      );
      const validId = "w4_valid_memo_icon_pack";
      tempPackIds.push(validId);
      const validPack: StylePack = { ...m3ePack, id: validId, iconPack: { ...M3E_ICON_PACK, Send: ValidMemoIcon } };
      expect(validateStylePackDefinition(validPack)).toEqual([]);
      expect(() => registerStylePack(validPack)).not.toThrow();
      expect(isStylePackId(validId)).toBe(true);
    });
  });
});
