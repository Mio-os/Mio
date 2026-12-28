import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { ChatMessage } from "@/api/types";
import {
  AppIcons,
  areDevStylePacksEnabled,
  Button,
  getAllStylePacks,
  isDevStylePacksAvailable,
  ModalDialog,
  parseHexRgb,
  resolveStylePack,
  setDevStylePacksEnabled,
  THEME_PRESETS,
} from "@/designsystem";
import { ComposerBar } from "@/features/chat/composer/ComposerBar";
import { TurnProcessStepRow } from "@/features/chat/process/TurnProcessStepRow";
import { ChatSidebar } from "@/features/chat/sidebar/ChatSidebar";
import { clearAllSavedScrolls } from "@/features/chat/timeline/chatScrollEngine";
import { MessageTimeline } from "@/features/chat/timeline/MessageTimeline";
import {
  EMPTY_PROCESS_TIMELINE,
  type AssistantProcessTimeline,
} from "@/features/chat/timeline/turnProcessModel";
import { LogsSection } from "@/features/debug/LogsSection";
import { HomePage } from "@/features/home/HomePage";
import { PreferenceUiStyleCard } from "@/features/settings/PreferenceUiStyleCard";
import { AuthLockGate } from "@/shell/AuthLockGate";
import { ShellFrameHost } from "@/shell/ShellFrameHost";
import { computeWindowFluid } from "@/shell/useWindowTier";
import {
  PREFERENCES_STORAGE_KEY,
  useEffectiveVisualPrefs,
  usePreferencesStore,
  type EffectiveVisualPrefs,
} from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";
import { useWebAuthStore } from "@/store/webAuthStore";
// @ts-expect-error ESM verification script without .d.ts
import { scanDistForDevStylePacks } from "../scripts/verify-release-strip.mjs";

vi.mock("@/api/webAuth", async () => {
  const actual = await vi.importActual<typeof import("@/api/webAuth")>("@/api/webAuth");
  return {
    ...actual,
    isBrowserWebRuntime: vi.fn(() => false),
    fetchWebAuthStatus: vi.fn(),
    setupAdminAccount: vi.fn(),
    loginWebSession: vi.fn(),
    verifyTotpLogin: vi.fn(),
    logoutWebSession: vi.fn(async () => true),
  };
});

import { fetchWebAuthStatus, isBrowserWebRuntime } from "@/api/webAuth";

const KEY_STYLE_KIT = "mio.desktop.theme.styleKit.v3";
const KEY_COLOR_PRESET = "mio.desktop.theme.colorPreset.v3";
const KEY_INK_PACK = "mio.desktop.theme.inkPack.v3";

const LOCKED_STATUS = {
  authRequired: true,
  authenticated: false,
  setupRequired: false,
  requiresSetupCode: false,
  totpEnabled: false,
  adminUsername: null,
  principalKind: null,
  nodeId: "node-d7-test",
  nodeName: "D7 Touchstone Node",
  displayName: "Mio Dev",
  hasAvatar: false,
  avatarUrl: null,
  lockWallpaper: null,
  webMode: true,
};

function makeMsg(
  id: string,
  role: "User" | "Assistant",
  text: string,
  parts?: ChatMessage["parts"],
): ChatMessage {
  return {
    id,
    role,
    parts: parts ?? [{ type: "text", content: text }],
    createdAt: 1_700_000_000_000,
    slotOrder: 0,
    versionIndex: 0,
    isSelected: true,
    source: role === "User" ? "user" : "assistant",
  };
}

function collectPackInlineVars(root: HTMLElement): string[] {
  const found: string[] = [];
  for (let i = 0; i < root.style.length; i++) {
    const prop = root.style.item(i);
    if (prop.startsWith("--mio-pack-")) {
      found.push(prop);
    }
  }
  return found;
}

function expectNeutralGrayHex(hex: string) {
  expect(hex).toMatch(/^#[0-9a-fA-F]{6}$/);
  const { r, g, b } = parseHexRgb(hex);
  expect(r).toBe(g);
  expect(g).toBe(b);
}

const sampleTimeline: AssistantProcessTimeline = {
  ...EMPTY_PROCESS_TIMELINE,
  hasProcess: true,
  thinkingCount: 1,
  thinkingSeconds: 1.5,
  activity: {
    kind: "done",
    seconds: 1.5,
    thinkingCount: 1,
    tools: 0,
    hooks: 0,
    backgroundTools: 0,
    events: 0,
  },
  entries: [
    {
      kind: "step",
      key: "think-d7",
      part: { type: "thinking", content: "D7 试金石思考步骤", createdAt: 1_000, finishedAt: 2_500 },
      pairedImages: [],
    },
  ],
};

const noopTimelineHandlers = {
  onRegenerate: () => {},
  onEditMessage: async () => true,
  onResetAfter: () => {},
  onUnfoldSummary: () => {},
  onDelete: () => {},
  onSelectVersion: () => {},
  onA2uiAction: () => {},
};

const noopSidebarHandlers = {
  onSelectWorkspace: () => {},
  onCreateWorkspace: async () => null,
  onRenameWorkspace: () => {},
  onDeleteWorkspace: () => {},
  onSelectSession: () => {},
  onRenameSession: () => {},
  onTogglePin: () => {},
  onDeleteSession: () => {},
};

describe("Task D7 (T09 / T15 / T16): dev_brutalist + dev_eink 试金石、0 字节裁剪与 Dev 调试开关", () => {
  beforeEach(async () => {
    vi.clearAllMocks();
    vi.mocked(isBrowserWebRuntime).mockReturnValue(false);
    await setDevStylePacksEnabled(false);
    localStorage.clear();
    document.documentElement.removeAttribute("style");
    for (const key of Object.keys(document.documentElement.dataset)) {
      delete document.documentElement.dataset[key];
    }
    usePreferencesStore.getState().resetDefaults();
    useThemeStore.getState().reloadFromStorage();
    useThemeStore.getState().setColorMode("light");
    useThemeStore.getState().setStyleKitId("mio_fluid");
    useWebAuthStore.setState({
      phase: "idle",
      status: null,
      error: null,
      retryAfterSeconds: 0,
      submitting: false,
      totpChallengeToken: null,
      webSessionEpoch: 0,
      scopedAdminToken: null,
      scopedAdminNodeId: null,
      scopedAdminBaseUrl: null,
    });
  });

  afterEach(async () => {
    cleanup();
    clearAllSavedScrolls();
    await setDevStylePacksEnabled(false);
    localStorage.clear();
    usePreferencesStore.getState().resetDefaults();
    useThemeStore.getState().reloadFromStorage();
    vi.restoreAllMocks();
  });

  describe("T09: dev_eink 非破坏性暂挂冲突特效、高对比黑白灰阶变换、0ms 零动画与切回 mio_fluid 无损恢复", () => {
    it("开启壁纸 + jade_ink + avatarSurge + showMessageBubble -> 切 dev_eink 全暂挂但不改存档 -> 切回 mio_fluid 100% 恢复", async () => {
      await setDevStylePacksEnabled(true);

      // 预置全部外置视觉特效（走真实 store 入口）
      act(() => {
        const prefs = usePreferencesStore.getState();
        prefs.update("bgSourcePolicy", "local");
        prefs.update("bgMode", "image");
        prefs.update("bgImageSource", "url");
        prefs.update("bgImageUrl", "https://example.com/mio-wallpaper.png");
        prefs.update("avatarSurge", true);
        prefs.update("showMessageBubble", true);
        useThemeStore.getState().selectPresetColor("holst");
        useThemeStore.getState().setInkPackId("jade_ink");
      });

      let latestEffective: EffectiveVisualPrefs | null = null;
      function VisualPrefsProbe() {
        latestEffective = useEffectiveVisualPrefs();
        return (
          <div
            data-testid="eink-visual-probe"
            data-bg-mode={latestEffective.background.bgMode}
            data-ink={latestEffective.inkPackId}
            data-surge={String(latestEffective.avatarSurge)}
            data-bubble={String(latestEffective.showMessageBubble)}
            data-color-ms={String(latestEffective.colorTransitionMs)}
          />
        );
      }

      const view = render(
        <div>
          <VisualPrefsProbe />
          <MessageTimeline
            sessionId="s-eink-t09"
            messages={[makeMsg("eink-u1", "User", "测试暂挂")]}
            models={[]}
            versions={{}}
            liveReply={{
              replyId: "eink-live-1",
              startedAt: 1_700_000_001_000,
              parts: [{ type: "text", content: "实时流式回复" }],
            }}
            loading={false}
            autoFollow={true}
            {...noopTimelineHandlers}
          />
        </div>,
      );

      // 基线（mio_fluid）：全部外置特效生效
      expect(latestEffective!.background.bgMode).toBe("image");
      expect(latestEffective!.background.activeImageUrl).toBe(
        "https://example.com/mio-wallpaper.png",
      );
      expect(latestEffective!.inkPackId).toBe("jade_ink");
      expect(latestEffective!.avatarSurge).toBe(true);
      expect(latestEffective!.showMessageBubble).toBe(true);
      expect(latestEffective!.colorTransitionMs).toBeGreaterThan(0);
      expect(view.container.querySelector(".mio-avatar-surge")).not.toBeNull();
      expect(view.container.querySelector(".mio-slot-assistant-bubble")).not.toBeNull();

      // 切换至 dev_eink
      act(() => {
        useThemeStore.getState().setStyleKitId("dev_eink");
      });

      const einkPack = resolveStylePack("dev_eink");
      expect(einkPack.id).toBe("dev_eink");
      expect(einkPack.tokens.motion.paradigm).toBe("instant");
      expect(einkPack.tokens.motion.colorTransitionMs).toBe(0);
      expect(einkPack.suspensions).toEqual({
        suspendWallpaper: true,
        suspendInkPack: true,
        suspendAvatarSurge: true,
        suspendMessageBubble: true,
        suspendColorTransition: true,
      });

      // 有效态全部被非破坏性暂挂
      expect(latestEffective!.background.bgMode).toBe("default");
      expect(latestEffective!.background.activeImageUrl).toBe("");
      expect(latestEffective!.inkPackId).toBe("standard");
      expect(latestEffective!.avatarSurge).toBe(false);
      expect(latestEffective!.showMessageBubble).toBe(false);
      expect(latestEffective!.colorTransitionMs).toBe(0);

      // DOM 与聊天渲染真实反映暂挂与 0ms 瞬态
      expect(document.documentElement.dataset.styleKit).toBe("dev_eink");
      expect(document.documentElement.dataset.motionMode).toBe("instant");
      expect(document.documentElement.dataset.richBg).toBe("false");
      expect(document.documentElement.dataset.inkPack).toBe("standard");
      expect(document.documentElement.dataset.suspendsWallpaper).toBe("true");
      expect(document.documentElement.dataset.suspendsInkPack).toBe("true");
      expect(document.documentElement.dataset.suspendsAvatarSurge).toBe("true");
      expect(document.documentElement.dataset.suspendsMessageBubble).toBe("true");
      expect(document.documentElement.style.getPropertyValue("--mio-color-transition-duration")).toBe(
        "0ms",
      );
      expect(view.container.querySelector(".mio-avatar-surge")).toBeNull();
      expect(view.container.querySelector(".mio-slot-assistant-bubble")).toBeNull();

      // 验证 paletteTransform 在明暗双模式将全色板变换为严格中性黑白灰阶，且 contrast_boost 真实驱动对比度
      for (const preset of [THEME_PRESETS.claude, THEME_PRESETS.holst, THEME_PRESETS.indigo]) {
        for (const isDark of [false, true]) {
          const basePalette = isDark ? preset.dark : preset.light;
          const std = einkPack.paletteTransform(basePalette, isDark, { contrast_boost: false });
          const hi = einkPack.paletteTransform(basePalette, isDark, { contrast_boost: true });
          for (const resolved of [std, hi]) {
            expectNeutralGrayHex(resolved.bg);
            expectNeutralGrayHex(resolved.surface);
            expectNeutralGrayHex(resolved.surfaceLow);
            expectNeutralGrayHex(resolved.surfaceContainer);
            expectNeutralGrayHex(resolved.surfaceElevated);
            expectNeutralGrayHex(resolved.border);
          }
          expect(hi.border).not.toBe(std.border);
          expect(hi.packVars["--mio-pack-eink-contrast"]).toBe("high");
          expect(std.packVars["--mio-pack-eink-contrast"]).toBe("standard");
        }
      }

      // 底层持久化偏好与 localStorage 严格未被篡改
      expect(usePreferencesStore.getState().bgMode).toBe("image");
      expect(usePreferencesStore.getState().bgImageUrl).toBe(
        "https://example.com/mio-wallpaper.png",
      );
      expect(usePreferencesStore.getState().avatarSurge).toBe(true);
      expect(usePreferencesStore.getState().showMessageBubble).toBe(true);
      expect(useThemeStore.getState().inkPackId).toBe("jade_ink");
      expect(localStorage.getItem(KEY_INK_PACK)).toBe("jade_ink");
      const storedPrefs = JSON.parse(localStorage.getItem(PREFERENCES_STORAGE_KEY)!) as Record<
        string,
        unknown
      >;
      expect(storedPrefs.bgMode).toBe("image");
      expect(storedPrefs.avatarSurge).toBe(true);
      expect(storedPrefs.showMessageBubble).toBe(true);

      // 切回 mio_fluid：100% 无损恢复，且零 --mio-pack-* 残留
      act(() => {
        useThemeStore.getState().setStyleKitId("mio_fluid");
      });

      expect(latestEffective!.background.bgMode).toBe("image");
      expect(latestEffective!.background.activeImageUrl).toBe(
        "https://example.com/mio-wallpaper.png",
      );
      expect(latestEffective!.inkPackId).toBe("jade_ink");
      expect(latestEffective!.avatarSurge).toBe(true);
      expect(latestEffective!.showMessageBubble).toBe(true);
      expect(latestEffective!.colorTransitionMs).toBeGreaterThan(0);
      expect(document.documentElement.dataset.motionMode).toBe("smooth");
      expect(document.documentElement.dataset.inkPack).toBe("jade_ink");
      expect(document.documentElement.dataset.richBg).toBe("true");
      expect(collectPackInlineVars(document.documentElement)).toEqual([]);
      expect(view.container.querySelector(".mio-avatar-surge")).not.toBeNull();
      expect(view.container.querySelector(".mio-slot-assistant-bubble")).not.toBeNull();

      view.unmount();
    });
  });

  describe("T15: 双套试金石端到端 OCP 打穿全场景（首页/聊天/设置微调/弹窗/桌面+移动壳/锁屏/图标恒等/明暗/零残留）", () => {
    it("dev_brutalist & dev_eink 打穿首页、聊天 4 条 DOM 契约、外观微调、弹窗、AppIcons.Send 引用恒等与明暗切换", async () => {
      const sendRefBefore = AppIcons.Send;

      const enabled = await setDevStylePacksEnabled(true);
      expect(enabled).toBe(true);
      expect(areDevStylePacksEnabled()).toBe(true);

      const allIds = getAllStylePacks().map((p) => p.id);
      expect(allIds).toContain("dev_brutalist");
      expect(allIds).toContain("dev_eink");

      act(() => {
        useThemeStore.getState().setStyleKitId("dev_brutalist");
      });

      const brutalist = resolveStylePack("dev_brutalist");
      expect(brutalist.tokens.radii).toEqual({ xs: 0, sm: 0, md: 0, lg: 0, xl: 0, pill: 0 });
      expect(brutalist.tokens.borders).toEqual({ hairline: 2, strong: 3 });
      expect(brutalist.suspensions.suspendMessageBubble).toBe(true);
      expect(brutalist.suspensions.suspendWallpaper).toBe(true);
      expect(brutalist.suspensions.suspendAvatarSurge).toBe(true);
      expect(document.documentElement.style.getPropertyValue("--mio-font-ui")).toMatch(/mono/i);
      expect(document.documentElement.style.getPropertyValue("--mio-slot-card-shadow")).toContain(
        "4px 4px 0",
      );

      // AppIcons.Send 引用严格恒等且热切为粗野主义自定义图标
      expect(AppIcons.Send).toBe(sendRefBefore);

      const onModalClose = vi.fn();
      const chatMessages = [
        makeMsg("b-u1", "User", "粗野主义用户消息"),
        makeMsg("b-a1", "Assistant", "", [
          { type: "thinking", content: "粗野思考", createdAt: 1_000, finishedAt: 2_000 },
          { type: "text", content: "粗野主义文档流正文" },
        ]),
      ];

      const view = render(
        <div>
          <span data-testid="send-icon-host">
            <AppIcons.Send className="h-4 w-4" />
          </span>
          <Button variant="primary">硬框提交</Button>
          <HomePage visible={true} />
          <PreferenceUiStyleCard />
          <MessageTimeline
            sessionId="s-brutalist-t15"
            messages={chatMessages}
            models={[]}
            versions={{}}
            liveReply={null}
            loading={false}
            autoFollow={true}
            onOpenProcess={() => {}}
            {...noopTimelineHandlers}
          />
          <ComposerBar
            models={[]}
            selectedModelId=""
            generating={false}
            disabled={false}
            onSelectModel={() => {}}
            onSend={async () => true}
            onStop={async () => {}}
          />
          <ChatSidebar
            workspaces={[{ id: "ws-d7", name: "试金石工作区", path: "/tmp" }]}
            activeWorkspaceId="ws-d7"
            sessions={[{ id: "s-brutalist-t15", title: "粗野会话", updatedAt: Date.now(), pinned: false }]}
            activeSessionId="s-brutalist-t15"
            activePage="chat"
            generatingSessions={{}}
            connected={true}
            {...noopSidebarHandlers}
          />
          <TurnProcessStepRow
            entry={sampleTimeline.entries[0]}
            expanded={false}
            onToggle={() => {}}
            hasPrevStep={false}
            hasNextStep={false}
            isLiveStreaming={false}
            isMobile={false}
          />
          <ModalDialog open={true} onClose={onModalClose}>
            <div data-testid="brutalist-modal-body">粗野弹窗内容</div>
          </ModalDialog>
        </div>,
      );

      // 1) 自定义 Send 图标与 Button / ModalDialog 控件覆写（含硬偏移按压反馈）
      expect(
        screen.getByTestId("send-icon-host").querySelector('[data-dev-brutalist-icon="Send"]'),
      ).not.toBeNull();
      const hardBtn = screen.getByRole("button", { name: "硬框提交" });
      expect(hardBtn.getAttribute("data-brutalist-control")).toBe("Button");
      fireEvent.pointerDown(hardBtn);
      expect(hardBtn.getAttribute("data-brutalist-pressed")).toBe("true");
      fireEvent.pointerUp(hardBtn);
      expect(hardBtn.getAttribute("data-brutalist-pressed")).toBe("false");
      const dialog = screen.getByRole("dialog");
      expect(dialog.getAttribute("data-brutalist-control")).toBe("ModalDialog");
      expect(screen.getByTestId("brutalist-modal-body")).toBeInTheDocument();
      fireEvent.keyDown(window, { key: "Escape" });
      expect(onModalClose).toHaveBeenCalledTimes(1);

      // 2) 首页正常渲染
      expect(screen.getByText("用量与节点总览")).toBeInTheDocument();

      // 3) 聊天主舞台全部 4 槽换骨 + 4 条滚动/输入舱 DOM 契约全在位
      expect(view.container.querySelectorAll('[data-testid="dev-brutalist-message-frame"]').length).toBeGreaterThanOrEqual(2);
      expect(view.container.querySelector('[data-testid="dev-brutalist-composer-chrome"]')).not.toBeNull();
      expect(view.container.querySelector('[data-testid="dev-brutalist-sidebar-frame"]')).not.toBeNull();
      expect(view.container.querySelector('[data-dev-brutalist-process="pill"]')).not.toBeNull();
      expect(view.container.querySelector('[data-dev-brutalist-process="step"]')).not.toBeNull();

      const rows = Array.from(view.container.querySelectorAll<HTMLElement>(".mio-message-row"));
      expect(rows.length).toBeGreaterThanOrEqual(2);
      for (const row of rows) {
        expect(row.firstElementChild?.tagName).toBe("DIV");
        expect(row.getAttribute("data-message-id")).toBeTruthy();
      }
      expect(view.container.querySelector('[data-prose-anchor="b-a1:batch:0"]')).not.toBeNull();
      const sendBtn = view.container.querySelector<HTMLButtonElement>('button[aria-label="发送"]');
      const textarea = view.container.querySelector<HTMLTextAreaElement>("textarea");
      const composerShell = sendBtn?.closest('[data-chat-composer="true"]');
      expect(composerShell).not.toBeNull();
      expect(composerShell).not.toBe(textarea);
      expect(composerShell!.contains(textarea!)).toBe(true);

      // 4) 外观页 PreviewCard 与 StyleTuningPanel（dev_brutalist 2 项微调 + Reset；dev_eink 1 项微调 + Reset）
      expect(view.container.querySelector('[data-style-pack-preview="dev_brutalist"]')).not.toBeNull();
      expect(view.container.querySelector('[data-style-pack-preview="dev_eink"]')).not.toBeNull();

      const tuningToggle = screen.getByRole("button", { name: /风格参数微调/ });
      fireEvent.click(tuningToggle);
      const borderSlider = screen.getByLabelText("硬边框粗细") as HTMLInputElement;
      const shadowSlider = screen.getByLabelText("硬阴影偏移") as HTMLInputElement;
      fireEvent.change(borderSlider, { target: { value: "4" } });
      fireEvent.change(shadowSlider, { target: { value: "6" } });
      expect(useThemeStore.getState().activeTuning).toEqual({
        border_width_px: 4,
        shadow_offset_px: 6,
      });
      expect(
        document.documentElement.style.getPropertyValue("--mio-pack-brutalist-border-w"),
      ).toBe("4px");
      expect(
        document.documentElement.style.getPropertyValue("--mio-slot-card-shadow"),
      ).toContain("6px 6px 0");

      const tuningPanel = view.container.querySelector('[data-style-tuning-panel="true"]')!;
      const resetBrutalist = Array.from(tuningPanel.querySelectorAll("button")).find((b) =>
        b.textContent?.includes("恢复默认"),
      )!;
      fireEvent.click(resetBrutalist);
      expect(useThemeStore.getState().activeTuning).toEqual({
        border_width_px: 2,
        shadow_offset_px: 4,
      });
      expect(
        document.documentElement.style.getPropertyValue("--mio-pack-brutalist-border-w"),
      ).toBe("2px");

      // 明暗切换验证（dev_brutalist）
      const lightInk = document.documentElement.style.getPropertyValue("--mio-pack-brutalist-ink");
      act(() => useThemeStore.getState().setColorMode("dark"));
      const darkInk = document.documentElement.style.getPropertyValue("--mio-pack-brutalist-ink");
      expect(document.documentElement.dataset.mode).toBe("dark");
      expect(darkInk).not.toBe(lightInk);

      // 切换至 dev_eink 验证 1 项声明式微调 + 明暗切换
      act(() => useThemeStore.getState().setStyleKitId("dev_eink"));
      const contrastSwitch = screen.getByRole("switch", { name: "高对比墨水增强" });
      expect(contrastSwitch.getAttribute("aria-checked")).toBe("false");
      fireEvent.click(contrastSwitch);
      expect(useThemeStore.getState().activeTuning).toEqual({ contrast_boost: true });
      expect(document.documentElement.style.getPropertyValue("--mio-pack-eink-contrast")).toBe(
        "high",
      );
      act(() => useThemeStore.getState().setColorMode("light"));
      expect(document.documentElement.dataset.mode).toBe("light");
      expectNeutralGrayHex(document.documentElement.style.getPropertyValue("--mio-bg").trim());

      const resetEink = Array.from(
        view.container.querySelector('[data-style-tuning-panel="true"]')!.querySelectorAll("button"),
      ).find((b) => b.textContent?.includes("恢复默认"))!;
      fireEvent.click(resetEink);
      expect(useThemeStore.getState().activeTuning).toEqual({ contrast_boost: false });

      // 切回 mio_fluid：零 --mio-pack-* 残留、AppIcons.Send 引用恒等并恢复默认图标
      act(() => useThemeStore.getState().setStyleKitId("mio_fluid"));
      expect(AppIcons.Send).toBe(sendRefBefore);
      expect(
        screen.getByTestId("send-icon-host").querySelector('[data-dev-brutalist-icon="Send"]'),
      ).toBeNull();
      expect(collectPackInlineVars(document.documentElement)).toEqual([]);

      view.unmount();
    });

    it("dev_brutalist 打穿桌面壳、移动壳（390px + data-mobile-shell-host + hideBottomNav）与锁屏（AuthLockGate 保留全部 data-testid）", async () => {
      await setDevStylePacksEnabled(true);
      act(() => {
        useThemeStore.getState().setStyleKitId("dev_brutalist");
      });

      // 1) 桌面壳 + 移动壳（390px）
      const desktopFluid = computeWindowFluid(1440);
      const mobileFluid = computeWindowFluid(390);
      const shellView = render(
        <ShellFrameHost activePage="chat" onSelectPage={() => {}} fluid={desktopFluid}>
          <div data-testid="desktop-stage-content">桌面内容</div>
        </ShellFrameHost>,
      );

      expect(screen.getByTestId("dev-brutalist-desktop-shell")).toBeInTheDocument();
      expect(shellView.container.querySelectorAll("[data-tauri-drag-region]")).toHaveLength(0);

      shellView.rerender(
        <ShellFrameHost activePage="chat" onSelectPage={() => {}} fluid={mobileFluid}>
          <div data-chat-composer="true">
            <textarea aria-label="粗野移动输入" />
          </div>
          <button type="button">移出焦点</button>
        </ShellFrameHost>,
      );

      const mobileShell = screen.getByTestId("dev-brutalist-mobile-shell");
      expect(mobileShell).toBeInTheDocument();
      const mobileHost = mobileShell.closest("[data-mobile-shell-host]") as HTMLElement | null;
      expect(mobileHost).not.toBeNull();
      expect(mobileHost?.style.getPropertyValue("--mio-top-bar-inset")).toBe("0px");
      expect(mobileShell.getAttribute("data-hide-bottom-nav")).toBe("false");

      const mobileInput = screen.getByLabelText("粗野移动输入");
      act(() => mobileInput.focus());
      expect(mobileShell.getAttribute("data-hide-bottom-nav")).toBe("true");

      const blurTarget = screen.getByRole("button", { name: "移出焦点" });
      act(() => blurTarget.focus());
      await waitFor(() => {
        expect(mobileShell.getAttribute("data-hide-bottom-nav")).toBe("false");
      });
      shellView.unmount();

      // 2) 锁屏（AuthLockGate：locked -> login modal）
      vi.mocked(isBrowserWebRuntime).mockReturnValue(true);
      vi.mocked(fetchWebAuthStatus).mockResolvedValueOnce(LOCKED_STATUS);
      const lockView = render(
        <AuthLockGate>
          <div data-testid="unlocked-app">Unlocked</div>
        </AuthLockGate>,
      );

      const lockShell = await screen.findByTestId("dev-brutalist-lockscreen");
      expect(lockShell.getAttribute("data-lock-phase")).toBe("locked");
      const openLoginBtn = screen.getByTestId("lock-open-login-btn");
      fireEvent.click(openLoginBtn);
      expect(await screen.findByTestId("auth-login-modal")).toBeInTheDocument();
      lockView.unmount();
      vi.mocked(isBrowserWebRuntime).mockReturnValue(false);
    });
  });

  describe("T16: Release 安全回落、verify-release-strip.mjs 正反例校验、零静态 CSS 与 LogsSection Dev 开关", () => {
    it("未注册 dev_*（模拟 Release）读到遗留 styleKitId='dev_brutalist' 自动回落 mio_fluid 且不破坏其他偏好", async () => {
      await setDevStylePacksEnabled(false);
      localStorage.setItem(KEY_STYLE_KIT, "dev_brutalist");
      localStorage.setItem(KEY_COLOR_PRESET, "indigo");
      localStorage.setItem(KEY_INK_PACK, "jade_ink");

      act(() => {
        useThemeStore.getState().reloadFromStorage();
      });

      const st = useThemeStore.getState();
      expect(st.styleKitId).toBe("mio_fluid");
      expect(st.presetId).toBe("indigo");
      expect(st.inkPackId).toBe("jade_ink");
      expect(document.documentElement.dataset.styleKit).toBe("mio_fluid");
      // 保留盘上原始 ID 而不覆写损坏（待 Dev 模式再挂载可平滑恢复）
      expect(localStorage.getItem(KEY_STYLE_KIT)).toBe("dev_brutalist");
      expect(collectPackInlineVars(document.documentElement)).toEqual([]);
    });

    it("scanDistForDevStylePacks 正反例：干净目录必绿，泄漏任一试金石标识或空目录必红", () => {
      const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), "mio-release-strip-test-"));
      try {
        // 反例 0：空目录 fail-closed 必红
        const emptyDir = path.join(tmpRoot, "empty");
        fs.mkdirSync(emptyDir, { recursive: true });
        const emptyRes = scanDistForDevStylePacks(emptyDir);
        expect(emptyRes.ok).toBe(false);
        expect(emptyRes.scannedFiles).toBe(0);

        // 正例：干净生产目录必绿
        const cleanDir = path.join(tmpRoot, "clean");
        fs.mkdirSync(path.join(cleanDir, "assets"), { recursive: true });
        fs.writeFileSync(path.join(cleanDir, "index.html"), "<!doctype html><html><body>Mio</body></html>");
        fs.writeFileSync(path.join(cleanDir, "assets", "index-a1b2.js"), 'export const kit="mio_fluid";');
        fs.writeFileSync(path.join(cleanDir, "assets", "index-a1b2.css"), ":root{--mio-bg:#fff}");
        const cleanRes = scanDistForDevStylePacks(cleanDir);
        expect(cleanRes.ok).toBe(true);
        expect(cleanRes.scannedFiles).toBe(3);
        expect(cleanRes.violations).toEqual([]);

        // 反例 1..5：逐一覆盖 5 个禁用词泄漏必红
        for (const token of ["dev_brutalist", "dev_eink", "DevBrutalist", "DevEink", "packs/dev"]) {
          const leakDir = path.join(tmpRoot, `leak-${token.replace(/[^a-z0-9]/gi, "_")}`);
          fs.mkdirSync(path.join(leakDir, "assets"), { recursive: true });
          fs.writeFileSync(
            path.join(leakDir, "assets", "chunk.js"),
            `console.log(${JSON.stringify(token)});`,
          );
          const leakRes = scanDistForDevStylePacks(leakDir);
          expect(leakRes.ok, `泄漏 ${token} 必须被拦截`).toBe(false);
          expect(leakRes.violations.some((v: { pattern: string }) => v.pattern === token)).toBe(true);
        }
      } finally {
        fs.rmSync(tmpRoot, { recursive: true, force: true });
      }
    });

    it("LogsSection 在 Dev 态渲染开关卡片，切换即动态注册与卸载试金石包，且 packs/dev 零静态 CSS、桥接层零字面量泄漏", async () => {
      expect(isDevStylePacksAvailable()).toBe(true);

      const devDir = path.resolve(__dirname, "../src/designsystem/theme/packs/dev");
      const devFiles = fs.readdirSync(devDir);
      expect(devFiles.filter((f) => f.endsWith(".css"))).toEqual([]);

      const bridgeSrc = fs.readFileSync(
        path.resolve(__dirname, "../src/designsystem/theme/devStylePackBridge.ts"),
        "utf8",
      );
      expect(bridgeSrc).not.toContain("dev_brutalist");
      expect(bridgeSrc).not.toContain("dev_eink");
      expect(bridgeSrc).not.toContain("DevBrutalist");
      expect(bridgeSrc).not.toContain("DevEink");
      expect(bridgeSrc).not.toMatch(/^\s*import\s+[\s\S]*from\s+["']\.\/packs\/dev/m);

      const view = render(<LogsSection />);
      const toggleSwitch = screen.getByRole("switch", { name: /启用开发试金石风格包/ });
      expect(toggleSwitch.getAttribute("aria-checked")).toBe("false");

      fireEvent.click(toggleSwitch);
      await waitFor(() => {
        expect(areDevStylePacksEnabled()).toBe(true);
        expect(toggleSwitch.getAttribute("aria-checked")).toBe("true");
      });
      expect(getAllStylePacks().map((p) => p.id)).toEqual(
        expect.arrayContaining(["dev_brutalist", "dev_eink"]),
      );

      fireEvent.click(toggleSwitch);
      await waitFor(() => {
        expect(areDevStylePacksEnabled()).toBe(false);
        expect(toggleSwitch.getAttribute("aria-checked")).toBe("false");
      });
      expect(getAllStylePacks().map((p) => p.id)).not.toContain("dev_brutalist");
      expect(getAllStylePacks().map((p) => p.id)).not.toContain("dev_eink");

      view.unmount();
    });
  });
});
