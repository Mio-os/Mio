import fs from "node:fs";
import path from "node:path";
import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  AppIcons,
  applyResolvedStylePackToDocument,
  Button,
  ButtonLabel,
  getColorCatalogFacade,
  IconButton,
  InteractiveSurfaceCard,
  registerStylePack,
  resolveStylePack,
  setDevStylePacksEnabled,
  unregisterStylePack,
  type StylePack,
  type SurfaceTag,
} from "@/designsystem";
import { LiveFlowCard } from "@/features/chat/views/LiveFlowCard";
import { AuthLockGate } from "@/shell/AuthLockGate";
import {
  LoginChallengeModal,
  OobeSetupModal,
  TotpChallengeModal,
} from "@/shell/AuthLockPanels";
import { usePreferencesStore } from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";
import { useWebAuthStore } from "@/store/webAuthStore";
// @ts-expect-error ESM 门禁扫描脚本无 .d.ts 声明
import { scanStylePurityForFile } from "../scripts/stylePurityScanner.mjs";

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

const SRC_ROOT = path.resolve(__dirname, "../src");
const COMP_DIR = path.join(SRC_ROOT, "designsystem", "components");

const LOCKED_STATUS = {
  authRequired: true,
  authenticated: false,
  setupRequired: false,
  requiresSetupCode: false,
  totpEnabled: false,
  adminUsername: null,
  principalKind: null,
  nodeId: "node-d2-test",
  nodeName: "D2 Test Node",
  displayName: "Mio Dev",
  hasAvatar: false,
  avatarUrl: null,
  lockWallpaper: null,
  webMode: true,
};

function walkTsFiles(dir: string): string[] {
  const out: string[] = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) out.push(...walkTsFiles(full));
    else if (/\.(?:ts|tsx)$/.test(entry.name) && !entry.name.endsWith(".d.ts")) out.push(full);
  }
  return out;
}

function makeCustomPack(overrides: Partial<StylePack> & { id: string }): StylePack {
  const base = resolveStylePack("mio_fluid");
  return {
    ...base,
    label: overrides.label ?? overrides.id,
    description: overrides.description ?? "Task D2 custom pack",
    ...overrides,
  };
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

describe("Task D2 (T04 / T05 / T06): Surface-as-button 封堵、ButtonLabel 插槽、AuthLock ModalDialog 与阴影模糊引脚", () => {
  const registeredIds: string[] = [];

  function registerTempPack(pack: StylePack) {
    registeredIds.push(pack.id);
    registerStylePack(pack);
  }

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
    while (registeredIds.length > 0) {
      unregisterStylePack(registeredIds.pop()!);
    }
    await setDevStylePacksEnabled(false);
    localStorage.clear();
    usePreferencesStore.getState().resetDefaults();
    useThemeStore.getState().reloadFromStorage();
    vi.restoreAllMocks();
  });

  it("T05: Button/IconButton surfaceSlot+opaque、ButtonLabel 插槽派发、InteractiveSurfaceCard 与 Surface 封堵 as=button", () => {
    // 1) Button & IconButton 默认实现消费 surfaceSlot="pill"|"float" + opaque
    const onSurfaceBtnClick = vi.fn();
    const onSurfaceIconClick = vi.fn();

    const baseView = render(
      <div>
        <Button surfaceSlot="pill" opaque pill onClick={onSurfaceBtnClick}>
          材质胶囊按钮
        </Button>
        <Button surfaceSlot="dialogSurface" onClick={onSurfaceBtnClick}>
          悬浮材质按钮
        </Button>
        <IconButton label="材质圆钮" surfaceSlot="pill" opaque shape="circle" onClick={onSurfaceIconClick}>
          x
        </IconButton>
        <IconButton label="悬浮圆钮" surfaceSlot="dialogSurface" shape="circle" onClick={onSurfaceIconClick}>
          y
        </IconButton>
        <ButtonLabel data-testid="default-btn-label" variant="secondary">
          上传文件
          <input type="file" className="hidden" />
        </ButtonLabel>
      </div>,
    );

    const pillBtn = screen.getByRole("button", { name: "材质胶囊按钮" });
    expect(pillBtn.className).toContain("mio-slot-pill");
    expect(pillBtn.className).toContain("mio-surface-opaque");
    expect(pillBtn.className).toContain("mio-tactile");
    expect(pillBtn.className).not.toContain("mio-btn-secondary");
    expect(pillBtn.getAttribute("data-surface-opaque")).toBe("true");
    fireEvent.click(pillBtn);
    expect(onSurfaceBtnClick).toHaveBeenCalledTimes(1);

    const floatBtn = screen.getByRole("button", { name: "悬浮材质按钮" });
    expect(floatBtn.className).toContain("mio-slot-dialog-surface");
    expect(floatBtn.className).not.toContain("mio-surface-opaque");
    expect(floatBtn.className).not.toContain("mio-btn-secondary");

    const pillIcon = screen.getByRole("button", { name: "材质圆钮" });
    expect(pillIcon.className).toContain("mio-slot-pill");
    expect(pillIcon.className).toContain("mio-surface-opaque");
    expect(pillIcon.getAttribute("data-surface-opaque")).toBe("true");
    fireEvent.click(pillIcon);
    expect(onSurfaceIconClick).toHaveBeenCalledTimes(1);

    const floatIcon = screen.getByRole("button", { name: "悬浮圆钮" });
    expect(floatIcon.className).toContain("mio-slot-dialog-surface");
    expect(floatIcon.className).not.toContain("mio-surface-opaque");

    const defLabel = screen.getByTestId("default-btn-label");
    expect(defLabel.tagName).toBe("LABEL");
    expect(defLabel.querySelector('input[type="file"]')).not.toBeNull();
    baseView.unmount();

    // 2) StylePack.controls 派发 Button / IconButton / ButtonLabel（透传 surfaceSlot/opaque 且保留 <label>）
    const baseFluidControls = resolveStylePack("mio_fluid").controls;
    const customSlotPack = makeCustomPack({
      id: "custom_t05_controls_pack",
      controls: {
        ...baseFluidControls,
        Button: ({ surfaceSlot, opaque, children }) => (
          <button
            type="button"
            data-custom-surface-slot={surfaceSlot ?? ""}
            data-custom-opaque={String(Boolean(opaque))}
            data-custom-control="Button"
          >
            {children}
          </button>
        ),
        IconButton: ({ label, surfaceSlot, opaque, children }) => (
          <button
            type="button"
            aria-label={label}
            data-custom-surface-slot={surfaceSlot ?? ""}
            data-custom-opaque={String(Boolean(opaque))}
            data-custom-control="IconButton"
          >
            {children}
          </button>
        ),
        ButtonLabel: ({
          children,
          variant: _v,
          size: _s,
          pill: _p,
          pressFeedback: _pf,
          surfaceSlot: _ss,
          opaque: _o,
          ...rest
        }) => (
          <label data-custom-control="ButtonLabel" {...rest}>
            {children}
          </label>
        ),
      },
    });
    registerTempPack(customSlotPack);
    act(() => activatePack(customSlotPack));

    const overrideView = render(
      <div>
        <Button surfaceSlot="pill" opaque>派发胶囊</Button>
        <IconButton label="派发圆钮" surfaceSlot="dialogSurface" opaque>i</IconButton>
        <ButtonLabel data-testid="override-btn-label">
          选择文件
          <input type="file" className="hidden" />
        </ButtonLabel>
      </div>,
    );
    const ovBtn = screen.getByRole("button", { name: "派发胶囊" });
    expect(ovBtn.getAttribute("data-custom-control")).toBe("Button");
    expect(ovBtn.getAttribute("data-custom-surface-slot")).toBe("pill");
    expect(ovBtn.getAttribute("data-custom-opaque")).toBe("true");

    const ovIcon = screen.getByRole("button", { name: "派发圆钮" });
    expect(ovIcon.getAttribute("data-custom-control")).toBe("IconButton");
    expect(ovIcon.getAttribute("data-custom-surface-slot")).toBe("dialogSurface");
    expect(ovIcon.getAttribute("data-custom-opaque")).toBe("true");

    const ovLabel = screen.getByTestId("override-btn-label");
    expect(ovLabel.tagName).toBe("LABEL");
    expect(ovLabel.getAttribute("data-custom-control")).toBe("ButtonLabel");
    expect(ovLabel.querySelector('input[type="file"]')).not.toBeNull();
    overrideView.unmount();

    // 3) InteractiveSurfaceCard 渲染原生 <button type="button"> + 槽位 + 圆角 + 触感 + 点击
    const onCardClick = vi.fn();
    const cardView = render(
      <InteractiveSurfaceCard slot="controlInset" radius="lg" pressFeedback="tactile" onClick={onCardClick}>
        <span>卡片标题</span>
      </InteractiveSurfaceCard>,
    );
    const cardBtn = screen.getByRole("button", { name: "卡片标题" });
    expect(cardBtn.tagName).toBe("BUTTON");
    expect(cardBtn.getAttribute("type")).toBe("button");
    expect(cardBtn.className).toContain("mio-slot-control-inset");
    expect(cardBtn.className).toContain("rounded-mio-lg");
    expect(cardBtn.className).toContain("mio-tactile");
    expect(cardBtn.className).toContain("cursor-pointer");
    fireEvent.click(cardBtn);
    expect(onCardClick).toHaveBeenCalledTimes(1);
    cardView.unmount();

    // 4) Surface.tsx 永久移除 SurfaceTag 中的 "button"（tsc 编译期强拒 + 全仓 0 处 <Surface as="button">）
    // @ts-expect-error SurfaceTag 永久禁止 "button"
    const invalidSurfaceTag: SurfaceTag = "button";
    expect(invalidSurfaceTag).toBe("button");

    const surfaceSrc = fs.readFileSync(path.join(COMP_DIR, "Surface.tsx"), "utf8");
    const tagUnion = surfaceSrc.match(/export type SurfaceTag\s*=[\s\S]*?;/)?.[0] ?? "";
    expect(tagUnion).not.toContain('"button"');
    expect(tagUnion).not.toContain("'button'");

    const remainingSurfaceButtons: string[] = [];
    for (const file of walkTsFiles(SRC_ROOT)) {
      const rel = path.relative(SRC_ROOT, file).replace(/\\/g, "/");
      const hits = scanStylePurityForFile(rel, fs.readFileSync(file, "utf8")) as string[];
      remainingSurfaceButtons.push(...hits.filter((h) => h.includes("[surface-as-button]")));
    }
    expect(remainingSurfaceButtons, '全仓不得残留 <Surface as="button">').toEqual([]);
  });

  it("T04: 默认 mio_fluid 锁屏下 OobeSetupModal 内联不遮挡 lock-theme-toggle 且禁 Esc，LoginChallengeModal 走单层 ModalDialog 且 Esc 单次关闭", async () => {
    const user = userEvent.setup();
    vi.mocked(isBrowserWebRuntime).mockReturnValue(true);
    vi.mocked(fetchWebAuthStatus).mockResolvedValueOnce({
      ...LOCKED_STATUS,
      setupRequired: true,
      requiresSetupCode: false,
    });

    const oobeView = render(
      <AuthLockGate>
        <div>Unlocked</div>
      </AuthLockGate>,
    );
    const oobeDialog = await screen.findByTestId("auth-oobe-modal");
    expect(oobeDialog.getAttribute("role")).toBe("dialog");
    expect(screen.getAllByRole("dialog")).toHaveLength(1);
    expect(document.querySelector(".mio-modal-backdrop")).toBeNull();
    const toggleBtn = screen.getByTestId("lock-theme-toggle");
    expect(toggleBtn).toBeInTheDocument();
    await user.click(toggleBtn);
    fireEvent.keyDown(window, { key: "Escape" });
    expect(screen.getByTestId("auth-oobe-modal")).toBeInTheDocument();
    oobeView.unmount();

    // locked -> 点击登录 -> 弹出唯一 role="dialog" 的 ModalDialog -> 按 Escape 精准关闭一次
    useWebAuthStore.setState({ phase: "idle", status: null, error: null, submitting: false });
    vi.mocked(fetchWebAuthStatus).mockResolvedValueOnce(LOCKED_STATUS);
    const lockedView = render(
      <AuthLockGate>
        <div>Unlocked</div>
      </AuthLockGate>,
    );
    await user.click(await screen.findByTestId("lock-open-login-btn"));
    const loginDialog = await screen.findByTestId("auth-login-modal");
    expect(loginDialog.getAttribute("role")).toBe("dialog");
    expect(screen.getAllByRole("dialog")).toHaveLength(1);
    const backdrop = document.querySelector(".mio-modal-backdrop");
    expect(backdrop).not.toBeNull();
    expect(backdrop!.getAttribute("role")).toBeNull();

    fireEvent.keyDown(window, { key: "Escape" });
    await waitFor(() => {
      expect(screen.queryByTestId("auth-login-modal")).toBeNull();
    });
    lockedView.unmount();
  });

  it("T04 + T05 + T06: dev_brutalist 锁屏 3 面板统一经 BrutalistModalDialog（无嵌套 dialog/OOBE inline 禁 Esc/Login submitting 禁关）、BrutalistButtonLabel 与 dev_eink/dev_brutalist 10 项阴影模糊引脚清零", async () => {
    const user = userEvent.setup();
    await setDevStylePacksEnabled(true);

    // T06: dev_eink 与 dev_brutalist 的 controlPins 覆盖全部阴影/模糊/变形/色卡灰阶/实况光晕引脚且安全编译进动态样式表
    const einkPack = resolveStylePack("dev_eink");
    const brutalistPack = resolveStylePack("dev_brutalist");
    const zeroedPins = [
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
      "--mio-swatch-deck-card-shadow",
      "--mio-swatch-deck-pill-shadow",
      "--mio-swatch-deck-pill-front-shadow",
      "--mio-swatch-deck-dot-shadow",
      "--mio-swatch-deck-wordmark-shadow",
      "--mio-swatch-deck-wordmark-active-shadow",
    ] as const;
    for (const pin of zeroedPins) {
      const expectedEink = pin === "--mio-lock-orb-blur" ? "0px" : "none";
      expect(einkPack.controlPins?.[pin], `dev_eink 缺少或误设 ${pin}`).toBe(expectedEink);
      expect(brutalistPack.controlPins?.[pin], `dev_brutalist 缺少 ${pin}`).toBeDefined();
    }
    expect(einkPack.controlPins?.["--mio-swatch-deck-filter"]).toBe("grayscale(1)");
    expect(brutalistPack.controlPins?.["--mio-lock-orb-blur"]).toBe("0px");
    expect(brutalistPack.controlPins?.["--mio-lock-capsule-recessed-filter"]).toBe("none");
    expect(brutalistPack.controlPins?.["--mio-lock-capsule-recessed-transform"]).toBe("none");
    expect(brutalistPack.controlPins?.["--mio-lock-avatar-shadow"]).toBe("none");
    expect(brutalistPack.controlPins?.["--mio-swatch-deck-card-shadow"]).toBe(
      "var(--mio-pack-brutalist-shadow)",
    );
    expect(brutalistPack.controlPins?.["--mio-swatch-deck-pill-shadow"]).toBe("none");
    expect(brutalistPack.controlPins?.["--mio-swatch-deck-pill-front-shadow"]).toBe("none");

    const lightInput = getColorCatalogFacade().resolveBaseColorInput(
      "claude",
      false,
      null,
      "tonal_spot",
      "standard",
    );
    expect(einkPack.resolveColors(lightInput, {}).flow.pinGlow).toMatch(/^#[0-9A-Fa-f]{6}$/);
    expect(brutalistPack.resolveColors(lightInput, {}).flow.pinGlow).toMatch(/^#[0-9A-Fa-f]{6}$/);

    const dynamicCss = document.getElementById("mio-dynamic-style-kits")?.textContent ?? "";
    const einkRule =
      dynamicCss.match(/:root\[data-style-kit="dev_eink"\]\s*\{[^}]*\}/)?.[0] ?? "";
    expect(einkRule).toContain("--mio-select-surface-shadow: none;");
    expect(einkRule).toContain("--mio-btn-danger-solid-shadow: none;");
    expect(einkRule).toContain("--mio-lock-orb-blur: 0px;");
    expect(einkRule).toContain("--mio-lock-capsule-shadow: none;");
    expect(einkRule).toContain("--mio-lock-modal-shadow: none;");
    expect(einkRule).toContain("--mio-swatch-deck-filter: grayscale(1);");
    expect(einkRule).toContain("--mio-swatch-deck-card-shadow: none;");
    expect(einkRule).toContain("--mio-swatch-deck-pill-shadow: none;");
    expect(einkRule).toContain("--mio-swatch-deck-pill-front-shadow: none;");

    const brutalistRule =
      dynamicCss.match(/:root\[data-style-kit="dev_brutalist"\]\s*\{[^}]*\}/)?.[0] ?? "";
    expect(brutalistRule).toContain(
      "--mio-swatch-deck-card-shadow: var(--mio-pack-brutalist-shadow);",
    );

    // LiveFlowCard 活跃引脚消费纯色引脚 --mio-flow-pin-glow 并在下游组合 0 0 8px var(--mio-flow-pin-glow)
    const flowView = render(
      <LiveFlowCard
        card={{
          id: "llm",
          kind: "standard",
          title: "模型推理",
          subtitle: "LLM",
          Icon: AppIcons.Thinking,
          moduleIds: ["llm"],
          x: 0,
          y: 0,
          width: 240,
          height: 160,
          activeCount: 1,
          waitCount: 0,
          errorCount: 0,
          totalHits: 2,
          pins: [
            {
              id: "pin-active",
              label: "推流输出",
              side: "left",
              offsetY: 64,
              tone: "active",
              active: true,
              moduleId: "llm",
            },
            {
              id: "pin-idle",
              label: "空闲端口",
              side: "left",
              offsetY: 96,
              tone: "muted",
              active: false,
              moduleId: "llm",
            },
          ],
        }}
        related
        selection={null}
        contextBreakdown={{}}
        totalContextBytes={0}
        onSelect={vi.fn()}
        onOpenSubagent={vi.fn()}
      />,
    );
    const activePinBtn = screen.getByRole("button", { name: "推流输出" });
    const activeDot = activePinBtn.querySelector("span > span") as HTMLElement;
    expect(activeDot.style.boxShadow).toBe("0 0 8px var(--mio-flow-pin-glow)");
    expect(activeDot.style.color).toBe("var(--mio-flow-active)");
    const idlePinBtn = screen.getByRole("button", { name: "空闲端口" });
    const idleDot = idlePinBtn.querySelector("span > span") as HTMLElement;
    expect(idleDot.style.boxShadow).toBe("none");
    flowView.unmount();

    act(() => useThemeStore.getState().setStyleKitId("dev_brutalist"));

    // T05: dev_brutalist 下 ButtonLabel 经 BrutalistButtonLabel 渲染且保留 <label> 语义
    const labelView = render(
      <ButtonLabel data-testid="brutalist-upload-label" variant="secondary">
        上传附件
        <input type="file" className="hidden" />
      </ButtonLabel>,
    );
    const labelEl = screen.getByTestId("brutalist-upload-label");
    expect(labelEl.tagName).toBe("LABEL");
    expect(labelEl.getAttribute("data-brutalist-control")).toBe("ButtonLabel");
    expect(labelEl.className).toContain("rounded-none");
    expect(labelEl.querySelector('input[type="file"]')).not.toBeNull();
    labelView.unmount();

    // T04a: AuthLockGate + dev_brutalist 下 OOBE 为 inline（无 .mio-modal-backdrop 遮挡明暗切换键，仅 1 个 dialog，按 Esc 不关）
    vi.mocked(isBrowserWebRuntime).mockReturnValue(true);
    vi.mocked(fetchWebAuthStatus).mockResolvedValueOnce({
      ...LOCKED_STATUS,
      setupRequired: true,
      requiresSetupCode: false,
    });
    const oobeGateView = render(
      <AuthLockGate>
        <div>Unlocked</div>
      </AuthLockGate>,
    );
    const oobeDialog = await screen.findByTestId("auth-oobe-modal");
    expect(oobeDialog.getAttribute("data-brutalist-control")).toBe("ModalDialog");
    expect(oobeDialog.getAttribute("role")).toBe("dialog");
    expect(oobeDialog.getAttribute("aria-modal")).toBe("true");
    expect(oobeDialog.getAttribute("aria-labelledby")).toBe("mio-oobe-title");
    expect(screen.getAllByRole("dialog")).toHaveLength(1);
    expect(document.querySelector(".mio-modal-backdrop")).toBeNull();

    const themeToggle = screen.getByTestId("lock-theme-toggle");
    expect(useThemeStore.getState().resolvedMode).toBe("light");
    await user.click(themeToggle);
    expect(useThemeStore.getState().resolvedMode).toBe("dark");

    fireEvent.keyDown(window, { key: "Escape" });
    expect(screen.getByTestId("auth-oobe-modal")).toBeInTheDocument();
    oobeGateView.unmount();

    // T04b: LoginChallengeModal 在 dev_brutalist 下走 BrutalistModalDialog（仅 1 个 dialog），submitting=true 禁关、false 仅关 1 次
    const onLoginClose = vi.fn();
    const loginProps = {
      displayName: "Mio Dev",
      nodeName: "Node",
      avatarSrc: null,
      username: "mine",
      password: "secret",
      showPassword: false,
      remember: true,
      submitting: true,
      lockedOut: false,
      retryAfterSeconds: 0,
      activeError: null,
      shaking: false,
      onUsernameChange: vi.fn(),
      onPasswordChange: vi.fn(),
      onToggleShowPassword: vi.fn(),
      onRememberChange: vi.fn(),
      onClose: onLoginClose,
      onSubmit: vi.fn((e) => e.preventDefault()),
    };
    const loginView = render(<LoginChallengeModal {...loginProps} />);
    const loginDialog = screen.getByTestId("auth-login-modal");
    expect(loginDialog.getAttribute("data-brutalist-control")).toBe("ModalDialog");
    expect(loginDialog.getAttribute("role")).toBe("dialog");
    expect(loginDialog.getAttribute("aria-labelledby")).toBe("mio-login-title");
    expect(screen.getAllByRole("dialog")).toHaveLength(1);

    // submitting=true 时 Escape 与点击遮罩均不得关闭
    fireEvent.keyDown(window, { key: "Escape" });
    const loginBackdrop = loginDialog.parentElement as HTMLElement;
    fireEvent.pointerDown(loginBackdrop);
    fireEvent.mouseDown(loginBackdrop);
    fireEvent.click(loginBackdrop);
    expect(onLoginClose).not.toHaveBeenCalled();

    // submitting=false 时 Escape 与点击遮罩各触发关闭 1 次
    loginView.rerender(<LoginChallengeModal {...loginProps} submitting={false} />);
    fireEvent.keyDown(window, { key: "Escape" });
    expect(onLoginClose).toHaveBeenCalledTimes(1);
    fireEvent.pointerDown(loginBackdrop);
    fireEvent.mouseDown(loginBackdrop);
    fireEvent.click(loginBackdrop);
    expect(onLoginClose).toHaveBeenCalledTimes(2);
    loginView.unmount();

    // T04c: TotpChallengeModal 与 OobeSetupModal 直接渲染同样走 BrutalistModalDialog 且 inline 零嵌套 dialog
    const onTotpCancel = vi.fn();
    const totpProps = {
      nodeName: "Node",
      code: "123456",
      submitting: true,
      lockedOut: false,
      retryAfterSeconds: 0,
      activeError: null,
      shaking: true,
      onCodeChange: vi.fn(),
      onCancel: onTotpCancel,
      onSubmit: vi.fn((e) => e.preventDefault()),
    };
    const totpView = render(<TotpChallengeModal {...totpProps} />);
    const totpDialog = screen.getByTestId("auth-totp-modal");
    expect(totpDialog.getAttribute("data-brutalist-control")).toBe("ModalDialog");
    expect(totpDialog.getAttribute("role")).toBe("dialog");
    expect(totpDialog.getAttribute("aria-labelledby")).toBe("mio-totp-title");
    expect(totpDialog.className).toContain("mio-lock-shake");
    expect(screen.getAllByRole("dialog")).toHaveLength(1);
    expect(document.querySelector(".mio-modal-backdrop")).toBeNull();
    fireEvent.keyDown(window, { key: "Escape" });
    expect(onTotpCancel).not.toHaveBeenCalled();

    totpView.rerender(<TotpChallengeModal {...totpProps} submitting={false} />);
    fireEvent.keyDown(window, { key: "Escape" });
    expect(onTotpCancel).toHaveBeenCalledTimes(1);
    totpView.unmount();

    // OobeSetupModal shaking 透传至 panelClassName
    const oobeUnit = render(
      <OobeSetupModal
        nodeName="Node"
        requiresSetupCode={false}
        username=""
        password=""
        confirmPassword=""
        setupCode=""
        showPassword={false}
        remember={true}
        submitting={false}
        lockedOut={false}
        retryAfterSeconds={0}
        activeError={null}
        shaking={true}
        onUsernameChange={vi.fn()}
        onPasswordChange={vi.fn()}
        onConfirmPasswordChange={vi.fn()}
        onSetupCodeChange={vi.fn()}
        onToggleShowPassword={vi.fn()}
        onRememberChange={vi.fn()}
        onSubmit={vi.fn((e) => e.preventDefault())}
      />,
    );
    expect(screen.getByTestId("auth-oobe-modal").className).toContain("mio-lock-shake");
    oobeUnit.unmount();
  });
});
