import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { MioBackendClient } from "@/api/mioClient";
import { ConfirmDialog } from "@/designsystem";
import { dispatchServerEvent } from "@/store/chatServerEvents";
import type { ChatState } from "@/store/chatStateTypes";
import { usePageCacheStore } from "@/store/pageCacheStore";

afterEach(() => {
  cleanup();
  usePageCacheStore.getState().switchNode("");
});

describe("Desktop API resilience & 32-scope SSE invalidation", () => {
  it("resets usageLoading to false when getUsageStats returns null (prevents permanent HomePage skeleton)", async () => {
    const fakeClient = {
      getUsageStats: vi.fn().mockResolvedValue(null),
    } as unknown as MioBackendClient;

    usePageCacheStore.getState().switchNode("node-null-usage");
    const result = await usePageCacheStore.getState().ensureUsageStats(fakeClient, "node-null-usage", true);

    expect(result).toBeNull();
    expect(usePageCacheStore.getState().usageLoading).toBe(false);
  });

  it("bumps scopeRevisions and updates core slices for providers, assistants, active_automations, and settings scopes", async () => {
    usePageCacheStore.getState().switchNode("node-sse");
    let state: Partial<ChatState> = {
      activeSessionId: "s1",
      backgroundRevision: 0,
      providers: [],
      assistants: [],
      models: [],
    };
    const set = (updater: Partial<ChatState> | ((s: ChatState) => Partial<ChatState>)) => {
      const patch = typeof updater === "function" ? updater(state as ChatState) : updater;
      state = { ...state, ...patch };
    };
    const get = () => state as ChatState;

    const fakeClient = {
      listProviders: vi.fn().mockResolvedValue([{ id: "p1", name: "OpenAI" }]),
      listAssistants: vi.fn().mockResolvedValue([{ id: "a1", name: "默认助手" }]),
      listModels: vi.fn().mockResolvedValue([{ id: "m1", name: "gpt-4o", type: "CHAT" }]),
    } as unknown as MioBackendClient;

    for (const scope of ["providers", "assistants", "active_automations", "knowledge", "memory", "user_profile"]) {
      dispatchServerEvent(
        set as never,
        get,
        fakeClient,
        {
          seq: 1,
          timestampMs: Date.now(),
          event: { type: "invalidate", scope },
        } as never,
        () => {},
      );
    }

    await waitFor(() => {
      expect(state.providers).toHaveLength(1);
      expect(state.assistants).toHaveLength(1);
    });
    expect(state.backgroundRevision).toBe(1);
    const revs = usePageCacheStore.getState().scopeRevisions;
    expect(revs.providers).toBe(1);
    expect(revs.assistants).toBe(1);
    expect(revs.active_automations).toBe(1);
    expect(revs.knowledge).toBe(1);
    expect(revs.memory).toBe(1);
    expect(revs.user_profile).toBe(1);
  });

  it("catches rejected async onConfirm in ConfirmDialog and displays readable error instead of unhandled rejection", async () => {
    const onConfirm = vi.fn().mockRejectedValue(new Error("HTTP 500: 删除失败"));
    render(
      <ConfirmDialog
        open
        title="删除工作环境"
        description="确认删除？"
        confirmLabel="删除"
        danger
        onConfirm={onConfirm}
        onClose={() => {}}
      />,
    );

    fireEvent.click(screen.getByRole("button", { name: "删除" }));

    await waitFor(() => {
      expect(screen.getByText("HTTP 500: 删除失败")).toBeTruthy();
    });
    expect(onConfirm).toHaveBeenCalledTimes(1);
  });
});
