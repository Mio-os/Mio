import { describe, expect, it, vi } from "vitest";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { HttpMioClient } from "@/api/httpMioClient";
import type { AutomationTask } from "@/api/configTypes";
import type { ServerInfoResponse } from "@/api/types";
import { AutomationEditorPanel } from "@/features/automation/AutomationEditorPanel";
import { ChatInteractionDock } from "@/features/chat/composer/ChatInteractionDock";
import { getVisibleAppRoutes } from "@/shell/routeRegistry";
import { notifyNodeScopeReset, purgeNodeLocalViewState } from "@/store/nodeScopeReset";
import { usePetStore } from "@/store/petStore";

describe("Batch B3+C 桌面端闭环与长尾回归", () => {
  it("Union UI 顶层路由按 nodeCapabilities 动态隐显 creation", () => {
    const withCreation: ServerInfoResponse = {
      nodeId: "n1",
      name: "full",
      osName: "windows",
      arch: "x86_64",
      protocolVersion: 1,
      capabilities: ["creation", "voice"],
      platform: "desktop",
      runtimeMode: "SERVER",
    };
    const withoutCreation: ServerInfoResponse = {
      nodeId: "n2",
      name: "minimal",
      osName: "linux",
      arch: "x86_64",
      protocolVersion: 1,
      capabilities: ["voice"],
      platform: "headless",
      runtimeMode: "SERVER",
    };
    expect(getVisibleAppRoutes(null).some((r) => r.id === "creation")).toBe(true);
    expect(getVisibleAppRoutes(withCreation).some((r) => r.id === "creation")).toBe(true);
    expect(getVisibleAppRoutes(withoutCreation).some((r) => r.id === "creation")).toBe(false);
  });

  it("ChatInteractionDock 多选 + 自定义输入合并提交而不丢弃已选标签", async () => {
    const onAnswer = vi.fn().mockResolvedValue(undefined);
    render(
      <ChatInteractionDock
        approvals={[]}
        questions={[
          {
            id: "q1",
            sessionId: "s1",
            question: "选择模块",
            multiSelect: true,
            options: [
              { label: "Rust" },
              { label: "Desktop" },
            ],
          },
        ]}
        onResolveApproval={vi.fn()}
        onAnswerQuestion={onAnswer}
      />,
    );
    fireEvent.click(screen.getByText("Rust"));
    fireEvent.change(screen.getByPlaceholderText("或输入自定义回答…"), {
      target: { value: "Android" },
    });
    fireEvent.click(screen.getByText("提交"));
    await waitFor(() => expect(onAnswer).toHaveBeenCalledWith("q1", "Rust、Android"));
  });

  it("AutomationEditorPanel 保存时保留触发器数组后续条目", async () => {
    const onSave = vi.fn().mockResolvedValue(undefined);
    const task: AutomationTask = {
      id: "auto-1",
      title: "巡检",
      prompt: "检查状态",
      enabled: true,
      recurring: true,
      execution: "CHILD",
      anchorType: "GLOBAL",
      anchorId: "",
      toolGroups: [],
      triggers: [
        { type: "daily", time: "09:00", zone: "Asia/Shanghai" },
        { type: "every", intervalSeconds: 1800 },
      ],
      createdAt: 1,
      updatedAt: 1,
    };
    render(
      <AutomationEditorPanel
        task={task}
        isNew={false}
        execError={null}
        models={[]}
        presets={[]}
        sessions={[]}
        onSave={onSave}
      />,
    );
    fireEvent.click(screen.getByText("保存任务"));
    await waitFor(() => expect(onSave).toHaveBeenCalledTimes(1));
    const saved = onSave.mock.calls[0][0] as AutomationTask;
    expect(saved.triggers).toHaveLength(2);
    expect(saved.triggers[1]).toEqual({ type: "every", intervalSeconds: 1800 });
  });

  it("petStore 按 nodeId 严格隔离 bindKind/bindId，切换节点不串旧会话", () => {
    purgeNodeLocalViewState("node-a");
    purgeNodeLocalViewState("node-b");
    notifyNodeScopeReset("node-a");
    usePetStore.getState().updateSettings({ bindKind: "session", bindId: "sess-a" });
    expect(usePetStore.getState().bindKind).toBe("session");
    expect(usePetStore.getState().bindId).toBe("sess-a");

    notifyNodeScopeReset("node-b");
    expect(usePetStore.getState().bindKind).toBe("active");
    expect(usePetStore.getState().bindId).toBe("");

    notifyNodeScopeReset("node-a");
    expect(usePetStore.getState().bindKind).toBe("session");
    expect(usePetStore.getState().bindId).toBe("sess-a");

    purgeNodeLocalViewState("node-a");
    purgeNodeLocalViewState("node-b");
  });

  it("HttpMioClient.resetSessionConfig 拉回真实配置，writeMemoryFile 拒绝/冲突显式抛错", async () => {
    const client = new HttpMioClient("http://127.0.0.1:9999", "");
    const http = (client as unknown as {
      http: { requestJson: ReturnType<typeof vi.fn>; getOptionalJson: ReturnType<typeof vi.fn> };
    }).http;
    http.requestJson = vi.fn(async (method: string, path: string) => {
      if (path.endsWith("/config/reset")) return { ok: true };
      if (path === "/memory/write") return { type: "rejected", reason: "名称包含非法字符" };
      if (path === "/memory/delete") return { type: "conflict" };
      return {};
    });
    http.getOptionalJson = vi.fn(async () => ({ id: "s1", config: { presetId: "default" } }));

    const cfg = await client.resetSessionConfig("s1");
    expect(cfg).toEqual({ presetId: "default" });

    await expect(
      client.writeMemoryFile({ type: "GLOBAL", id: "" }, "PROFILE", "../bad", "x"),
    ).rejects.toThrow("名称包含非法字符");
    await expect(
      client.deleteMemoryFile({ type: "GLOBAL", id: "" }, "PROFILE", "a.md"),
    ).rejects.toThrow("记忆版本冲突");
  });
});
