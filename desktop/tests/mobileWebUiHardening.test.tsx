import fs from "node:fs";
import path from "node:path";
import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { ModelInfo } from "@/api/types";
import {
  Button,
  hasActiveEscapeLayer,
  ListRow,
  MasterDetailLayout,
  ModalDialog,
  Popover,
  Select,
  SettingsCreateActionProvider,
  SwitchRow,
  Z_LAYER,
} from "@/designsystem";
import { ComposerBar } from "@/features/chat/composer/ComposerBar";
import { ChatStatusStrip } from "@/features/chat/composer/ChatStatusStrip";
import { ChatSidebar } from "@/features/chat/sidebar/ChatSidebar";
import { FollowState } from "@/features/chat/timeline/chatScrollEngine";
import { MessageStatsLine } from "@/features/chat/timeline/MessageStatsLine";
import { PetBehaviorEngine } from "@/features/pets/core/petBehaviorEngine";
import { computePetPopupPlacement } from "@/features/pets/PetQuickPanels";
import { PetCanvasStage } from "@/features/pets/PetCanvasStage";
import { PetsPage } from "@/features/pets/PetsPage";
import { copyTextToClipboard, ModelCapsule } from "@/shared";
import { ShellFrameHost } from "@/shell/ShellFrameHost";
import { computeWindowFluid } from "@/shell/useWindowTier";
import { SettingsPage } from "@/shell/SettingsPage";
import { SettingsTreeNav } from "@/shell/SettingsTreeNav";
import { useNavStore } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePetStore } from "@/store/petStore";

const ORIGINAL_MATCH_MEDIA = window.matchMedia;
const INITIAL_PET_STORE_STATE = usePetStore.getState();

function mockMatchMedia(rules: Record<string, boolean>) {
  Object.defineProperty(window, "matchMedia", {
    configurable: true,
    writable: true,
    value: vi.fn((query: string) => ({
      matches: Boolean(rules[query]),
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

const SAMPLE_MODELS: ModelInfo[] = [
  {
    id: "m-claude",
    wireId: "claude-sonnet-4",
    name: "Claude Sonnet 4",
    providerId: "p-anth",
    providerName: "Anthropic",
    type: "CHAT",
  },
];

describe("移动端 Web UI 深度加固与无模型占位图标回归测试", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    mockMatchMedia({});
    useNavStore.setState({
      activePage: "settings",
      settingsSection: "preferences",
      settingsSubTab: null,
    });
    useNodeStore.setState({
      client: null,
      activeNodeId: "node-mobile-test",
      serverInfo: null,
      status: "disconnected",
    });
  });

  afterEach(() => {
    usePetStore.setState(INITIAL_PET_STORE_STATE, true);
    Object.defineProperty(window, "matchMedia", {
      configurable: true,
      writable: true,
      value: ORIGINAL_MATCH_MEDIA,
    });
  });

  it("未选择模型时 ComposerBar 与 ModelCapsule 显示提供商模型图标（AppIcons.Model），绝不显示字母 M", () => {
    render(
      <div>
        <ComposerBar
          models={SAMPLE_MODELS}
          selectedModelId=""
          generating={false}
          disabled={false}
          onSelectModel={vi.fn()}
          onSend={vi.fn().mockResolvedValue(undefined)}
          onStop={vi.fn().mockResolvedValue(undefined)}
        />
        <ModelCapsule modelName={null} noneText="未选择模型" />
      </div>,
    );

    const trigger = screen.getByRole("button", { name: "选择模型" });
    expect(trigger).toHaveAttribute("data-model-trigger-mode", "unselected-icon");
    expect(trigger.querySelector("svg")).not.toBeNull();
    expect(trigger.textContent?.trim()).toBe("");
    expect(trigger.querySelector("[data-model-icon-fallback]")).toBeNull();

    const capsuleText = screen.getByText("未选择模型");
    expect(capsuleText.parentElement?.querySelector("svg")).not.toBeNull();
  });

  it("移动端设置抽屉点 + 展开折叠分组不自动跳首项、不关闭抽屉，且重开保留展开记忆", () => {
    mockMatchMedia({ "(max-width: 767px)": true });
    render(<SettingsPage onConnect={vi.fn()} viewportWidth={390} />);

    fireEvent.click(screen.getByRole("button", { name: "展开设置目录" }));
    const drawer = screen.getByTestId("mobile-settings-drawer");
    expect(drawer).toBeInTheDocument();

    const serviceGroupBtn = within(drawer).getByRole("button", { name: "服务配置" });
    expect(serviceGroupBtn).toHaveAttribute("aria-expanded", "false");
    fireEvent.click(serviceGroupBtn);

    // 展开后抽屉依然开启、当前页仍停留在偏好设置，用户可自由选择二级子项
    expect(screen.getByTestId("mobile-settings-drawer")).toBeInTheDocument();
    expect(serviceGroupBtn).toHaveAttribute("aria-expanded", "true");
    expect(useNavStore.getState().settingsSection).toBe("preferences");

    // 关闭并重开抽屉后，刚才展开的「服务配置」分组仍保持展开
    fireEvent.click(within(drawer).getByRole("button", { name: "关闭设置目录" }));
    expect(screen.queryByTestId("mobile-settings-drawer")).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "展开设置目录" }));
    const reopenedDrawer = screen.getByTestId("mobile-settings-drawer");
    expect(within(reopenedDrawer).getByRole("button", { name: "服务配置" })).toHaveAttribute(
      "aria-expanded",
      "true",
    );

    // 真正点击二级子页后才跳转并关闭抽屉
    fireEvent.click(within(reopenedDrawer).getByRole("button", { name: "提供商" }));
    expect(useNavStore.getState().settingsSection).toBe("providers");
    expect(screen.queryByTestId("mobile-settings-drawer")).not.toBeInTheDocument();
  });

  it("桌面端 SettingsTreeNav 默认 autoSelectFirstOnExpand=true 仍保持点折叠分组自动预览首项", () => {
    const onSelect = vi.fn();
    render(<SettingsTreeNav activeSection="preferences" onSelectSection={onSelect} />);
    fireEvent.click(screen.getByRole("button", { name: "服务配置" }));
    expect(onSelect).toHaveBeenCalledWith("nodes");
  });

  it("MasterDetailLayout 移动端 drill 模式不劫持列表行尾按钮，且点击行本体才进入详情", () => {
    mockMatchMedia({ "(max-width: 767px)": true });
    const onDelete = vi.fn();
    const onRowSelect = vi.fn();

    render(
      <MasterDetailLayout
        listTitle="规则列表"
        listContent={
          <ListRow
            title="规则 A"
            stopTrailingPropagation
            onClick={onRowSelect}
            trailing={
              <button type="button" onClick={onDelete}>
                上移
              </button>
            }
          />
        }
        detailContent={<div data-testid="detail-pane">详情表单</div>}
      />,
    );

    // 点击行尾按钮：只触发 onDelete，绝不误踢进详情页
    fireEvent.click(screen.getByRole("button", { name: "上移" }));
    expect(onDelete).toHaveBeenCalledTimes(1);
    expect(onRowSelect).not.toHaveBeenCalled();
    expect(screen.queryByTestId("detail-pane")).not.toBeInTheDocument();

    // 点击行本体：正常进入详情页
    fireEvent.click(screen.getByText("规则 A"));
    expect(onRowSelect).toHaveBeenCalledTimes(1);
    expect(screen.getByTestId("detail-pane")).toBeInTheDocument();
  });

  it("MasterDetailLayout 空态新建会先锁定详情态，保存首条记录后不被踢回列表", () => {
    mockMatchMedia({ "(max-width: 767px)": true });
    const onCreate = vi.fn();

    const { rerender } = render(
      <SettingsCreateActionProvider value={{ label: "新建项目", onClick: onCreate }}>
        <MasterDetailLayout
          listTitle="项目"
          listEmpty
          listContent={null}
          detailContent={null}
        />
      </SettingsCreateActionProvider>,
    );

    fireEvent.click(screen.getByRole("button", { name: "新建项目" }));
    expect(onCreate).toHaveBeenCalledTimes(1);

    // 模拟保存第 1 条记录：listEmpty 从 true 变 false，应停留在 detail-pane 而非被踢回列表
    rerender(
      <SettingsCreateActionProvider value={{ label: "新建项目", onClick: onCreate }}>
        <MasterDetailLayout
          listTitle="项目"
          listEmpty={false}
          listContent={<ListRow title="项目 1" onClick={vi.fn()} />}
          detailContent={<div data-testid="created-detail">项目 1 详情</div>}
        />
      </SettingsCreateActionProvider>,
    );
    expect(screen.getByTestId("created-detail")).toBeInTheDocument();
  });

  it("PetsPage 移动端动画包页采用上下同屏 stack 模式且点击立即展示目标包切换反馈", async () => {
    mockMatchMedia({ "(max-width: 767px)": true });
    let resolveSelect: (() => void) | null = null;
    const selectPackMock = vi.fn(async (packId: string) => {
      usePetStore.setState({ pendingPackId: packId, loadingPack: true });
      await new Promise<void>((r) => {
        resolveSelect = r;
      });
      usePetStore.setState({ selectedPackId: packId, pendingPackId: null, loadingPack: false });
    });

    usePetStore.setState({
      packs: [
        { id: "builtin-mio", name: "Mio 小团子", builtIn: true, clipCount: 12, format: "builtin" },
        { id: "builtin-neon-cat", name: "霓虹小猫", builtIn: true, clipCount: 12, format: "builtin" },
      ],
      selectedPackId: "builtin-mio",
      pendingPackId: null,
      loadedPack: null,
      loadingPack: false,
      initPacks: vi.fn().mockResolvedValue(undefined),
      selectPack: selectPackMock,
    });

    render(<PetsPage visible />);
    fireEvent.click(screen.getByRole("tab", { name: /动画包/ }));

    // 上下同屏：列表与详情预览同时存在，不需要返回按钮
    expect(screen.getByText("霓虹小猫")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /返回动画包/ })).not.toBeInTheDocument();

    // 点击「霓虹小猫」：即使异步图片尚未加载完，详情标题与徽标立刻切至目标包「切换中…」
    fireEvent.click(screen.getByText("霓虹小猫"));
    expect(selectPackMock).toHaveBeenCalledWith("builtin-neon-cat");
    expect(screen.getByText("切换中…")).toBeInTheDocument();

    await act(async () => {
      resolveSelect?.();
    });
    await waitFor(() => {
      expect(screen.getByText("当前使用")).toBeInTheDocument();
    });
  });

  it("触屏软键盘下 ComposerBar 按回车换行不误发，精细指针桌面端按回车正常发送", async () => {
    const onSendTouch = vi.fn().mockResolvedValue(undefined);
    mockMatchMedia({ "(pointer: coarse)": true });
    const { unmount } = render(
      <ComposerBar
        models={SAMPLE_MODELS}
        selectedModelId="m-claude"
        generating={false}
        disabled={false}
        onSelectModel={vi.fn()}
        onSend={onSendTouch}
        onStop={vi.fn().mockResolvedValue(undefined)}
      />,
    );

    const touchInput = screen.getByPlaceholderText("输入消息…");
    expect(touchInput).toHaveAttribute("enterkeyhint", "enter");
    fireEvent.change(touchInput, { target: { value: "第一行" } });
    fireEvent.keyDown(touchInput, { key: "Enter" });
    expect(onSendTouch).not.toHaveBeenCalled();
    unmount();

    const onSendDesktop = vi.fn().mockResolvedValue(undefined);
    mockMatchMedia({ "(pointer: coarse)": false });
    render(
      <ComposerBar
        models={SAMPLE_MODELS}
        selectedModelId="m-claude"
        generating={false}
        disabled={false}
        onSelectModel={vi.fn()}
        onSend={onSendDesktop}
        onStop={vi.fn().mockResolvedValue(undefined)}
      />,
    );
    const desktopInput = screen.getByPlaceholderText("输入消息…（支持粘贴图片）");
    expect(desktopInput).toHaveAttribute("enterkeyhint", "send");
    fireEvent.change(desktopInput, { target: { value: "立即发送" } });
    fireEvent.keyDown(desktopInput, { key: "Enter" });
    await waitFor(() => {
      expect(onSendDesktop).toHaveBeenCalledTimes(1);
    });
  });

  it("ShellFrameHost 移动端聚焦聊天输入框时自动隐藏底部导航栏，失焦后恢复", async () => {
    render(
      <ShellFrameHost activePage="chat" onSelectPage={vi.fn()} fluid={computeWindowFluid(390)}>
        <textarea data-chat-composer="true" aria-label="聊天输入框" />
        <button type="button">外部按钮</button>
      </ShellFrameHost>,
    );

    expect(screen.getByRole("navigation", { name: "移动端主导航" })).toBeInTheDocument();

    const input = screen.getByLabelText("聊天输入框");
    act(() => {
      input.focus();
    });
    expect(screen.queryByRole("navigation", { name: "移动端主导航" })).not.toBeInTheDocument();

    const outside = screen.getByRole("button", { name: "外部按钮" });
    act(() => {
      outside.focus();
    });
    await waitFor(() => {
      expect(screen.getByRole("navigation", { name: "移动端主导航" })).toBeInTheDocument();
    });
  });

  it("Popover 与 Select 支持 iOS pointerdown 外点关闭，且触屏粗指针下 Select 不抢焦弹键盘", () => {
    mockMatchMedia({ "(pointer: coarse)": true });
    const onClosePopover = vi.fn();
    const manyOptions = Array.from({ length: 10 }, (_, i) => ({
      value: `v-${i}`,
      label: `选项 ${i}`,
    }));

    render(
      <div>
        <div data-testid="blank-bg">空白区域</div>
        <div>
          <button type="button">锚点</button>
          <Popover open onClose={onClosePopover}>
            <div>浮层内容</div>
          </Popover>
        </div>
        <Select aria-label="触屏下拉" value="v-0" options={manyOptions} onValueChange={vi.fn()} />
      </div>,
    );

    fireEvent.pointerDown(screen.getByTestId("blank-bg"));
    expect(onClosePopover).toHaveBeenCalledTimes(1);

    const trigger = screen.getByRole("combobox", { name: "触屏下拉" });
    fireEvent.click(trigger);
    const searchInput = screen.getByPlaceholderText("搜索选项…");
    expect(document.activeElement).not.toBe(searchInput);

    fireEvent.pointerDown(screen.getByTestId("blank-bg"));
    expect(screen.queryByRole("listbox")).not.toBeInTheDocument();
  });

  it("copyTextToClipboard 在非 HTTPS HTTP 局域网无 navigator.clipboard 时优雅降级不抛错", async () => {
    const origClipboard = navigator.clipboard;
    const origExecCommand = document.execCommand;
    Object.defineProperty(navigator, "clipboard", { configurable: true, value: undefined });
    const execMock = vi.fn(() => true);
    document.execCommand = execMock;
    try {
      const ok = await copyTextToClipboard("局域网复制测试");
      expect(ok).toBe(true);
      expect(execMock).toHaveBeenCalledWith("copy");

      execMock.mockReturnValueOnce(false);
      const fail = await copyTextToClipboard("失败回退");
      expect(fail).toBe(false);
    } finally {
      Object.defineProperty(navigator, "clipboard", { configurable: true, value: origClipboard });
      document.execCommand = origExecCommand;
    }
  });

  it("PetBehaviorEngine 与 computePetPopupPlacement 正确避让移动端底部导航栏", () => {
    const engine = new PetBehaviorEngine(() => 0.5);
    engine.configure({
      viewW: 390,
      viewH: 760,
      bottomSafePx: 78,
      size: 148,
      autoRoam: false,
      hasClimbClip: false,
      hasPeekClip: false,
      insets: { left: 0.1, top: 0.1, right: 0.1, bottom: 0.08 },
      keepPosition: false,
      initialPosition: { x: 100, y: 900 },
      nowMs: 1000,
    });
    const snap = engine.snapshot();
    // 桌宠底边必须被钳制在底栏安全线之上（viewH - bottomSafePx + padB = 760 - 78 + 11.84 = 693.84 -> y <= 545.84）
    expect(snap.y).toBeLessThanOrEqual(546);

    const placement = computePetPopupPlacement({
      petX: 100,
      petY: 540,
      petSize: 148,
      popupW: 164,
      popupH: 40,
      viewW: 390,
      viewH: 760,
      prefer: "below",
      topSafePx: 56,
      bottomSafePx: 84,
    });
    // 下方被移动底栏占满，应自动翻转到桌宠上方
    expect(placement.side).toBe("above");
  });

  it("MessageStatsLine 支持触屏点击展开/外点收起，SwitchRow 支持点击整行切换", () => {
    const onSwitch = vi.fn();
    render(
      <div>
        <div data-testid="outside">空白</div>
        <MessageStatsLine
          usage={{ promptTokens: 1200, cachedTokens: 600, completionTokens: 300 }}
          stats={{ requestCount: 1, modelTimeMs: 1500, toolTimeMs: 0, ttftSumMs: 300, ttftCount: 1 }}
        />
        <SwitchRow label="整行可点开关" checked={false} onChange={onSwitch} />
      </div>,
    );

    fireEvent.click(screen.getByText(/1req/));
    expect(screen.getByText("模型用时")).toBeInTheDocument();
    fireEvent.pointerDown(screen.getByTestId("outside"));
    expect(screen.queryByText("模型用时")).not.toBeInTheDocument();

    fireEvent.click(screen.getByText("整行可点开关"));
    expect(onSwitch).toHaveBeenCalledWith(true);
  });

  it("CSS 防呆：.mio-hover-reveal 与 .mio-swatch-actions 仅在精细指针悬停隐藏，.mio-field 必带 min-width: 0", () => {
    const baseCss = fs.readFileSync(
      path.resolve(__dirname, "../src/designsystem/core/styles/base.css"),
      "utf-8",
    );
    const controlsCss = fs.readFileSync(
      path.resolve(__dirname, "../src/designsystem/core/styles/controls.css"),
      "utf-8",
    );
    const swatchCss = fs.readFileSync(
      path.resolve(__dirname, "../src/designsystem/core/styles/swatchDeck.css"),
      "utf-8",
    );

    expect(baseCss).toMatch(/@media\s*\(hover:\s*hover\)\s*and\s*\(pointer:\s*fine\)[\s\S]*\.mio-hover-reveal/);
    expect(baseCss).toMatch(/@media\s*\(hover:\s*none\),\s*\(pointer:\s*coarse\)[\s\S]*\.mio-hover-reveal/);
    expect(swatchCss).toMatch(/@media\s*\(hover:\s*hover\)\s*and\s*\(pointer:\s*fine\)[\s\S]*\.mio-swatch-actions[\s\S]*opacity:\s*0/);
    expect(controlsCss).toMatch(/\.mio-field\s*\{[^}]*min-width:\s*0/);
  });

  it("Pass 1 回归：ModalDialog 内 Select 层级高于弹窗、ChatSidebar 右键菜单不被 pointerdown 提前卸载、Composer 内按钮不触发底栏闪回", async () => {
    // 1. Z_LAYER.modalPopover 必须高于 Z_LAYER.modal 且低于 Z_LAYER.toast
    expect(Z_LAYER.modalPopover).toBeGreaterThan(Z_LAYER.modal);
    expect(Z_LAYER.modalPopover).toBeLessThan(Z_LAYER.toast);
    expect(Z_LAYER.pet).toBeGreaterThan(Z_LAYER.header);
    expect(Z_LAYER.pet).toBeLessThan(Z_LAYER.popover);

    // 2. ModalDialog 内部点击后，后续 mousedown+click 遮罩仍能正常关闭弹窗
    const onModalClose = vi.fn();
    render(
      <ModalDialog open onClose={onModalClose}>
        <button type="button">内部按钮</button>
      </ModalDialog>,
    );
    fireEvent.mouseDown(screen.getByRole("button", { name: "内部按钮" }));
    fireEvent.click(screen.getByRole("button", { name: "内部按钮" }));
    expect(onModalClose).not.toHaveBeenCalled();

    const backdrop = document.querySelector(".mio-modal-backdrop") as HTMLElement;
    expect(backdrop).not.toBeNull();
    fireEvent.mouseDown(backdrop);
    fireEvent.click(backdrop);
    expect(onModalClose).toHaveBeenCalledTimes(1);
    cleanup();

    // 3. ChatSidebar 右键菜单项在 pointerdown -> click 完整链路下正常触发
    const onDelete = vi.fn();
    render(
      <ChatSidebar
        workspaces={[{ id: "ws-1", name: "默认", path: "/tmp" }]}
        activeWorkspaceId="ws-1"
        sessions={[{ id: "s-1", title: "会话一", updatedAt: Date.now(), pinned: false }]}
        activeSessionId="s-1"
        activePage="chat"
        generatingSessions={{}}
        connected
        onSelectWorkspace={vi.fn()}
        onCreateWorkspace={vi.fn().mockResolvedValue(null)}
        onRenameWorkspace={vi.fn()}
        onDeleteWorkspace={vi.fn()}
        onSelectSession={vi.fn()}
        onRenameSession={vi.fn()}
        onTogglePin={vi.fn()}
        onDeleteSession={onDelete}
      />,
    );
    fireEvent.contextMenu(screen.getByRole("button", { name: "会话一" }));
    const deleteMenuItem = screen.getByRole("button", { name: "删除" });
    fireEvent.pointerDown(deleteMenuItem);
    fireEvent.mouseDown(deleteMenuItem);
    fireEvent.click(deleteMenuItem);
    expect(onDelete).toHaveBeenCalledWith("s-1");
    cleanup();

    // 4. ShellFrameHost 移动端下从 textarea 按下 Composer 内部「发送」按钮不闪回底栏
    const onSend = vi.fn().mockResolvedValue(undefined);
    render(
      <ShellFrameHost activePage="chat" onSelectPage={vi.fn()} fluid={computeWindowFluid(390)}>
        <ComposerBar
          models={SAMPLE_MODELS}
          selectedModelId="m-claude"
          generating={false}
          disabled={false}
          onSelectModel={vi.fn()}
          onSend={onSend}
          onStop={vi.fn().mockResolvedValue(undefined)}
        />
      </ShellFrameHost>,
    );
    const textarea = screen.getByPlaceholderText("输入消息…（支持粘贴图片）");
    act(() => {
      textarea.focus();
    });
    fireEvent.change(textarea, { target: { value: "测试发送不跳动" } });
    expect(screen.queryByRole("navigation", { name: "移动端主导航" })).not.toBeInTheDocument();

    const sendBtn = screen.getByRole("button", { name: "发送" });
    fireEvent.pointerDown(sendBtn);
    act(() => {
      sendBtn.focus();
    });
    // 按下发送按钮瞬间底栏仍不可闪现把按钮顶飞
    expect(screen.queryByRole("navigation", { name: "移动端主导航" })).not.toBeInTheDocument();
    fireEvent.click(sendBtn);
    await waitFor(() => expect(onSend).toHaveBeenCalledTimes(1));
    cleanup();

    // 5. PetCanvasStage 在 pack=null 时显示加载态且不残留可点光标
    render(<PetCanvasStage pack={null} visible />);
    expect(screen.getByText("加载动画包中…")).toBeInTheDocument();
    cleanup();

    // 6. MasterDetailLayout openDetailSignal 可在 suppressAutoDetailOnCreate 后显式切入详情
    mockMatchMedia({ "(max-width: 767px)": true });
    const { rerender } = render(
      <MasterDetailLayout
        listTitle="插件"
        suppressAutoDetailOnCreate
        openDetailSignal={0}
        listContent={<ListRow title="插件 A" onClick={vi.fn()} />}
        detailContent={<div data-testid="staged-detail">插件安装预检</div>}
      />,
    );
    expect(screen.queryByTestId("staged-detail")).not.toBeInTheDocument();
    rerender(
      <MasterDetailLayout
        listTitle="插件"
        suppressAutoDetailOnCreate
        openDetailSignal={1}
        listContent={<ListRow title="插件 A" onClick={vi.fn()} />}
        detailContent={<div data-testid="staged-detail">插件安装预检</div>}
      />,
    );
    expect(screen.getByTestId("staged-detail")).toBeInTheDocument();
  });

  it("Pass 2 回归：底栏点工具按钮不误隐藏、FollowState 向上微拖不反拽、LIFO Escape 逐层收起、Settings 抽屉切宽自动清理、右键菜单 Portal 挂 body", async () => {
    // 1. ShellFrameHost 移动端下未聚焦输入框时点击 Composer 内工具按钮（如模型切换）不得误隐藏/卡死底栏
    render(
      <ShellFrameHost activePage="chat" onSelectPage={vi.fn()} fluid={computeWindowFluid(390)}>
        <ComposerBar
          models={SAMPLE_MODELS}
          selectedModelId="m-claude"
          generating={false}
          disabled={false}
          onSelectModel={vi.fn()}
          onSend={vi.fn().mockResolvedValue(undefined)}
          onStop={vi.fn().mockResolvedValue(undefined)}
        />
      </ShellFrameHost>,
    );
    const modelBtn = screen.getByRole("button", { name: /切换模型/ });
    fireEvent.pointerDown(modelBtn);
    act(() => {
      modelBtn.focus();
    });
    fireEvent.pointerUp(modelBtn);
    expect(screen.getByRole("navigation", { name: "移动端主导航" })).toBeInTheDocument();
    cleanup();

    // 2. FollowState 脱跟后在 0..12px 滞回带内继续向上滑（away=true）绝不误复跟反拽
    const follow = new FollowState(true);
    expect(follow.onUserScroll(32, true)).toBe(true);
    expect(follow.isFollowing).toBe(false);
    expect(follow.onUserScroll(8, true)).toBe(false);
    expect(follow.isFollowing).toBe(false);
    // 只有明确回滑向底（away=false 且 overhang <= 12px）才复跟
    expect(follow.onUserScroll(8, false)).toBe(true);
    expect(follow.isFollowing).toBe(true);

    // 3. LIFO Escape：ModalDialog 内打开 Select 时按一次 Escape 仅关 Select、再按一次才关 ModalDialog
    const onModalClose = vi.fn();
    render(
      <ModalDialog open onClose={onModalClose}>
        <Select
          aria-label="弹窗内下拉"
          value="a"
          onChange={vi.fn()}
          options={[
            { value: "a", label: "选项 A" },
            { value: "b", label: "选项 B" },
          ]}
        />
      </ModalDialog>,
    );
    expect(hasActiveEscapeLayer()).toBe(true);
    fireEvent.click(screen.getByRole("combobox", { name: "弹窗内下拉" }));
    expect(screen.getByRole("listbox")).toBeInTheDocument();
    fireEvent.keyDown(window, { key: "Escape" });
    expect(screen.queryByRole("listbox")).not.toBeInTheDocument();
    expect(onModalClose).not.toHaveBeenCalled();
    fireEvent.keyDown(window, { key: "Escape" });
    expect(onModalClose).toHaveBeenCalledTimes(1);
    cleanup();
    expect(hasActiveEscapeLayer()).toBe(false);

    // 4. SettingsPage 移动端抽屉在视口变宽 >= 768 或切离页面（visible=false）时立即卸载，不留幽灵 dialog
    mockMatchMedia({ "(max-width: 767px)": true });
    const { rerender } = render(<SettingsPage onConnect={vi.fn()} viewportWidth={390} visible />);
    fireEvent.click(screen.getByRole("button", { name: "展开设置目录" }));
    expect(screen.getByTestId("mobile-settings-drawer")).toBeInTheDocument();
    rerender(<SettingsPage onConnect={vi.fn()} viewportWidth={1024} visible />);
    expect(screen.queryByTestId("mobile-settings-drawer")).not.toBeInTheDocument();
    rerender(<SettingsPage onConnect={vi.fn()} viewportWidth={390} visible />);
    expect(screen.queryByTestId("mobile-settings-drawer")).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "展开设置目录" }));
    expect(screen.getByTestId("mobile-settings-drawer")).toBeInTheDocument();
    rerender(<SettingsPage onConnect={vi.fn()} viewportWidth={390} visible={false} />);
    expect(screen.queryByTestId("mobile-settings-drawer")).not.toBeInTheDocument();
    cleanup();

    // 5. ChatSidebar 右键菜单经 Portal 直接挂载到 document.body（不受侧栏 transform/overflow 裁切）且支持 Escape 关闭
    const { container } = render(
      <ChatSidebar
        workspaces={[{ id: "ws-1", name: "默认", path: "/tmp" }]}
        activeWorkspaceId="ws-1"
        sessions={[{ id: "s-1", title: "会话一", updatedAt: Date.now(), pinned: false }]}
        activeSessionId="s-1"
        activePage="chat"
        generatingSessions={{}}
        connected
        onSelectWorkspace={vi.fn()}
        onCreateWorkspace={vi.fn().mockResolvedValue(null)}
        onRenameWorkspace={vi.fn()}
        onDeleteWorkspace={vi.fn()}
        onSelectSession={vi.fn()}
        onRenameSession={vi.fn()}
        onTogglePin={vi.fn()}
        onDeleteSession={vi.fn()}
      />,
    );
    fireEvent.contextMenu(screen.getByRole("button", { name: "会话一" }));
    const deleteItem = screen.getByRole("button", { name: "删除" });
    expect(container.contains(deleteItem)).toBe(false);
    expect(document.body.contains(deleteItem)).toBe(true);
    fireEvent.keyDown(window, { key: "Escape" });
    expect(screen.queryByRole("button", { name: "删除" })).not.toBeInTheDocument();
  });

  it("Pass 3 回归：切页复位底栏隐藏、ChatStatusStrip 接入 escapeStack、Select 选项跨搜索阈值不重排栈序且阻断同层监听", () => {
    // 1. ShellFrameHost 移动端：在聊天输入框聚焦隐藏底栏后切页离开再切回，底栏必须恢复显示
    const mobileFluid = computeWindowFluid(390);
    const { rerender: rerenderFrame } = render(
      <ShellFrameHost activePage="chat" onSelectPage={vi.fn()} fluid={mobileFluid}>
        <ComposerBar
          models={SAMPLE_MODELS}
          selectedModelId="m-claude"
          generating={false}
          disabled={false}
          onSelectModel={vi.fn()}
          onSend={vi.fn().mockResolvedValue(undefined)}
          onStop={vi.fn().mockResolvedValue(undefined)}
        />
      </ShellFrameHost>,
    );
    const input = screen.getByPlaceholderText("输入消息…（支持粘贴图片）");
    act(() => {
      input.focus();
    });
    expect(screen.queryByRole("navigation", { name: "移动端主导航" })).not.toBeInTheDocument();
    rerenderFrame(
      <ShellFrameHost activePage="settings" onSelectPage={vi.fn()} fluid={mobileFluid}>
        <div>设置页</div>
      </ShellFrameHost>,
    );
    rerenderFrame(
      <ShellFrameHost activePage="chat" onSelectPage={vi.fn()} fluid={mobileFluid}>
        <div>回到聊天页</div>
      </ShellFrameHost>,
    );
    expect(screen.getByRole("navigation", { name: "移动端主导航" })).toBeInTheDocument();
    cleanup();

    // 2. ChatStatusStrip 浮卡接入 escapeStack，按 Escape 仅关闭浮卡且阻止同级 window 监听器穿透
    const leakedListener = vi.fn();
    try {
      render(
        <ChatStatusStrip
          generating
          hasLiveParts={false}
          liveView={null}
          activeGoal={null}
          todos={[{ id: "t-1", text: "核查边界", status: "in_progress" }]}
          pendingQueue={[]}
          onStopAndSendPending={vi.fn().mockResolvedValue(undefined)}
          onPromotePending={vi.fn().mockResolvedValue(undefined)}
          onDeletePending={vi.fn().mockResolvedValue(undefined)}
        />,
      );
      expect(hasActiveEscapeLayer()).toBe(false);
      fireEvent.click(screen.getByRole("button", { name: /任务清单/ }));
      expect(hasActiveEscapeLayer()).toBe(true);
      window.addEventListener("keydown", leakedListener);
      fireEvent.keyDown(window, { key: "Escape" });
      expect(hasActiveEscapeLayer()).toBe(false);
      expect(leakedListener).not.toHaveBeenCalled();
    } finally {
      window.removeEventListener("keydown", leakedListener);
      cleanup();
    }

    // 3. Select 打开后选项动态跨过 8 项搜索阈值，绝不重排 escapeStack 抢占后开的 ModalDialog
    const onTopModalClose = vi.fn();
    const baseOpts = Array.from({ length: 3 }, (_, i) => ({ value: `v${i}`, label: `项 ${i}` }));
    const manyOpts = Array.from({ length: 10 }, (_, i) => ({ value: `v${i}`, label: `项 ${i}` }));
    const { rerender: rerenderStack } = render(
      <div>
        <Select aria-label="动态下拉" value="v0" onChange={vi.fn()} options={baseOpts} />
        <ModalDialog open={false} onClose={onTopModalClose}>
          <div>顶层弹窗</div>
        </ModalDialog>
      </div>,
    );
    const combo = screen.getByRole("combobox", { name: "动态下拉" });
    act(() => {
      combo.focus();
    });
    fireEvent.click(combo);
    expect(screen.getByRole("listbox")).toBeInTheDocument();
    rerenderStack(
      <div>
        <Select aria-label="动态下拉" value="v0" onChange={vi.fn()} options={manyOpts} />
        <ModalDialog open onClose={onTopModalClose}>
          <div>顶层弹窗</div>
        </ModalDialog>
      </div>,
    );
    fireEvent.keyDown(combo, { key: "Escape" });
    expect(onTopModalClose).toHaveBeenCalledTimes(1);
    expect(screen.getByRole("listbox")).toBeInTheDocument();
  });
});
