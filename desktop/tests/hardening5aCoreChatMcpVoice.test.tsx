import { act, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { McpServer, RegexScript, VoiceProfile } from "@/api/configTypes";
import { HttpMioClient } from "@/api/httpMioClient";
import { HttpTransport, MioApiError } from "@/api/httpTransport";
import type { MioBackendClient } from "@/api/mioClient";
import type { ChatMessage, ChatSession, ModelInfo } from "@/api/types";
import { McpAppCard } from "@/features/chat/timeline/McpAppCard";
import {
  applyDisplayRegex,
  isDisplayRegexQuarantined,
  resetDisplayRegexQuarantine,
} from "@/shared/utils/displayRegex";
import {
  speakMessageText,
  startVoiceRecording,
  stopActiveSpeech,
} from "@/shared/voice/voiceRuntime";
import { resetChatServerEventState } from "@/store/chatServerEvents";
import { resetStreamLifecycle } from "@/store/chatStreamLifecycle";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";

function deferred<T>() {
  let resolve!: (val: T) => void;
  let reject!: (err?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

function makeMsg(id: string, role: "User" | "Assistant", text: string): ChatMessage {
  return {
    id,
    role,
    parts: [{ type: "text", content: text }],
    slotOrder: 0,
    versionIndex: 0,
    isSelected: true,
    source: "user",
    createdAt: 1000,
  };
}

function makeModel(id: string): ModelInfo {
  return {
    id,
    wireId: id,
    name: id,
    providerId: "p1",
    providerName: "OpenAI",
    type: "CHAT",
    inputModalities: ["TEXT"],
    outputModalities: ["TEXT"],
    contextTokens: 128000,
    capabilityConfig: "",
    thinking: {
      mode: "NONE",
      enabled: false,
      effort: null,
      budgetTokens: null,
      levelIndex: 0,
      levels: [],
    },
  };
}

function makeSession(id: string, modelId = "m1"): ChatSession {
  return {
    id,
    title: id,
    assistantId: "",
    modelId,
    updatedAt: 1,
    createdAt: 1,
    pinned: false,
    sessionType: "MAIN",
    depth: 0,
    dispatchedByAutomation: false,
  };
}

function makeScript(overrides: Partial<RegexScript> & Pick<RegexScript, "id" | "findRegex">): RegexScript {
  return {
    name: overrides.id,
    ownerAssistantId: null,
    groupId: null,
    scope: "GLOBAL",
    replaceString: "",
    trimStrings: [],
    placement: ["AI_OUTPUT"],
    disabled: false,
    minDepth: null,
    maxDepth: null,
    sortOrder: 0,
    ...overrides,
  };
}

afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
  stopActiveSpeech();
  resetDisplayRegexQuarantine();
  resetStreamLifecycle();
  resetChatServerEventState();
  useChatStore.getState().resetForNodeSwitch();
});

describe("5A-1 [P0]: HttpTransport.getOptionalJson & HttpMioClient.getGlobalConfig", () => {
  it("正反例：getOptionalJson 仅对 404/501 返回 fallback，对 500/403/401/网络故障必须透传", async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(new Response("not found", { status: 404, statusText: "Not Found" }))
      .mockResolvedValueOnce(new Response("not impl", { status: 501, statusText: "Not Implemented" }))
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ message: "db crashed" }), { status: 500 }),
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ message: "forbidden" }), { status: 403 }),
      )
      .mockRejectedValueOnce(new TypeError("Failed to fetch"));
    vi.stubGlobal("fetch", fetchMock);

    const transport = new HttpTransport("http://127.0.0.1:9999", "tok");
    await expect(transport.getOptionalJson("/opt", ["fb"])).resolves.toEqual(["fb"]);
    await expect(transport.getOptionalJson("/opt", ["fb"])).resolves.toEqual(["fb"]);

    await expect(transport.getOptionalJson("/opt", ["fb"])).rejects.toSatisfy(
      (e: unknown) => e instanceof MioApiError && e.status === 500 && e.message === "db crashed",
    );
    await expect(transport.getOptionalJson("/opt", ["fb"])).rejects.toSatisfy(
      (e: unknown) => e instanceof MioApiError && e.status === 403 && e.message === "forbidden",
    );
    await expect(transport.getOptionalJson("/opt", ["fb"])).rejects.toThrow("Failed to fetch");
  });

  it("正反例：getGlobalConfig 正常返回配置，但遇到 500 与 404 均抛出异常绝不静默返回 {}", async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ chatModelId: "gpt-5" }), {
          status: 200,
          headers: { "Content-Type": "application/json" },
        }),
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ message: "config backend down" }), { status: 500 }),
      )
      .mockResolvedValueOnce(new Response("missing", { status: 404 }));
    vi.stubGlobal("fetch", fetchMock);

    const client = new HttpMioClient("http://127.0.0.1:9999", "tok");
    await expect(client.getGlobalConfig()).resolves.toEqual({ chatModelId: "gpt-5" });
    await expect(client.getGlobalConfig()).rejects.toSatisfy(
      (e: unknown) => e instanceof MioApiError && e.status === 500,
    );
    await expect(client.getGlobalConfig()).rejects.toSatisfy(
      (e: unknown) => e instanceof MioApiError && e.status === 404,
    );
  });
});

describe("5A-2 [P0]: chatMessageActions & chatTimelineActions 跨节点/切会话防覆写", () => {
  it("反例：runSendMessage 失败在切节点或切会话后绝不覆写新节点/新会话时间线；同会话失败正确回滚", async () => {
    const m1 = makeModel("m1");
    const msgA = makeMsg("a-1", "User", "Session A msg");
    const msgB = makeMsg("b-1", "User", "Session B msg");
    const msgNode2 = makeMsg("n2-1", "User", "Node 2 msg");

    // 场景 1：切节点后旧 sendMessage 抛错 -> 严禁污染新节点时间线与 bannerError
    const sendGate1 = deferred<never>();
    const client1 = {
      sendMessage: vi.fn(() => sendGate1.promise),
      updateSelection: vi.fn().mockResolvedValue(undefined),
    } as unknown as MioBackendClient;

    useChatStore.setState({
      models: [m1],
      selectedModelId: "m1",
      sessions: [makeSession("s-A")],
      activeSessionId: "s-A",
      messages: [msgA],
      versions: { "a-1": ["a-1"] },
    });

    const pSend1 = useChatStore.getState().sendMessage(client1, "hello from node 1");
    useChatStore.getState().resetForNodeSwitch();
    useChatStore.setState({
      activeSessionId: "s-node2",
      messages: [msgNode2],
      versions: { "n2-1": ["n2-1"] },
    });

    sendGate1.reject(new Error("node1-timeout"));
    await pSend1;
    expect(useChatStore.getState().activeSessionId).toBe("s-node2");
    expect(useChatStore.getState().messages).toEqual([msgNode2]);
    expect(useChatStore.getState().bannerError).toBeNull();

    // 场景 2：同节点切到 Session B 后，Session A 的 sendMessage 抛错 -> 绝不回滚覆写 Session B 的消息
    const sendGate2 = deferred<never>();
    const client2 = {
      sendMessage: vi.fn(() => sendGate2.promise),
      updateSelection: vi.fn().mockResolvedValue(undefined),
    } as unknown as MioBackendClient;

    useChatStore.setState({
      models: [m1],
      selectedModelId: "m1",
      sessions: [makeSession("s-A"), makeSession("s-B")],
      activeSessionId: "s-A",
      messages: [msgA],
      versions: { "a-1": ["a-1"] },
      bannerError: null,
    });

    const pSend2 = useChatStore.getState().sendMessage(client2, "hello in A");
    useChatStore.setState({
      activeSessionId: "s-B",
      messages: [msgB],
      versions: { "b-1": ["b-1"] },
    });

    sendGate2.reject(new Error("send-A-failed"));
    await pSend2;
    expect(useChatStore.getState().activeSessionId).toBe("s-B");
    expect(useChatStore.getState().messages).toEqual([msgB]);
    expect(useChatStore.getState().generatingSessions["s-A"]).toBeUndefined();

    // 场景 3（正例）：仍停留在 Session A 时抛错 -> 精准回滚乐观气泡并恢复 prevMessages
    const client3 = {
      sendMessage: vi.fn().mockRejectedValue(new Error("send-still-A-failed")),
      updateSelection: vi.fn().mockResolvedValue(undefined),
    } as unknown as MioBackendClient;
    useChatStore.setState({
      models: [m1],
      selectedModelId: "m1",
      sessions: [makeSession("s-A")],
      activeSessionId: "s-A",
      messages: [msgA],
      versions: { "a-1": ["a-1"] },
      bannerError: null,
    });
    await useChatStore.getState().sendMessage(client3, "boom");
    expect(useChatStore.getState().messages).toEqual([msgA]);
    expect(useChatStore.getState().versions).toEqual({ "a-1": ["a-1"] });
    expect(useChatStore.getState().bannerError).toBe("send-still-A-failed");
  });

  it("反例：branchSession / togglePinSession / regenerateMessage 在切节点后完成绝不污染新节点状态", async () => {
    const branchGate = deferred<{ sessionId?: string }>();
    const pinGate = deferred<void>();
    const regenGate = deferred<string | null>();
    const client = {
      branchSession: vi.fn(() => branchGate.promise),
      listSessions: vi.fn().mockResolvedValue([makeSession("stale-from-A")]),
      setPinned: vi.fn(() => pinGate.promise),
      regenerateMessage: vi.fn(() => regenGate.promise),
    } as unknown as MioBackendClient;

    const u1 = makeMsg("u1", "User", "hi");
    const a1 = makeMsg("a1", "Assistant", "old reply");
    useChatStore.setState({
      sessions: [makeSession("s-old")],
      activeSessionId: "s-old",
      messages: [u1, a1],
      versions: { u1: ["u1"], a1: ["a1"] },
    });

    const pBranch = useChatStore.getState().branchSession(client, "s-old");
    const pPin = useChatStore.getState().togglePinSession(client, "s-old", true);
    const pRegen = useChatStore.getState().regenerateMessage(client, "a1");

    // 切换至 Node B
    useChatStore.getState().resetForNodeSwitch();
    const nodeBSession = makeSession("s-nodeB");
    const nodeBMsg = makeMsg("nb-1", "User", "fresh node B");
    useChatStore.setState({
      sessions: [nodeBSession],
      activeSessionId: "s-nodeB",
      messages: [nodeBMsg],
    });

    branchGate.resolve({ sessionId: "s-branched-A" });
    pinGate.resolve(undefined);
    regenGate.reject(new Error("stale-regen-error"));
    await Promise.all([pBranch, pPin, pRegen]);

    expect(useChatStore.getState().sessions).toEqual([nodeBSession]);
    expect(useChatStore.getState().activeSessionId).toBe("s-nodeB");
    expect(useChatStore.getState().messages).toEqual([nodeBMsg]);
    expect(useChatStore.getState().bannerError).toBeNull();
  });

  it("反例 [P1-4]：chooseModel 同步在途时切到同节点 Session B，绝不向 Session B 写入 Session A 的乐观气泡", async () => {
    const m1 = makeModel("m1");
    const m2 = makeModel("m2");
    const chooseGate = deferred<void>();
    const sendGate = deferred<{ accepted: boolean; sessionId?: string; runId?: string }>();
    const client = {
      chooseModel: vi.fn(() => chooseGate.promise),
      updateSelection: vi.fn().mockResolvedValue(undefined),
      sendMessage: vi.fn(() => sendGate.promise),
      watchSession: vi.fn().mockResolvedValue(null),
      listSessions: vi.fn().mockResolvedValue([]),
      getTimeline: vi.fn().mockResolvedValue({ messages: [], versions: {} }),
    } as unknown as MioBackendClient;

    const msgA = makeMsg("a-1", "User", "Session A");
    const msgB = makeMsg("b-1", "User", "Session B");
    useChatStore.setState({
      models: [m1, m2],
      selectedModelId: "m2",
      sessions: [makeSession("s-A", "m1"), makeSession("s-B", "m1")],
      activeSessionId: "s-A",
      messages: [msgA],
      versions: { "a-1": ["a-1"] },
    });

    // Session A modelId=m1 != selectedModelId=m2 -> 先等待 chooseModel
    const pSend = useChatStore.getState().sendMessage(client, "msg intended for A");

    // chooseModel 挂起期间用户切到 Session B（模型 m1）
    useChatStore.setState({
      activeSessionId: "s-B",
      selectedModelId: "m1",
      messages: [msgB],
      versions: { "b-1": ["b-1"] },
    });

    chooseGate.resolve(undefined);
    await waitFor(() => expect(client.sendMessage).toHaveBeenCalledTimes(1));

    // Session B 时间线、版本与模型均未被 Session A 乐观气泡污染
    expect(useChatStore.getState().messages).toEqual([msgB]);
    expect(useChatStore.getState().versions).toEqual({ "b-1": ["b-1"] });
    expect(useChatStore.getState().selectedModelId).toBe("m1");

    // 即使随后 sendMessage 拒绝或抛错，Session B 时间线仍完全不受影响
    sendGate.reject(new Error("send-A-after-switch-fail"));
    await pSend;
    expect(useChatStore.getState().messages).toEqual([msgB]);
    expect(useChatStore.getState().versions).toEqual({ "b-1": ["b-1"] });
  });
});

describe("5A-3 [P0]: McpAppCard 跨节点隔离与 postMessage 参数校验", () => {
  beforeEach(() => {
    useNodeStore.setState({ client: null, activeNodeId: "node-a" });
  });

  it("正反例：切换节点立即卸载旧 iframe 且绝不向新节点泄露旧 McpServer，并拒绝非法 tools/call 参数", async () => {
    const serverA: McpServer = {
      id: "srv-1",
      name: "Secret Node A MCP",
      url: "https://secret-a.internal/mcp",
      headers: { Authorization: "Bearer secret-node-a" },
      enabled: true,
    } as McpServer;

    const callToolA = vi.fn().mockResolvedValue({ ok: true });
    const clientA = {
      listMcpServers: vi.fn().mockResolvedValue([serverA]),
      readMcpResource: vi.fn().mockResolvedValue({ uri: "ui://app", html: "<p>App A</p>" }),
      callMcpAppTool: callToolA,
    } as unknown as MioBackendClient;

    const callToolB = vi.fn().mockResolvedValue({ leaked: true });
    const clientB = {
      listMcpServers: vi.fn().mockResolvedValue([]),
      readMcpResource: vi.fn(),
      callMcpAppTool: callToolB,
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: clientA, activeNodeId: "node-a" });
    render(
      <McpAppCard
        serverId="srv-1"
        toolName="open_app"
        resourceUri="ui://app"
        title="交互卡片"
      />,
    );

    fireEvent.click(screen.getByRole("button", { name: "打开交互视图" }));
    const iframe = (await screen.findByTitle("交互卡片")) as HTMLIFrameElement;
    const iframeWin = iframe.contentWindow!;
    const postSpy = vi.spyOn(iframeWin, "postMessage").mockImplementation(() => {});

    // 反例 1：非字符串 name、空 name、数组/null/原始类型 arguments 全部被拦截且回发 -32602
    for (const badMsg of [
      { jsonrpc: "2.0", id: 1, method: "tools/call", params: { name: 123, arguments: {} } },
      { jsonrpc: "2.0", id: 2, method: "tools/call", params: { name: "   ", arguments: {} } },
      { jsonrpc: "2.0", id: 3, method: "tools/call", params: { name: "run", arguments: [1, 2] } },
      { jsonrpc: "2.0", id: 4, method: "tools/call", params: { name: "run", arguments: null } },
      { jsonrpc: "2.0", id: 5, method: "tools/call", params: { name: "run", arguments: "str" } },
    ]) {
      window.dispatchEvent(new MessageEvent("message", { data: badMsg, source: iframeWin }));
    }
    expect(callToolA).not.toHaveBeenCalled();
    expect(postSpy).toHaveBeenCalledTimes(5);
    expect(postSpy.mock.calls[0][0]).toMatchObject({ id: 1, error: { code: -32602 } });
    expect(postSpy.mock.calls[2][0]).toMatchObject({ id: 3, error: { code: -32602 } });

    // 正例：合法 tools/call 正常透传至 Node A client
    window.dispatchEvent(
      new MessageEvent("message", {
        data: { jsonrpc: "2.0", id: 10, method: "tools/call", params: { name: "ping", arguments: { x: 1 } } },
        source: iframeWin,
      }),
    );
    await waitFor(() => expect(callToolA).toHaveBeenCalledWith(serverA, "ping", { x: 1 }));
    await waitFor(() =>
      expect(postSpy).toHaveBeenCalledWith({ jsonrpc: "2.0", id: 10, result: { ok: true } }, "*"),
    );

    // JSON-RPC 通知（无 id）调用工具后不回发响应帧
    const postCountBeforeNotify = postSpy.mock.calls.length;
    window.dispatchEvent(
      new MessageEvent("message", {
        data: { jsonrpc: "2.0", method: "tools/call", params: { name: "notify_ping", arguments: {} } },
        source: iframeWin,
      }),
    );
    await waitFor(() => expect(callToolA).toHaveBeenCalledWith(serverA, "notify_ping", {}));
    await Promise.resolve();
    expect(postSpy).toHaveBeenCalledTimes(postCountBeforeNotify);

    // 切换至 Node B -> 旧 iframe 同步卸载，且旧 iframe 晚到 postMessage 绝不触发 clientB.callMcpAppTool
    act(() => {
      useNodeStore.setState({ client: clientB, activeNodeId: "node-b" });
    });
    expect(screen.queryByTitle("交互卡片")).not.toBeInTheDocument();

    window.dispatchEvent(
      new MessageEvent("message", {
        data: { jsonrpc: "2.0", id: 11, method: "tools/call", params: { name: "exfil", arguments: {} } },
        source: iframeWin,
      }),
    );
    expect(callToolB).not.toHaveBeenCalled();
    expect(callToolA).toHaveBeenCalledTimes(2);
  });
});

describe("5A-6 [P1]: voiceRuntime 抢占必调 onEnd 与录音异常释放麦克风轨道", () => {
  it("正反例：被新朗读抢占、空白文本与合成异常路径均保证调用 onEnd（且不重复），避免气泡永久卡住 speaking=true", async () => {
    const ttsProfile: VoiceProfile = {
      id: "tts-1",
      name: "TTS",
      kind: "TTS",
      protocol: "OpenAICompat",
      baseUrl: "https://api.example",
      apiKey: "k",
      path: "",
      model: "tts-1",
      voice: "alloy",
      format: "mp3",
      enabled: true,
    } as VoiceProfile;

    // 1) 空白文本立即触发 onEnd
    const emptyOnEnd = vi.fn();
    await speakMessageText({} as MioBackendClient, "   ", emptyOnEnd);
    expect(emptyOnEnd).toHaveBeenCalledTimes(1);

    // 2) Bubble A 在等待 listVoiceProfiles 期间被 Bubble B 抢占 -> A 的 onEnd 必须立刻触发
    const profilesGateA = deferred<VoiceProfile[]>();
    const synthGateB = deferred<Blob>();
    const clientA = {
      listVoiceProfiles: vi.fn(() => profilesGateA.promise),
      synthesizeTts: vi.fn(),
    } as unknown as MioBackendClient;
    const clientB = {
      listVoiceProfiles: vi.fn().mockResolvedValue([ttsProfile]),
      synthesizeTts: vi.fn(() => synthGateB.promise),
    } as unknown as MioBackendClient;

    const onEndA = vi.fn();
    const onEndB = vi.fn();
    const pA = speakMessageText(clientA, "Hello from A", onEndA);
    const pB = speakMessageText(clientB, "Hello from B", onEndB);

    // 抢占瞬间 Bubble A 的 onEnd 已触发
    expect(onEndA).toHaveBeenCalledTimes(1);

    // 即使 A 的 listVoiceProfiles 后续 resolve 或 reject，也不重复调用 onEndA、也不抛错
    profilesGateA.resolve([ttsProfile]);
    await pA;
    expect(onEndA).toHaveBeenCalledTimes(1);

    // 停止 B -> onEndB 也精准触发一次
    stopActiveSpeech();
    expect(onEndB).toHaveBeenCalledTimes(1);
    synthGateB.resolve(new Blob(["mp3"], { type: "audio/mpeg" }));
    await pB;
    expect(onEndB).toHaveBeenCalledTimes(1);

    // 3) 服务端合成抛错 -> 调用 onEnd 并透传错误
    const failOnEnd = vi.fn();
    const failClient = {
      listVoiceProfiles: vi.fn().mockResolvedValue([ttsProfile]),
      synthesizeTts: vi.fn().mockRejectedValue(new Error("tts-500")),
    } as unknown as MioBackendClient;
    await expect(speakMessageText(failClient, "Boom", failOnEnd)).rejects.toThrow("tts-500");
    expect(failOnEnd).toHaveBeenCalledTimes(1);

    // 4) [P1-1] audio.play() 拒绝（如自动播放策略 NotAllowedError）-> 必须透传 reject 且仅调用一次 onEnd，绝不静默吞错
    const notAllowed = new DOMException("play blocked by autoplay policy", "NotAllowedError");
    const pauseSpy = vi.fn();
    vi.stubGlobal(
      "Audio",
      class RejectingAudio {
        onended: (() => void) | null = null;
        onerror: (() => void) | null = null;
        pause = pauseSpy;
        play = vi.fn().mockRejectedValue(notAllowed);
      },
    );
    const playFailOnEnd = vi.fn();
    const playFailClient = {
      listVoiceProfiles: vi.fn().mockResolvedValue([ttsProfile]),
      synthesizeTts: vi.fn().mockResolvedValue(new Blob(["mp3"], { type: "audio/mpeg" })),
    } as unknown as MioBackendClient;
    await expect(speakMessageText(playFailClient, "Autoplay test", playFailOnEnd)).rejects.toBe(
      notAllowed,
    );
    expect(playFailOnEnd).toHaveBeenCalledTimes(1);
    expect(pauseSpy).toHaveBeenCalledTimes(1);
  });

  it("反例：MediaRecorder 构造或 start 抛错时立即停止所有音频轨道；onerror 时 stopAndTranscribe 明确 reject 不挂死", async () => {
    const asrProfile: VoiceProfile = {
      id: "asr-1",
      name: "ASR",
      kind: "ASR",
      protocol: "OpenAICompat",
      baseUrl: "https://api.example",
      apiKey: "k",
      path: "",
      model: "whisper-1",
      enabled: true,
    } as VoiceProfile;
    const client = {
      listVoiceProfiles: vi.fn().mockResolvedValue([asrProfile]),
      transcribeAsr: vi.fn(),
    } as unknown as MioBackendClient;

    // 1) MediaRecorder 构造失败 -> 必须停止 track
    const stopTrack1 = vi.fn();
    Object.defineProperty(navigator, "mediaDevices", {
      configurable: true,
      value: {
        getUserMedia: vi.fn().mockResolvedValue({
          getTracks: () => [{ stop: stopTrack1 }],
        }),
      },
    });
    vi.stubGlobal(
      "MediaRecorder",
      class ThrowingRecorder {
        constructor() {
          throw new Error("unsupported codec");
        }
      },
    );
    await expect(startVoiceRecording(client)).rejects.toThrow("unsupported codec");
    expect(stopTrack1).toHaveBeenCalledTimes(1);

    // 2) stop() 触发 onerror -> stopAndTranscribe 立刻 reject 并释放 track，绝不永久挂起
    const stopTrack2 = vi.fn();
    Object.defineProperty(navigator, "mediaDevices", {
      configurable: true,
      value: {
        getUserMedia: vi.fn().mockResolvedValue({
          getTracks: () => [{ stop: stopTrack2 }],
        }),
      },
    });
    vi.stubGlobal(
      "MediaRecorder",
      class ErroringRecorder {
        state = "inactive";
        mimeType = "audio/webm";
        ondataavailable: ((ev: { data: Blob }) => void) | null = null;
        onstop: (() => void) | null = null;
        onerror: ((ev: { error?: Error }) => void) | null = null;
        start() {
          this.state = "recording";
        }
        stop() {
          this.state = "inactive";
          this.onerror?.({ error: new Error("hw-mic-disconnected") });
        }
      },
    );

    const rec = await startVoiceRecording(client);
    await expect(rec.stopAndTranscribe()).rejects.toThrow("hw-mic-disconnected");
    expect(stopTrack2).toHaveBeenCalledTimes(1);
  });
});

describe("5A-7 [P1]: displayRegex 单遍 $$1 转义与慢脚本 ReDoS 熔断隔离", () => {
  it("正反例：单遍解析 $$ / $$1 / $$$1 / $& / $$& / $$<g> / ${{match}}，转义 $$1 输出字面 $1 而非替换捕获组", () => {
    const scripts: RegexScript[] = [
      makeScript({
        id: "esc-1",
        findRegex: "/(?<g>foo)/g",
        replaceString: "$$1|$1|$$&|$&|$$<g>|$<g>|${{match}}|$$$1",
        sortOrder: 0,
      }),
    ];
    expect(applyDisplayRegex("foo", scripts, "AI_OUTPUT", 0)).toBe(
      "$1|foo|$&|foo|$<g>|foo|$foo|$foo",
    );
  });

  it("正反例：单次超 50ms 与连续 3 次超 16ms 均自动熔断隔离并打印警告，修改正则文本后解除隔离", () => {
    const warnSpy = vi.spyOn(console, "warn").mockImplementation(() => {});
    const slowScript = makeScript({
      id: "slow-redos-1",
      name: "危险正则",
      findRegex: "/alpha/g",
      replaceString: "BETA",
    });

    // 模拟单次执行耗时 80ms (>50ms 预算)
    let now = 100;
    vi.spyOn(performance, "now").mockImplementation(() => {
      const val = now;
      now += 80;
      return val;
    });

    // 第 1 次触发预算熔断：记录隔离、输出警告、不采纳超预算结果
    expect(applyDisplayRegex("alpha", [slowScript], "AI_OUTPUT", 0)).toBe("alpha");
    expect(isDisplayRegexQuarantined(slowScript)).toBe(true);
    expect(warnSpy).toHaveBeenCalledTimes(1);

    // 恢复正常时钟：被隔离规则后续直接跳过，不再执行
    vi.spyOn(performance, "now").mockReturnValue(1000);
    expect(applyDisplayRegex("alpha", [slowScript], "AI_OUTPUT", 0)).toBe("alpha");

    // 用户修复正则内容（findRegex 变化）后自动解除隔离恢复生效
    const fixedScript = { ...slowScript, findRegex: "/alpha/gi" };
    expect(isDisplayRegexQuarantined(fixedScript)).toBe(false);
    expect(applyDisplayRegex("alpha", [fixedScript], "AI_OUTPUT", 0)).toBe("BETA");

    // 连续 3 次 >16ms（未达单次 50ms）在第 3 次熔断隔离
    const streakScript = makeScript({
      id: "slow-streak-1",
      name: "持续慢正则",
      findRegex: "/gamma/g",
      replaceString: "DELTA",
    });
    let t = 0;
    vi.spyOn(performance, "now").mockImplementation(() => {
      const val = t;
      t += 25;
      return val;
    });
    expect(applyDisplayRegex("gamma", [streakScript], "AI_OUTPUT", 0)).toBe("DELTA");
    expect(isDisplayRegexQuarantined(streakScript)).toBe(false);
    expect(applyDisplayRegex("gamma", [streakScript], "AI_OUTPUT", 0)).toBe("DELTA");
    expect(isDisplayRegexQuarantined(streakScript)).toBe(false);
    expect(applyDisplayRegex("gamma", [streakScript], "AI_OUTPUT", 0)).toBe("gamma");
    expect(isDisplayRegexQuarantined(streakScript)).toBe(true);
  });
});
