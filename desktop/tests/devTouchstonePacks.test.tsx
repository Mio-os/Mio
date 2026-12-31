import fs from "node:fs";
import path from "node:path";
import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { ChatMessage } from "@/api/types";
import {
  AppIcons,
  areDevStylePacksEnabled,
  Badge,
  buildStyleKitCssRule,
  Button,
  getAllStylePacks,
  getColorCatalogFacade,
  ModalDialog,
  parseHexRgb,
  resolveStylePack,
  setDevStylePacksEnabled,
  Z_CLASS,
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
import { HomePage } from "@/features/home/HomePage";
import { PreferenceUiStyleCard } from "@/features/settings/PreferenceUiStyleCard";
import { AuthLockGate } from "@/shell/AuthLockGate";
import { ShellFrameHost } from "@/shell/ShellFrameHost";
import { computeWindowFluid } from "@/shell/useWindowTier";
import {
  PREFERENCES_STORAGE_KEY,
  useEffectiveBackground,
  useEffectiveMessageVisualPrefs,
  usePreferencesStore,
} from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";
import { useWebAuthStore } from "@/store/webAuthStore";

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

import { fetchWebAuthStatus, isBrowserWebRuntime, loginWebSession } from "@/api/webAuth";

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

describe("Task D7 (T09 / T15): dev_brutalist + dev_eink 试金石端到端 OCP 与全色板变换", () => {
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

  describe("T09: dev_eink 非破坏性暂挂、全色板中性灰阶变换、0ms 瞬态与切回 mio_fluid 无损恢复", () => {
    it("开启壁纸 + jade_ink + avatarSurge + showMessageBubble + holst 彩色预设 -> 切 dev_eink 全暂挂且全语义色中性灰阶 -> 切回 mio_fluid 无损复原", async () => {
      await setDevStylePacksEnabled(true);

      act(() => {
        const prefs = usePreferencesStore.getState();
        prefs.update("bgSourcePolicy", "local");
        prefs.update("bgMode", "image");
        prefs.update("bgImageSource", "url");
        prefs.update("bgImageUrl", "https://example.com/mio-wallpaper.png");
        useThemeStore.getState().selectPresetColor("holst");
        useThemeStore.getState().setInkPackId("jade_ink");
      });

      const originalAccent = document.documentElement.style.getPropertyValue("--mio-accent").trim();
      const originalDanger = document.documentElement.style.getPropertyValue("--mio-danger").trim();
      const originalSuccess = document.documentElement.style.getPropertyValue("--mio-success").trim();
      const holstPreset = getColorCatalogFacade().findPreset("holst")!;
      expect(originalAccent.toLowerCase()).toBe(holstPreset.light.primary.toLowerCase());

      let latestEffective: {
        background: ReturnType<typeof useEffectiveBackground>;
        inkPackId: string;
        avatarSurge: boolean;
        showMessageBubble: boolean;
        colorTransitionMs: number;
      } | null = null;
      function VisualPrefsProbe() {
        const background = useEffectiveBackground();
        const msgPrefs = useEffectiveMessageVisualPrefs();
        const supportsInkPack = useThemeStore((s) => s.supportsInkPack);
        const inkPackId = useThemeStore((s) => s.inkPackId);
        const styleKitId = useThemeStore((s) => s.styleKitId);
        const pack = resolveStylePack(styleKitId);
        latestEffective = {
          background,
          inkPackId: supportsInkPack ? inkPackId : "standard",
          avatarSurge: msgPrefs.avatarSurge,
          showMessageBubble: msgPrefs.showMessageBubble,
          colorTransitionMs:
            pack.tokens.motion.paradigm === "instant" ? 0 : pack.tokens.motion.colorTransitionMs,
        };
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

      expect(latestEffective!.background.bgMode).toBe("image");
      expect(latestEffective!.inkPackId).toBe("jade_ink");
      expect(latestEffective!.avatarSurge).toBe(true);
      expect(latestEffective!.showMessageBubble).toBe(true);
      expect(view.container.querySelector(".mio-avatar-surge")).not.toBeNull();
      expect(view.container.querySelector(".mio-slot-assistant-bubble")).not.toBeNull();

      act(() => {
        useThemeStore.getState().setStyleKitId("dev_eink");
      });

      const einkPack = resolveStylePack("dev_eink");
      expect(einkPack.colorPolicy).toBe("locked");
      expect(einkPack.tokens.motion.paradigm).toBe("instant");
      expect(einkPack.tokens.motion.colorTransitionMs).toBe(0);
      expect(einkPack.capabilities).toEqual([]);

      // 有效态均由 dev_eink 自身能力与自治架构决定
      expect(latestEffective!.background.bgMode).toBe("default");
      expect(latestEffective!.background.activeImageUrl).toBe("");
      expect(latestEffective!.inkPackId).toBe("standard");
      expect(latestEffective!.avatarSurge).toBe(false);
      expect(latestEffective!.showMessageBubble).toBe(false);
      expect(latestEffective!.colorTransitionMs).toBe(0);
      expect(document.documentElement.dataset.motionMode).toBe("instant");
      expect(document.documentElement.dataset.inkHeadingMode).toBe("solid");
      expect(document.documentElement.style.getPropertyValue("--mio-ink-heading-bg")).toBe("none");
      expect(document.documentElement.style.getPropertyValue("--mio-color-transition-duration")).toBe(
        "0ms",
      );
      expect(view.container.querySelector(".mio-avatar-surge")).toBeNull();
      expect(view.container.querySelector(".mio-slot-assistant-bubble")).toBeNull();

      // 彩色预设下切入 dev_eink，:root 全语义色通道（含 accent/text/danger/success）严格中性黑白灰阶（明/暗双态）
      const rootStyle = document.documentElement.style;
      for (const mode of ["light", "dark"] as const) {
        act(() => useThemeStore.getState().setColorMode(mode));
        for (const prop of [
          "--mio-bg",
          "--mio-surface",
          "--mio-border",
          "--mio-text",
          "--mio-text-muted",
          "--mio-accent",
          "--mio-accent-fg",
          "--mio-accent-soft",
          "--mio-danger",
          "--mio-success",
        ]) {
          expectNeutralGrayHex(rootStyle.getPropertyValue(prop).trim());
        }
      }
      act(() => useThemeStore.getState().setColorMode("light"));

      // contrast_boost 真实驱动对比度差异
      const colorFacade = getColorCatalogFacade();
      for (const isDark of [false, true]) {
        const baseInput = colorFacade.resolveBaseColorInput("holst", isDark, null, "tonal_spot", "jade_ink");
        const std = einkPack.resolveColors(baseInput, { contrast_boost: false });
        const hi = einkPack.resolveColors(baseInput, { contrast_boost: true });
        expect(hi.border).not.toBe(std.border);
        expect(hi.bg).not.toBe(std.bg);
        expect(hi.packVars["--mio-pack-eink-border"]).toBe(hi.border);
        expect(std.packVars["--mio-pack-eink-border"]).toBe(std.border);
      }

      // 底层存档与 localStorage 严格未被修改
      expect(usePreferencesStore.getState().bgMode).toBe("image");
      expect(useThemeStore.getState().inkPackId).toBe("jade_ink");
      expect(localStorage.getItem(KEY_INK_PACK)).toBe("jade_ink");
      const storedPrefs = JSON.parse(localStorage.getItem(PREFERENCES_STORAGE_KEY)!) as Record<
        string,
        unknown
      >;
      expect(storedPrefs.bgMode).toBe("image");
      expect(storedPrefs.avatarSurge).toBeUndefined();
      expect(storedPrefs.showMessageBubble).toBeUndefined();

      // 切回 mio_fluid：外置特效与彩色预设全部无损恢复，零 --mio-pack-* 残留
      act(() => useThemeStore.getState().setStyleKitId("mio_fluid"));
      expect(latestEffective!.background.bgMode).toBe("image");
      expect(latestEffective!.inkPackId).toBe("jade_ink");
      expect(latestEffective!.avatarSurge).toBe(true);
      expect(latestEffective!.showMessageBubble).toBe(true);
      expect(rootStyle.getPropertyValue("--mio-accent").trim()).toBe(originalAccent);
      expect(rootStyle.getPropertyValue("--mio-danger").trim()).toBe(originalDanger);
      expect(rootStyle.getPropertyValue("--mio-success").trim()).toBe(originalSuccess);
      expect(collectPackInlineVars(document.documentElement)).toEqual([]);
      expect(view.container.querySelector(".mio-avatar-surge")).not.toBeNull();
      expect(view.container.querySelector(".mio-slot-assistant-bubble")).not.toBeNull();

      view.unmount();
    });
  });

  describe("T15: 双套试金石端到端 OCP 打穿全场景（含暗色 (0,3,0) 引脚、Badge 零泄漏、3 态锁屏与 4 条 DOM 契约）", () => {
    it("dev_brutalist & dev_eink 打穿首页/聊天/外观微调/弹窗/Badge/Button/Send 图标与动态暗色 CSS", async () => {
      const consoleErrSpy = vi.spyOn(console, "error").mockImplementation(() => {});
      const sendRefBefore = AppIcons.Send;

      expect(await setDevStylePacksEnabled(true)).toBe(true);
      expect(areDevStylePacksEnabled()).toBe(true);
      expect(getAllStylePacks().map((p) => p.id)).toEqual(
        expect.arrayContaining(["dev_brutalist", "dev_eink"]),
      );

      // 动态 <style id="mio-dynamic-style-kits"> 必须产出暗色 (0,3,0) 独立规则与零模糊/零阴影引脚
      const dynamicStyleEl = document.getElementById("mio-dynamic-style-kits");
      expect(dynamicStyleEl).not.toBeNull();
      const dynamicCss = dynamicStyleEl!.textContent ?? "";
      expect(dynamicCss).toContain(':root[data-style-kit="dev_brutalist"][data-mode="dark"]');
      expect(dynamicCss).toContain(':root[data-style-kit="dev_eink"][data-mode="dark"]');

      const brutalistRule =
        dynamicCss.match(/:root\[data-style-kit="dev_brutalist"\]\s*\{[^}]*\}/)?.[0] ?? "";
      const einkRule =
        dynamicCss.match(/:root\[data-style-kit="dev_eink"\]\s*\{[^}]*\}/)?.[0] ?? "";
      expect(brutalistRule).toContain("--mio-modal-scrim-backdrop: none;");
      expect(brutalistRule).toContain("--mio-lock-scrim-backdrop: none;");
      expect(einkRule).toContain("--mio-modal-scrim-backdrop: none;");
      expect(einkRule).toContain("--mio-lock-scrim-backdrop: none;");
      expect(einkRule).toContain("--mio-nav-active-shadow: none;");
      expect(dynamicCss).toContain(':root[data-style-kit="mio_fluid"]');
      expect(dynamicCss).toContain(':root[data-style-kit="mio_neumorphism"]');
      expect(dynamicCss).toContain(':root[data-style-kit="mio_liquid_glass"]');

      const overlaysCss = fs.readFileSync(
        path.resolve(__dirname, "../src/designsystem/core/styles/overlays.css"),
        "utf8",
      );
      expect(overlaysCss).toContain("backdrop-filter: var(--mio-modal-scrim-backdrop);");
      expect(buildStyleKitCssRule(resolveStylePack("mio_fluid"))).toContain(
        "--mio-modal-scrim-backdrop: blur(8px);",
      );
      const fluidShellSrc = fs.readFileSync(
        path.resolve(__dirname, "../src/designsystem/packs/fluid/FluidDesktopShell.tsx"),
        "utf8",
      );
      expect(fluidShellSrc).toContain("var(--mio-nav-active-shadow)");

      act(() => useThemeStore.getState().setStyleKitId("dev_brutalist"));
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
            <AppIcons.Send size={18} absoluteStrokeWidth className="custom-send-cls" />
          </span>
          <Button variant="primary">硬框提交</Button>
          <Badge mono tone="outline" pill={false} data-testid="brutalist-outline-badge">
            v2.0
          </Badge>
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
            sessions={[
              { id: "s-brutalist-t15", title: "粗野会话", updatedAt: Date.now(), pinned: false },
            ]}
            activeSessionId="s-brutalist-t15"
            activePage="chat"
            generatingSessions={{}}
            connected={true}
            {...noopSidebarHandlers}
          />
          <TurnProcessStepRow
            entry={sampleTimeline.entries[0]}
            expanded={true}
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

      // 1) Badge 零非法属性透传 + outline/mono 完整保留，Send 图标透传 size 且剥离 absoluteStrokeWidth
      const sendSvg = screen
        .getByTestId("send-icon-host")
        .querySelector<SVGSVGElement>('[data-dev-brutalist-icon="Send"]');
      expect(sendSvg).not.toBeNull();
      expect(sendSvg!.getAttribute("width")).toBe("18");
      expect(sendSvg!.getAttribute("height")).toBe("18");
      expect(sendSvg!.hasAttribute("absoluteStrokeWidth")).toBe(false);

      const outlineBadge = screen.getByTestId("brutalist-outline-badge");
      expect(outlineBadge.getAttribute("data-brutalist-control")).toBe("Badge");
      expect(outlineBadge.className).toContain("font-mono");
      expect(outlineBadge.className).toContain("mio-badge-tone-outline");
      expect(outlineBadge.hasAttribute("mono")).toBe(false);
      expect(outlineBadge.hasAttribute("pill")).toBe(false);
      expect(consoleErrSpy).not.toHaveBeenCalled();

      // 2) Button 非 ghost 禁止叠加 .mio-tactile，按压与 blur 清零正常
      const hardBtn = screen.getByRole("button", { name: "硬框提交" });
      expect(hardBtn.getAttribute("data-brutalist-control")).toBe("Button");
      expect(hardBtn.className).not.toContain("mio-tactile");
      fireEvent.pointerDown(hardBtn);
      expect(hardBtn.getAttribute("data-brutalist-pressed")).toBe("true");
      fireEvent.blur(hardBtn);
      expect(hardBtn.getAttribute("data-brutalist-pressed")).toBe("false");

      // 3) 弹窗 Escape 关闭与首页渲染
      expect(screen.getByRole("dialog").getAttribute("data-brutalist-control")).toBe("ModalDialog");
      fireEvent.keyDown(window, { key: "Escape" });
      expect(onModalClose).toHaveBeenCalledTimes(1);
      expect(screen.getByText("用量与节点总览")).toBeInTheDocument();

      // 4) 聊天主舞台全部 4 槽换骨 + 4 条滚动/输入舱 DOM 契约
      expect(
        view.container.querySelectorAll('[data-testid="dev-brutalist-message-frame"]').length,
      ).toBeGreaterThanOrEqual(2);
      expect(view.container.querySelector('[data-testid="dev-brutalist-composer-chrome"]')).not.toBeNull();
      expect(view.container.querySelector('[data-testid="dev-brutalist-sidebar-frame"]')).not.toBeNull();
      expect(view.container.querySelector('[data-dev-brutalist-process="pill"]')).not.toBeNull();
      expect(view.container.querySelector('[data-dev-brutalist-process="step"]')).not.toBeNull();
      const rows = Array.from(view.container.querySelectorAll<HTMLElement>(".mio-message-row"));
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

      // 5) 外观微调：dev_brutalist 2 项（含 shadow_offset_px=0 联动 press-offset 归零）与 dev_eink 1 项
      fireEvent.click(screen.getByRole("button", { name: /风格参数微调/ }));
      fireEvent.change(screen.getByLabelText("硬边框粗细"), { target: { value: "4" } });
      fireEvent.change(screen.getByLabelText("硬阴影偏移"), { target: { value: "0" } });
      expect(
        document.documentElement.style.getPropertyValue("--mio-pack-brutalist-border-w"),
      ).toBe("4px");
      expect(
        document.documentElement.style.getPropertyValue("--mio-pack-brutalist-press-offset"),
      ).toBe("0px");
      expect(document.documentElement.style.getPropertyValue("--mio-slot-card-shadow")).toBe("none");

      const resetBrutalist = Array.from(
        view.container.querySelector('[data-style-tuning-panel="true"]')!.querySelectorAll("button"),
      ).find((b) => b.textContent?.includes("恢复默认"))!;
      fireEvent.click(resetBrutalist);
      expect(useThemeStore.getState().activeTuning).toEqual({
        border_width_px: 2,
        shadow_offset_px: 4,
      });

      act(() => useThemeStore.getState().setStyleKitId("dev_eink"));
      fireEvent.click(screen.getByRole("switch", { name: "高对比墨水增强" }));
      expect(useThemeStore.getState().activeTuning).toEqual({ contrast_boost: true });

      // 6) 切回 mio_fluid：零 --mio-pack-* 残留、零遮罩/胶囊引脚内联残留且 AppIcons.Send 引用恒等
      act(() => useThemeStore.getState().setStyleKitId("mio_fluid"));
      expect(AppIcons.Send).toBe(sendRefBefore);
      expect(
        screen.getByTestId("send-icon-host").querySelector('[data-dev-brutalist-icon="Send"]'),
      ).toBeNull();
      expect(collectPackInlineVars(document.documentElement)).toEqual([]);
      expect(document.documentElement.style.getPropertyValue("--mio-modal-scrim-backdrop")).toBe("");
      expect(document.documentElement.style.getPropertyValue("--mio-lock-scrim-backdrop")).toBe("");
      expect(document.documentElement.style.getPropertyValue("--mio-nav-active-shadow")).toBe("");

      view.unmount();
    });

    it("M1: MessageTimeline 在移动端 [data-mobile-shell-host] 下优先消费容器覆写的 --mio-top-bar-inset: 0px", () => {
      act(() => useThemeStore.getState().setStyleKitId("mio_liquid_glass"));
      document.documentElement.style.setProperty("--mio-top-bar-inset", "52px");
      const origGetComputedStyle = window.getComputedStyle.bind(window);
      const getComputedSpy = vi.spyOn(window, "getComputedStyle").mockImplementation((el) => {
        if (el instanceof HTMLElement && el.closest("[data-mobile-shell-host]")) {
          const base = origGetComputedStyle(el);
          return new Proxy(base, {
            get(target, prop, receiver) {
              if (prop === "getPropertyValue") {
                return (name: string) => (name === "--mio-top-bar-inset" ? "0px" : target.getPropertyValue(name));
              }
              return Reflect.get(target, prop, receiver);
            },
          });
        }
        return origGetComputedStyle(el);
      });

      const scrollRef = { current: null as HTMLDivElement | null };
      const mobileTimelineView = render(
        <ShellFrameHost activePage="chat" onSelectPage={() => {}} fluid={computeWindowFluid(390)}>
          <MessageTimeline
            sessionId="s-mobile-inset"
            messages={[makeMsg("m-u1", "User", "移动端顶栏内边距")]}
            models={[]}
            versions={{}}
            liveReply={null}
            loading={false}
            autoFollow={true}
            scrollElementRef={scrollRef}
            {...noopTimelineHandlers}
          />
        </ShellFrameHost>,
      );

      expect(scrollRef.current).not.toBeNull();
      expect(getComputedSpy.mock.calls.some(([arg]) => arg === scrollRef.current)).toBe(true);
      mobileTimelineView.unmount();
    });

    it("dev_brutalist 打穿桌面壳、移动壳（390px + hideBottomNav）与 AuthLockGate 锁屏三态（locked / setup_required / totp_required）", async () => {
      const user = userEvent.setup();
      await setDevStylePacksEnabled(true);
      act(() => useThemeStore.getState().setStyleKitId("dev_brutalist"));

      // 1) 桌面壳 + 移动壳（390px）
      const shellView = render(
        <ShellFrameHost activePage="chat" onSelectPage={() => {}} fluid={computeWindowFluid(1440)}>
          <div>桌面内容</div>
        </ShellFrameHost>,
      );
      expect(screen.getByTestId("dev-brutalist-desktop-shell")).toBeInTheDocument();
      expect(shellView.container.querySelectorAll("[data-tauri-drag-region]")).toHaveLength(0);

      shellView.rerender(
        <ShellFrameHost activePage="chat" onSelectPage={() => {}} fluid={computeWindowFluid(390)}>
          <div data-chat-composer="true">
            <textarea aria-label="粗野移动输入" />
          </div>
          <button type="button">移出焦点</button>
        </ShellFrameHost>,
      );
      const mobileShell = screen.getByTestId("dev-brutalist-mobile-shell");
      const mobileHost = mobileShell.closest("[data-mobile-shell-host]") as HTMLElement | null;
      expect(mobileHost?.style.getPropertyValue("--mio-top-bar-inset")).toBe("0px");
      act(() => screen.getByLabelText("粗野移动输入").focus());
      expect(mobileShell.getAttribute("data-hide-bottom-nav")).toBe("true");
      act(() => screen.getByRole("button", { name: "移出焦点" }).focus());
      await waitFor(() => expect(mobileShell.getAttribute("data-hide-bottom-nav")).toBe("false"));
      shellView.unmount();

      // 2) AuthLockGate 三态：setup_required / locked / totp_required
      vi.mocked(isBrowserWebRuntime).mockReturnValue(true);

      vi.mocked(fetchWebAuthStatus).mockResolvedValueOnce({
        ...LOCKED_STATUS,
        setupRequired: true,
        requiresSetupCode: true,
      });
      const setupView = render(
        <AuthLockGate>
          <div>OOBE</div>
        </AuthLockGate>,
      );
      const setupShell = await screen.findByTestId("dev-brutalist-lockscreen");
      expect(setupShell.getAttribute("data-lock-phase")).toBe("setup_required");
      expect(await screen.findByTestId("auth-oobe-modal")).toBeInTheDocument();
      setupView.unmount();

      useWebAuthStore.setState({ phase: "idle", status: null, error: null, submitting: false });
      vi.mocked(fetchWebAuthStatus).mockResolvedValueOnce({ ...LOCKED_STATUS, totpEnabled: true });
      vi.mocked(loginWebSession).mockResolvedValueOnce({
        ok: true,
        statusCode: 200,
        requiresTotp: true,
        challengeToken: "chal-d7-totp",
        username: "mine",
      });
      const lockView = render(
        <AuthLockGate>
          <div>Unlocked</div>
        </AuthLockGate>,
      );
      const lockShell = await screen.findByTestId("dev-brutalist-lockscreen");
      expect(lockShell.getAttribute("data-lock-phase")).toBe("locked");
      const cardSection = lockShell.querySelector("section");
      expect(cardSection?.className).toContain("my-auto");
      expect(cardSection?.className).toContain("shrink-0");
      expect(cardSection?.className).toContain(Z_CLASS.content);
      const chromeSrc = fs.readFileSync(
        path.resolve(__dirname, "../src/designsystem/packs/dev/brutalistChrome.tsx"),
        "utf8",
      );
      expect(chromeSrc).not.toMatch(/\bz-\d+\b/);

      await user.click(screen.getByTestId("lock-open-login-btn"));
      expect(await screen.findByTestId("auth-login-modal")).toBeInTheDocument();
      await user.type(screen.getByLabelText("用户名"), "mine");
      await user.type(screen.getByLabelText("密码"), "StrongPass!2026");
      await user.click(screen.getByRole("button", { name: "确认登录" }));

      await waitFor(() => {
        expect(screen.getByTestId("dev-brutalist-lockscreen").getAttribute("data-lock-phase")).toBe(
          "totp_required",
        );
      });
      expect(await screen.findByTestId("auth-totp-modal")).toBeInTheDocument();
      lockView.unmount();
      vi.mocked(isBrowserWebRuntime).mockReturnValue(false);
    });
  });
});
