import { fireEvent, render, screen } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { MioBackendClient } from "@/api/mioClient";
import { ConfigBoxPopover } from "@/features/chat/composer/ConfigBoxPopover";
import {
  resolveEffectivePermission,
  useChatStore,
} from "@/store/chatStore";

function createMockClient(overrides: Partial<MioBackendClient> = {}): MioBackendClient {
  return {
    sendMessage: vi.fn().mockResolvedValue({
      accepted: true,
      sessionId: "s-born",
      runId: "r-1",
      queued: false,
    }),
    watchSession: vi.fn().mockResolvedValue({
      sessionId: "s-born",
      running: false,
      permission: { mode: "FULL" },
      live: null,
      liveView: null,
      liveStats: null,
      pendingQueue: [],
      pendingApprovals: [],
      pendingQuestions: [],
      todos: [],
      goal: null,
    }),
    listSessions: vi.fn().mockResolvedValue([]),
    listTimelineWindow: vi.fn().mockResolvedValue({
      timeline: { messages: [], versions: {} },
      hasOlder: false,
      newerCount: 0,
    }),
    updateWorkspaceConfig: vi.fn().mockResolvedValue({
      effective: { localTools: ["workspace"], workspaceId: "default" },
      overrides: { localTools: ["workspace"] },
    }),
    getWorkspaceConfig: vi.fn().mockResolvedValue({ effective: {}, overrides: {} }),
    ...overrides,
  } as unknown as MioBackendClient;
}

describe("新建会话软配置权限（Soft-Config Draft Permission）", () => {
  beforeEach(() => {
    useChatStore.getState().resetForNodeSwitch("node-perm-test");
    useChatStore.setState({
      activeWorkspaceId: "default",
      activeSessionId: null,
      selectedModelId: "m1",
      models: [
        {
          id: "m1",
          wireId: "gpt-5",
          name: "GPT-5",
          providerId: "p1",
          providerName: "OpenAI",
          type: "CHAT",
          inputModalities: ["TEXT"],
          outputModalities: ["TEXT"],
          contextTokens: 128000,
          capabilityConfig: "",
        },
      ],
      workspaces: [
        { id: "default", name: "默认工作区", path: "/ws1", avatar: "", createdAt: 1, updatedAt: 1 },
        { id: "ws-2", name: "项目二", path: "/ws2", avatar: "", createdAt: 2, updatedAt: 2 },
      ],
    });
  });

  it("未建会话时 ConfigBoxPopover 允许直接点开权限菜单并切换只读/完全放行（含确认）", () => {
    const onChangePermission = vi.fn();
    const onConfirmPermission = vi.fn();
    const onCancelPermission = vi.fn();

    const { rerender } = render(
      <ConfigBoxPopover
        open
        onClose={vi.fn()}
        hasActiveSession={false}
        thinkingLabel="关闭"
        enabledLocalToolCount={0}
        permissionMode="GUARDED"
        permissionChallengeId={null}
        onChangePermission={onChangePermission}
        onConfirmPermission={onConfirmPermission}
        onCancelPermission={onCancelPermission}
        workspaceName="默认工作区"
        onOpenSessionTab={vi.fn()}
        onCompressNow={vi.fn()}
      />,
    );

    // 绝不再显示「首条消息后」并禁用
    expect(screen.queryByText("首条消息后")).toBeNull();
    const permRow = screen.getByRole("button", { name: /权限/ });
    expect((permRow as HTMLButtonElement).disabled).toBe(false);

    fireEvent.click(permRow);
    fireEvent.click(screen.getByRole("button", { name: /只读/ }));
    expect(onChangePermission).toHaveBeenCalledWith("PLAN");

    rerender(
      <ConfigBoxPopover
        open
        onClose={vi.fn()}
        hasActiveSession={false}
        thinkingLabel="关闭"
        enabledLocalToolCount={0}
        permissionMode="GUARDED"
        permissionChallengeId="__draft_full__"
        onChangePermission={onChangePermission}
        onConfirmPermission={onConfirmPermission}
        onCancelPermission={onCancelPermission}
        workspaceName="默认工作区"
        onOpenSessionTab={vi.fn()}
        onCompressNow={vi.fn()}
      />,
    );
    expect(screen.getByText("切换完全放行需确认")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "确认" }));
    expect(onConfirmPermission).toHaveBeenCalledTimes(1);
  });

  it("按工作区隔离软权限、升级 FULL 走二次确认、设为工作区默认不泄露权限、首条发送透传并清草稿", async () => {
    const client = createMockClient();

    // 1. 默认工作区切 PLAN 立即生效，不污染 ws-2
    await useChatStore.getState().selectPermission(client, "PLAN");
    expect(resolveEffectivePermission(useChatStore.getState())).toBe("PLAN");

    useChatStore.setState({ activeWorkspaceId: "ws-2" });
    expect(resolveEffectivePermission(useChatStore.getState())).toBe("GUARDED");

    // 2. ws-2 切 FULL 必须先签发软确认挑战，取消不升级，确认才升为 FULL
    await useChatStore.getState().selectPermission(client, "FULL");
    expect(resolveEffectivePermission(useChatStore.getState())).toBe("GUARDED");
    expect(useChatStore.getState().permissionChallengeId).toBe("__draft_full__");

    await useChatStore.getState().cancelPermission(client);
    expect(useChatStore.getState().permissionChallengeId).toBeNull();
    expect(resolveEffectivePermission(useChatStore.getState())).toBe("GUARDED");

    await useChatStore.getState().selectPermission(client, "FULL");
    await useChatStore.getState().confirmPermission(client);
    expect(resolveEffectivePermission(useChatStore.getState())).toBe("FULL");
    expect(useChatStore.getState().permissionChallengeId).toBeNull();

    // 3. 提升 Class A 草稿为工作区默认，绝不把 permissionMode 写进工作区默认，且保留本会话即将发送的软权限
    useChatStore.setState({ draftConfigByWorkspace: { "ws-2": { localTools: ["workspace"] } } });
    const promoted = await useChatStore.getState().promoteDraftToWorkspaceDefault(client);
    expect(promoted).toBe(true);
    expect(client.updateWorkspaceConfig).toHaveBeenCalledWith("ws-2", { localTools: ["workspace"] });
    expect(resolveEffectivePermission(useChatStore.getState())).toBe("FULL");

    // 4. 发首条消息时随 newChat.permissionMode 送出，受理后清零 ws-2 软权限草稿且不伤 default 草稿
    await useChatStore.getState().sendMessage(client, "开始干活");
    expect(client.sendMessage).toHaveBeenCalledWith(
      expect.objectContaining({
        sessionId: null,
        workspaceId: "ws-2",
        permissionMode: "FULL",
      }),
    );
    expect(useChatStore.getState().draftPermissionByWorkspace["ws-2"]).toBeUndefined();
    expect(useChatStore.getState().draftPermissionByWorkspace["default"]).toBe("PLAN");

    // 5. 在 default 点新建对话 → 清空本工作区软权限回到默认 GUARDED
    useChatStore.setState({ activeWorkspaceId: "default", activeSessionId: null });
    useChatStore.getState().startNewChat();
    expect(resolveEffectivePermission(useChatStore.getState())).toBe("GUARDED");
  });
});
