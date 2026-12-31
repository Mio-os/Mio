import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import {
  DEFAULT_CONTEXT_WINDOW_TOKENS,
  effectiveContextWindowTokens,
} from "@/api/capabilities";
import { derivePluginRisk } from "@/api/pluginAdapter";
import type { MioBackendClient } from "@/api/socketContract";
import type { ChatMessage, PluginManifest } from "@/api/types";
import { ChatInteractionDock, summarizeDesktopApproval } from "@/features/chat/composer/ChatInteractionDock";
import { ListAnchorProvider } from "@/features/chat/timeline/ListAnchorContext";
import { MessageBubble } from "@/features/chat/timeline/MessageBubble";
import { MessageTimeline } from "@/features/chat/timeline/MessageTimeline";
import { normalizeWebSearchReport } from "@/features/chat/timeline/WebSearchReportCard";
import { resolveToolGroupId } from "@/shared/tools/localToolMeta";
import { dispatchServerEvent } from "@/store/chatServerEvents";
import { useChatStore } from "@/store/chatStore";

afterEach(() => {
  cleanup();
  useChatStore.setState({
    activeSessionId: null,
    messages: [],
    versions: {},
    generatingSessions: {},
    liveReply: null,
    bannerError: null,
    bannerErrorRetry: null,
  });
});

function msg(id: string, role: "User" | "Assistant", content: string): ChatMessage {
  return { id, role, parts: [{ type: "text", content }], createdAt: 1000 };
}

describe("单轨时间线、切换器、中段重试确认与双核对齐回归", () => {
  it("纯开场白显示 < 1/2 > 且隐藏重新生成；发完用户消息后隐藏切换器并显示重新生成", () => {
    const onRegenerate = vi.fn();
    const onSelectVersion = vi.fn();

    const { rerender } = render(
      <MessageTimeline
        sessionId="s-greet"
        messages={[msg("g1", "Assistant", "欢迎来到 Mio")]}
        models={[]}
        versions={{ g1: ["g1", "g2"] }}
        liveReply={null}
        loading={false}
        autoFollow={true}
        onRegenerate={onRegenerate}
        onEditMessage={async () => true}
        onResetAfter={() => {}}
        onUnfoldSummary={() => {}}
        onDelete={() => {}}
        onSelectVersion={onSelectVersion}
        onA2uiAction={() => {}}
      />,
    );

    expect(screen.getByRole("button", { name: "下一版本" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "重新生成" })).not.toBeInTheDocument();

    // 一旦会话包含用户消息：切换器立刻消失，助手消息恢复重新生成入口
    rerender(
      <MessageTimeline
        sessionId="s-greet"
        messages={[
          msg("g1", "Assistant", "欢迎来到 Mio"),
          msg("u1", "User", "你好"),
          msg("a1", "Assistant", "收到"),
        ]}
        models={[]}
        versions={{ g1: ["g1", "g2"], a1: ["a1", "a2"] }}
        liveReply={null}
        loading={false}
        autoFollow={true}
        onRegenerate={onRegenerate}
        onEditMessage={async () => true}
        onResetAfter={() => {}}
        onUnfoldSummary={() => {}}
        onDelete={() => {}}
        onSelectVersion={onSelectVersion}
        onA2uiAction={() => {}}
      />,
    );

    expect(screen.queryByRole("button", { name: "下一版本" })).not.toBeInTheDocument();
    expect(screen.getAllByRole("button", { name: "重新生成" }).length).toBeGreaterThan(0);
  });

  it("中段消息点重新生成必弹危险确认框，取消不执行、确认后才调用 onRegenerate；末条直接执行", () => {
    const onRegenerate = vi.fn();
    const anchor = { onManualExpand: vi.fn(), onManualCollapse: vi.fn(), enterReading: vi.fn() };

    const { rerender } = render(
      <ListAnchorProvider value={anchor}>
        <MessageBubble
          message={msg("a1", "Assistant", "中段回复")}
          hasDownstreamMessages={true}
          onRegenerate={onRegenerate}
        />
      </ListAnchorProvider>,
    );

    fireEvent.click(screen.getByRole("button", { name: "重新生成" }));
    expect(onRegenerate).not.toHaveBeenCalled();
    expect(screen.getByText("重新生成并清空后续对话")).toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "取消" }));
    expect(onRegenerate).not.toHaveBeenCalled();

    fireEvent.click(screen.getByRole("button", { name: "重新生成" }));
    fireEvent.click(screen.getByRole("button", { name: "确认重新生成" }));
    expect(onRegenerate).toHaveBeenCalledTimes(1);
    expect(onRegenerate).toHaveBeenCalledWith("a1");

    // 末条消息无下文，点重新生成直接触发无多余弹窗
    onRegenerate.mockClear();
    rerender(
      <ListAnchorProvider value={anchor}>
        <MessageBubble
          message={msg("a2", "Assistant", "末条回复")}
          hasDownstreamMessages={false}
          onRegenerate={onRegenerate}
        />
      </ListAnchorProvider>,
    );
    fireEvent.click(screen.getByRole("button", { name: "重新生成" }));
    expect(onRegenerate).toHaveBeenCalledTimes(1);
    expect(onRegenerate).toHaveBeenCalledWith("a2");
  });

  it("后端拒收 regenerate（runId=null）时立刻回滚生成态与消息列表，绝不卡死转圈", async () => {
    const u1 = msg("u1", "User", "hi");
    const a1 = msg("a1", "Assistant", "first");
    const u2 = msg("u2", "User", "second");
    useChatStore.setState({
      activeSessionId: "s-1",
      messages: [u1, a1, u2],
      versions: { u1: ["u1"], a1: ["a1"], u2: ["u2"] },
      generatingSessions: {},
      liveReply: null,
      bannerError: null,
    });

    const fakeClient = {
      regenerateMessage: vi.fn(async () => null),
    } as unknown as MioBackendClient;

    await useChatStore.getState().regenerateMessage(fakeClient, "a1");
    const after = useChatStore.getState();
    expect(after.generatingSessions["s-1"]).toBeUndefined();
    expect(after.liveReply).toBeNull();
    expect(after.messages.map((m) => m.id)).toEqual(["u1", "a1", "u2"]);
    expect(after.bannerError).toBeTruthy();
  });

  it("terminal FAILED 熔断事件将错误原因写入 bannerError 而非静默吞掉", () => {
    useChatStore.setState({
      activeSessionId: "s-doom",
      generatingSessions: { "s-doom": true },
      bannerError: null,
    });
    dispatchServerEvent(
      useChatStore.setState,
      useChatStore.getState,
      null,
      {
        seq: 12,
        event: {
          type: "terminal",
          sessionId: "s-doom",
          runId: "run-1",
          kind: "FAILED",
          message: "检测到重复失败循环，已安全熔断",
        },
      },
      undefined,
      () => 0,
    );
    expect(useChatStore.getState().generatingSessions["s-doom"]).toBeUndefined();
    expect(useChatStore.getState().bannerError).toBe("检测到重复失败循环，已安全熔断");
  });

  it("web_search 双核报告解析兼容 Rust（queries/sources/status）与 JVM（citations/running/error）", () => {
    const rustRep = normalizeWebSearchReport({
      provider: "claude",
      status: "searching",
      queries: ["rust single track", "mio"],
      sources: [{ title: "Rust Doc", url: "https://doc.rust-lang.org" }],
    });
    expect(rustRep.running).toBe(true);
    expect(rustRep.queries).toEqual(["rust single track", "mio"]);
    expect(rustRep.sources).toEqual([{ title: "Rust Doc", url: "https://doc.rust-lang.org" }]);

    const jvmRep = normalizeWebSearchReport({
      channel: "GEMINI",
      used: true,
      running: false,
      error: "配额不足",
      citations: [{ title: "Gemini", url: "https://ai.google.dev", quote: "snippet" }],
    });
    expect(jvmRep.running).toBe(false);
    expect(jvmRep.error).toBe("配额不足");
    expect(jvmRep.sources).toEqual([{ title: "Gemini", url: "https://ai.google.dev" }]);
  });

  it("插件三级风险推导、默认 162K 上下文窗口不截断真值、session_read_output 分组与新审批标题均与双核对齐", () => {
    const baseManifest: PluginManifest = {
      id: "p_stdio",
      name: "Stdio MCP",
      version: "1.0.0",
      description: "",
      permissions: [],
      settings: [],
      tools: [],
      hooks: [],
      mcpServers: [
        {
          id: "mcp-local",
          name: "Local CLI",
          transport: "STDIO",
          command: "npx",
          args: [],
          enabled: true,
        },
      ],
    };
    const stdioRisk = derivePluginRisk(baseManifest);
    expect(stdioRisk.tier).toBe("TIER3_HIGH_RISK");
    expect(stdioRisk.requiresSecondConfirm).toBe(true);

    const hookRisk = derivePluginRisk({
      ...baseManifest,
      mcpServers: [],
      hooks: [{ event: "turn/before", handler: "onBefore" }],
    });
    expect(hookRisk.tier).toBe("TIER3_HIGH_RISK");

    const httpRisk = derivePluginRisk({
      ...baseManifest,
      mcpServers: [
        { id: "mcp-http", name: "Remote", transport: "HTTP", url: "https://a.test", enabled: true },
      ],
    });
    expect(httpRisk.tier).toBe("TIER2_PRIVACY");
    expect(httpRisk.requiresSecondConfirm).toBe(false);

    expect(DEFAULT_CONTEXT_WINDOW_TOKENS).toBe(162_000);
    expect(effectiveContextWindowTokens(0)).toBe(162_000);
    expect(effectiveContextWindowTokens(undefined)).toBe(162_000);
    expect(effectiveContextWindowTokens(1_000_000)).toBe(1_000_000);
    expect(effectiveContextWindowTokens(128_000)).toBe(128_000);

    expect(resolveToolGroupId({ name: "session_read_output", description: "" })).toBe("session");
    expect(resolveToolGroupId({ name: "read_tool_output", description: "" })).toBe("other");

    const approval = summarizeDesktopApproval(
      "shell",
      "查看状态\n$ git status",
      "此操作将修改工作区或执行宿主机命令，请确认后放行。",
    );
    expect(approval.subtitle).toBe("查看状态");
    expect(approval.preview).toBe("$ git status");
    expect(approval.riskWarning).toBeNull();

    // T7：新工具名审批标题映射与旧名退化校验
    const titleCases: Array<[string, string]> = [
      ["shell", "允许执行命令？"],
      ["write_file", "允许修改文件？"],
      ["edit_file", "允许修改文件？"],
      ["apply_patch", "允许修改文件？"],
      ["move_file", "允许修改文件？"],
      ["delete_file", "允许删除文件？"],
      ["agent_run", "允许启动子代理？"],
      ["agent_send", "允许启动子代理？"],
      // 负向：旧工具名零兼容，回落默认标题
      ["legacy_shell", "确认工具操作"],
      ["device_adb_shell", "确认工具操作"],
      ["legacy_write_file", "确认工具操作"],
      ["legacy_delete_file", "确认工具操作"],
    ];
    for (const [toolName, expectedTitle] of titleCases) {
      const { unmount } = render(
        <ChatInteractionDock
          approvals={[{ id: `apr-${toolName}`, sessionId: "s-1", toolName, displayText: toolName }]}
          questions={[]}
          onResolveApproval={async () => {}}
          onAnswerQuestion={async () => {}}
        />,
      );
      expect(screen.getByText(expectedTitle), toolName).toBeInTheDocument();
      unmount();
    }
  });
});
