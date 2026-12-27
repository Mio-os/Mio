import { act, render, renderHook, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { HttpTransport } from "@/api/httpTransport";
import type { MioBackendClient } from "@/api/mioClient";
import type { InstalledPluginRecord, Provider, ServerEventEnvelope } from "@/api/types";
import { InAppFilesModal } from "@/features/chat/composer/InAppFilesModal";
import { useProvidersSection } from "@/features/provider/useProvidersSection";
import { SkillsSection } from "@/features/skill/SkillsSection";
import { PluginUiPanel } from "@/features/tools/PluginUiPanel";
import {
  purgeAssistantAvatarCache,
  useAssistantAvatarMap,
} from "@/shared/media/assistantAvatar";
import {
  bumpConfigNodeEpoch,
  runCompressSession,
  runSetSessionAssistant,
} from "@/store/chatSessionConfigActions";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";
import { useWebAuthStore } from "@/store/webAuthStore";

function makeStream(chunks: string[]): ReadableStream<Uint8Array> {
  const enc = new TextEncoder();
  return new ReadableStream<Uint8Array>({
    start(controller) {
      for (const c of chunks) {
        controller.enqueue(enc.encode(c));
      }
      controller.close();
    },
  });
}

describe("Desktop/Web transport SSE & avatar lifecycle hardening", () => {
  afterEach(() => {
    vi.restoreAllMocks();
    purgeAssistantAvatarCache();
  });

  it("subscribeSse stops mid-batch on abort and flushes trailing EOF frame", async () => {
    const received: number[] = [];
    let unsub: (() => void) | null = null;
    const fetchMock = vi.spyOn(globalThis, "fetch").mockResolvedValueOnce({
      ok: true,
      status: 200,
      body: makeStream([
        'id: 1\ndata: {"seq":1,"timestampMs":1,"event":{"type":"invalidate","scope":"sessions"}}\n\n' +
          'id: 2\ndata: {"seq":2,"timestampMs":2,"event":{"type":"invalidate","scope":"messages"}}\n\n',
      ]),
    } as unknown as Response);

    const transport = new HttpTransport("http://127.0.0.1:8765", "tok");
    unsub = transport.subscribeSse(
      "/events",
      (env: ServerEventEnvelope) => {
        received.push(env.seq);
        if (env.seq === 1) unsub?.();
      },
      () => {},
    );

    await waitFor(() => expect(received.length).toBeGreaterThanOrEqual(1));
    await new Promise((r) => setTimeout(r, 40));
    expect(received).toEqual([1]);
    expect(fetchMock).toHaveBeenCalledTimes(1);

    // EOF 尾帧（无末尾双换行）也必须完整冲刷
    const eofReceived: number[] = [];
    fetchMock.mockResolvedValueOnce({
      ok: true,
      status: 200,
      body: makeStream([
        'id: 7\ndata: {"seq":7,"timestampMs":7,"event":{"type":"invalidate","scope":"sessions"}}',
      ]),
    } as unknown as Response);

    let unsub2: (() => void) | null = null;
    unsub2 = transport.subscribeSse(
      "/events",
      (env: ServerEventEnvelope) => {
        eofReceived.push(env.seq);
        unsub2?.();
      },
      () => {},
    );
    await waitFor(() => expect(eofReceived).toEqual([7]));
  });

  it("subscribeSse emits invalidate(all) on reconnect when prior connection had no data seq", async () => {
    const events: ServerEventEnvelope[] = [];
    const fetchMock = vi
      .spyOn(globalThis, "fetch")
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        body: makeStream([
          'data: {"seq":0,"timestampMs":1,"event":{"type":"heartbeat","serverTimeMs":1}}\n\n',
        ]),
      } as unknown as Response)
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        body: makeStream([
          'data: {"seq":0,"timestampMs":2,"event":{"type":"heartbeat","serverTimeMs":2}}\n\n',
        ]),
      } as unknown as Response);

    const transport = new HttpTransport("http://127.0.0.1:8765", "tok");
    let unsub: (() => void) | null = null;
    unsub = transport.subscribeSse(
      "/events",
      (env) => {
        events.push(env);
        if (env.event.type === "invalidate" && env.event.scope === "all") {
          unsub?.();
        }
      },
      () => {},
    );

    await waitFor(
      () =>
        expect(
          events.some((e) => e.event.type === "invalidate" && e.event.scope === "all"),
        ).toBe(true),
      { timeout: 3000 },
    );
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it("subscribeNamedSse flushes trailing EOF frame without losing last event", async () => {
    const frames: Array<{ event: string; data: string; id?: string }> = [];
    vi.spyOn(globalThis, "fetch").mockResolvedValueOnce({
      ok: true,
      status: 200,
      body: makeStream(['event: flow_snapshot\nid: 9\ndata: {"activeCount":1}']),
    } as unknown as Response);

    const transport = new HttpTransport("http://127.0.0.1:8765", "tok");
    let unsub: (() => void) | null = null;
    unsub = transport.subscribeNamedSse(
      "/flow/stream",
      (event, data, id) => {
        frames.push({ event, data, id });
        unsub?.();
      },
      () => {},
    );

    await waitFor(() => expect(frames).toHaveLength(1));
    expect(frames[0]).toEqual({
      event: "flow_snapshot",
      data: '{"activeCount":1}',
      id: "9",
    });
  });

  it("subscribeSse preserves monotonic lastSeq across seq=0 events, synthesizes invalidate(all) on seq rollback, and recovers hung streams via idle timeout", async () => {
    const events: ServerEventEnvelope[] = [];
    const seenLastEventIds: Array<string | undefined> = [];
    const errors: string[] = [];

    // 1st conn: receives seq=10, then synthetic seq=0 event (must NOT regress lastSeq), then hangs silently -> idle timeout!
    const hungStream = new ReadableStream<Uint8Array>({
      start(ctrl) {
        const enc = new TextEncoder();
        ctrl.enqueue(
          enc.encode(
            'id: 10\ndata: {"seq":10,"timestampMs":1,"event":{"type":"invalidate","scope":"sessions"}}\n\n' +
              'data: {"seq":0,"timestampMs":2,"event":{"type":"display_stats","sessionId":"s1","usage":{},"stats":{}}}\n\n',
          ),
        );
        // intentionally never closes to simulate half-open dead TCP socket
      },
    });
    // 2nd conn: must send Last-Event-ID: 10; server simulates restart with seq=1 -> must synthesize invalidate(all) before seq=1 and reset lastSeq to 1 (not stuck at 10)!
    const restartedStream = makeStream([
      'id: 1\ndata: {"seq":1,"timestampMs":3,"event":{"type":"invalidate","scope":"sessions"}}\n\n',
    ]);
    // 3rd conn: must send Last-Event-ID: 1 (proving lastSeq was reset on rollback, not stuck at 10)
    const resumedAfterRestartStream = makeStream([
      'id: 2\ndata: {"seq":2,"timestampMs":4,"event":{"type":"invalidate","scope":"sessions"}}\n\n',
    ]);

    vi.spyOn(globalThis, "fetch")
      .mockImplementationOnce(async (_url, init) => {
        seenLastEventIds.push((init?.headers as Record<string, string> | undefined)?.["Last-Event-ID"]);
        return { ok: true, status: 200, body: hungStream } as unknown as Response;
      })
      .mockImplementationOnce(async (_url, init) => {
        seenLastEventIds.push((init?.headers as Record<string, string> | undefined)?.["Last-Event-ID"]);
        return { ok: true, status: 200, body: restartedStream } as unknown as Response;
      })
      .mockImplementationOnce(async (_url, init) => {
        seenLastEventIds.push((init?.headers as Record<string, string> | undefined)?.["Last-Event-ID"]);
        return { ok: true, status: 200, body: resumedAfterRestartStream } as unknown as Response;
      });

    const transport = new HttpTransport("http://127.0.0.1:8765", "tok", {
      sseIdleTimeoutMs: 60,
    });
    let unsub: (() => void) | null = null;
    unsub = transport.subscribeSse(
      "/events",
      (env) => {
        events.push(env);
        if (env.seq === 2) {
          unsub?.();
        }
      },
      (err) => errors.push(err.message),
    );

    await waitFor(() => expect(events.some((e) => e.seq === 2)).toBe(true), { timeout: 5000 });
    expect(seenLastEventIds).toEqual([undefined, "10", "1"]);
    expect(errors.some((m) => m.includes("超时"))).toBe(true);
    const invIdx = events.findIndex((e) => e.event.type === "invalidate" && e.event.scope === "all");
    const seq1Idx = events.findIndex((e) => e.seq === 1);
    expect(invIdx).toBeGreaterThanOrEqual(0);
    expect(invIdx).toBeLessThan(seq1Idx);
  });

  it("assistantAvatar discards in-flight blob and avoids ObjectURL leak after purgeAssistantAvatarCache", async () => {
    let resolveBlob!: (blob: Blob) => void;
    const blobPromise = new Promise<Blob>((r) => {
      resolveBlob = r;
    });
    const createUrlSpy = vi
      .spyOn(URL, "createObjectURL")
      .mockReturnValue("blob:stale-avatar");
    const mockClient = {
      fetchAssistantAvatarBlob: vi.fn().mockReturnValue(blobPromise),
    } as unknown as MioBackendClient;

    function Probe() {
      const map = useAssistantAvatarMap(mockClient, "node-a", [
        { id: "a1", avatar: "assistant_assets/a1.png" },
      ]);
      return <div data-testid="avatar">{map.a1 ?? "none"}</div>;
    }

    const { getByTestId } = render(<Probe />);
    await waitFor(() =>
      expect(mockClient.fetchAssistantAvatarBlob).toHaveBeenCalledTimes(1),
    );

    // 切节点清理缓存推进代次，此时在飞请求才返回
    purgeAssistantAvatarCache();
    resolveBlob(new Blob([new Uint8Array([1, 2, 3])], { type: "image/png" }));
    await new Promise((r) => setTimeout(r, 30));

    expect(createUrlSpy).not.toHaveBeenCalled();
    expect(getByTestId("avatar").textContent).toBe("none");
  });

  it("PluginUiPanel never delivers stale in-flight RPC reply after switching plugins", async () => {
    let resolveInvoke!: (res: unknown) => void;
    const invokePromise = new Promise<unknown>((r) => {
      resolveInvoke = r;
    });
    const fetchPluginUiAsset = vi.fn().mockImplementation((id: string) =>
      Promise.resolve(new Blob([`<html><body>plugin-${id}</body></html>`], { type: "text/html" })),
    );
    const invokePluginUiAction = vi.fn().mockReturnValue(invokePromise);
    const mockClient = {
      fetchPluginUiAsset,
      invokePluginUiAction,
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: mockClient, activeNodeId: "n-plugin" });

    const makePlugin = (id: string): InstalledPluginRecord => ({
      dirPath: `/plugins/${id}`,
      enabled: true,
      uiEnabled: true,
      manifestJson: "{}",
      manifest: {
        id,
        name: `Plugin ${id}`,
        version: "1.0.0",
        description: "",
        entry: "main.js",
        permissions: [],
        tools: [],
        skills: [],
        mcpServers: [],
        hooks: [],
        config: [],
        ui: { entry: "index.html", title: `Plugin ${id}` },
      },
    });

    const { container, rerender } = render(<PluginUiPanel plugin={makePlugin("alpha")} />);
    await waitFor(() => expect(container.querySelector("iframe")).not.toBeNull());

    const iframeA = container.querySelector("iframe") as HTMLIFrameElement;
    const postSpyA = vi.fn();
    const fakeWinA = { postMessage: postSpyA } as unknown as Window;
    Object.defineProperty(iframeA, "contentWindow", { value: fakeWinA, configurable: true });

    window.dispatchEvent(
      new MessageEvent("message", {
        source: fakeWinA,
        data: { kind: "bridge-call", cmd: "invoke", reqId: "req-1", args: { fn: "secretOp", args: {} } },
      }),
    );
    await waitFor(() => expect(invokePluginUiAction).toHaveBeenCalledWith("alpha", "secretOp", {}));

    // 切到另一个插件 B，此时 alpha 的在飞 RPC 才返回
    rerender(<PluginUiPanel plugin={makePlugin("beta")} />);
    await waitFor(() => expect(fetchPluginUiAsset).toHaveBeenCalledWith("beta", "index.html"));
    await waitFor(() => expect(container.querySelector("iframe")).not.toBeNull());

    const iframeB = container.querySelector("iframe") as HTMLIFrameElement;
    const postSpyB = vi.fn();
    const fakeWinB = { postMessage: postSpyB } as unknown as Window;
    Object.defineProperty(iframeB, "contentWindow", { value: fakeWinB, configurable: true });

    resolveInvoke({ secret: "alpha-only" });
    await new Promise((r) => setTimeout(r, 30));

    expect(postSpyB).not.toHaveBeenCalled();
    expect(postSpyA).not.toHaveBeenCalled();
  });

  it("webAuthStore.login resets submitting=false and reports error when fetch rejects", async () => {
    useWebAuthStore.setState({
      phase: "locked",
      status: null,
      error: null,
      retryAfterSeconds: 0,
      submitting: false,
    });
    vi.spyOn(globalThis, "fetch").mockRejectedValueOnce(new Error("network down"));

    const ok = await useWebAuthStore.getState().login("admin", "secret", false);
    expect(ok).toBe(false);
    expect(useWebAuthStore.getState().submitting).toBe(false);
    expect(useWebAuthStore.getState().error).toBeTruthy();
  });

  it("pageCacheStore bounds sessionLogs cache to 16 sessions to prevent long-session OOM", async () => {
    usePageCacheStore.getState().switchNode("node-lru");
    const mockClient = {
      readSessionLogs: vi.fn().mockResolvedValue([]),
      listSubagentSessions: vi.fn().mockResolvedValue([]),
      listBackgroundJobs: vi.fn().mockResolvedValue([]),
      listNetworkLogs: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;

    for (let i = 0; i < 20; i += 1) {
      await usePageCacheStore
        .getState()
        .ensureSessionInsights(mockClient, "node-lru", `sess-${i}`, { force: true });
    }
    const keys = Object.keys(usePageCacheStore.getState().sessionLogs);
    expect(keys.length).toBeLessThanOrEqual(16);
    expect(keys).toContain("sess-19");
    usePageCacheStore.getState().switchNode("");
  });

  it("InAppFilesModal surfaces backend list failures instead of pretending empty", async () => {
    const mockClient = {
      listMediaImages: vi.fn().mockRejectedValue(new Error("media db locked")),
      listAttachmentDocuments: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;
    useNodeStore.setState({ activeNodeId: "node-err", client: mockClient });

    const { findByText } = render(
      <InAppFilesModal open onClose={() => {}} onConfirm={() => {}} />,
    );
    expect(await findByText(/图片列表加载失败.*media db locked/)).toBeTruthy();
  });

  it("SkillsSection surfaces unified skill catalog failures instead of silently swallowing", async () => {
    const mockClient = {
      listSkills: vi.fn().mockResolvedValue({ summaries: [], errorMessage: null }),
      listBundledSkills: vi.fn().mockResolvedValue([]),
      listWorkspaces: vi.fn().mockResolvedValue([]),
      getWorkspaceProjectSkills: vi.fn().mockResolvedValue([]),
      listUnifiedSkillsCatalog: vi.fn().mockRejectedValue(new Error("mcp catalog timeout")),
    } as unknown as MioBackendClient;
    useNodeStore.setState({ activeNodeId: "node-skill-err", client: mockClient });

    const { findByText } = render(<SkillsSection createSignal={0} />);
    expect(await findByText(/统一技能目录加载失败.*mcp catalog timeout/)).toBeTruthy();
  });

  it("useProvidersSection deduplicates rapid save clicks and rolls back failed enabled toggle", async () => {
    const prov: Provider = {
      id: "p1",
      name: "OpenAI",
      type: "OPENAI",
      kind: "MODEL",
      baseUrl: "https://api.openai.com/v1",
      path: "/chat/completions",
      apiKey: "sk-test",
      enabled: true,
      sortOrder: 0,
    };
    let resolveSave!: (p: Provider) => void;
    const upsertProvider = vi
      .fn()
      .mockImplementationOnce(
        () =>
          new Promise<Provider>((res) => {
            resolveSave = res;
          }),
      )
      .mockRejectedValueOnce(new Error("toggle save denied"));
    const mockClient = {
      listProviders: vi.fn().mockResolvedValue([prov]),
      listModels: vi.fn().mockResolvedValue([]),
      upsertProvider,
    } as unknown as MioBackendClient;
    useNodeStore.setState({ activeNodeId: "node-prov", client: mockClient });

    const { result } = renderHook(() => useProvidersSection(0));
    await waitFor(() => expect(result.current.draft?.id).toBe("p1"));

    // Synchronous double-click on save must only issue 1 upsertProvider call
    let p1Promise!: Promise<void>;
    let p2Promise!: Promise<void>;
    act(() => {
      p1Promise = result.current.handleSaveProvider();
      p2Promise = result.current.handleSaveProvider();
    });
    expect(upsertProvider).toHaveBeenCalledTimes(1);
    await act(async () => {
      resolveSave(prov);
      await Promise.all([p1Promise, p2Promise]);
    });
    expect(result.current.busy).toBe(false);

    // Failed handleToggleEnabled must roll back optimistic draft.enabled
    await act(async () => {
      await result.current.handleToggleEnabled(false);
    });
    expect(result.current.draft?.enabled).toBe(true);
    expect(result.current.error).toContain("toggle save denied");
  });

  it("runCompressSession deduplicates rapid calls and runSetSessionAssistant ignores stale rollback", async () => {
    bumpConfigNodeEpoch();
    useChatStore.setState({
      activeSessionId: "s-race",
      sessions: [
        {
          id: "s-race",
          title: "Race",
          assistantId: "a-init",
          pinned: false,
          createdAt: 1,
          updatedAt: 1,
          sessionType: "MAIN",
        },
      ],
      activeSubagents: [],
      viewedSubagent: null,
      bannerError: null,
    });

    let resolveCompress!: (r: { outcome: string; foldedCount: number; prunedCalls: number; freedTokens: number; chain: [] }) => void;
    const compressSession = vi.fn().mockImplementation(
      () =>
        new Promise((res) => {
          resolveCompress = res;
        }),
    );
    let rejectFirstAssistant!: (err: Error) => void;
    const setSessionAssistant = vi
      .fn()
      .mockImplementationOnce(
        () =>
          new Promise<void>((_res, rej) => {
            rejectFirstAssistant = rej;
          }),
      )
      .mockResolvedValueOnce(undefined);

    const mockClient = {
      compressSession,
      setSessionAssistant,
      getTimeline: vi.fn().mockResolvedValue({ messages: [], versions: {} }),
    } as unknown as MioBackendClient;

    // Double-tap compress must only trigger one RPC
    const c1 = runCompressSession(useChatStore.setState, useChatStore.getState, mockClient);
    const c2 = runCompressSession(useChatStore.setState, useChatStore.getState, mockClient);
    expect(compressSession).toHaveBeenCalledTimes(1);
    resolveCompress({ outcome: "SKIPPED", foldedCount: 0, prunedCalls: 0, freedTokens: 0, chain: [] });
    await Promise.all([c1, c2]);

    // Rapid switch a-init -> a-fail (slow reject) -> a-ok (fast resolve): stale reject must NOT revert a-ok
    const a1 = runSetSessionAssistant(useChatStore.setState, useChatStore.getState, mockClient, "a-fail");
    const a2 = runSetSessionAssistant(useChatStore.setState, useChatStore.getState, mockClient, "a-ok");
    await a2;
    expect(useChatStore.getState().sessions[0].assistantId).toBe("a-ok");
    rejectFirstAssistant(new Error("stale fail"));
    await a1;
    expect(useChatStore.getState().sessions[0].assistantId).toBe("a-ok");
  });
});
