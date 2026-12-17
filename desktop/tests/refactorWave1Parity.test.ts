import { describe, expect, it, vi } from "vitest";
import { getShellCapabilities, resolveSandboxSwitchState } from "@/api/capabilities";
import type { ModelInfo, Provider, ServerInfoResponse } from "@/api/types";
import { buildTraceTurns } from "@/features/chat/views/traceModel";
import {
  getVideoInputMode,
  isAutoVideoSupported,
  providerRequestEndpoint,
  resolveNativeWebSearchLabel,
  withVideoInputMode,
} from "@/features/provider/providerModelHelpers";
import { resolveToolGroupId } from "@/shared/tools/localToolMeta";
import { dispatchServerEvent } from "@/store/chatServerEvents";
import type { ChatState } from "@/store/chatStateTypes";

function mkProvider(partial: Partial<Provider>): Provider {
  return {
    id: "p1",
    name: "P",
    type: "Google",
    baseUrl: "",
    apiKey: "",
    path: "",
    enabled: true,
    ...partial,
  };
}

function mkModel(wireId: string, capabilityConfig = ""): ModelInfo {
  return {
    id: "m1",
    wireId,
    name: wireId,
    providerId: "p1",
    type: "CHAT",
    inputModalities: ["TEXT"],
    outputModalities: ["TEXT"],
    contextTokens: 128000,
    capabilityConfig,
  };
}

describe("Wave 1 Desktop parity & bug regressions", () => {
  it("aligns Google DEFAULT_PATHS to /models and enforces port/userInfo guards on auto video", () => {
    const googleDefault = mkProvider({ type: "Google", baseUrl: "", path: "" });
    const googleExplicit = mkProvider({ type: "Google", baseUrl: "", path: "/models" });
    expect(providerRequestEndpoint(googleDefault)).toBe(
      "https://generativelanguage.googleapis.com/v1beta/models",
    );
    expect(providerRequestEndpoint(googleExplicit)).toBe(providerRequestEndpoint(googleDefault));

    // 正例：Google 默认与显式 /models 均可正确识别原生搜索、自动视频与模式往返
    const gemini = mkModel("gemini-2.5-flash");
    expect(resolveNativeWebSearchLabel(googleDefault, "gemini-2.5-flash-preview-04-17")).toBe("Gemini");
    expect(resolveNativeWebSearchLabel(googleExplicit, "gemini-2.5-flash")).toBe("Gemini");
    expect(isAutoVideoSupported(googleDefault, gemini)).toBe(true);
    expect(isAutoVideoSupported(googleExplicit, gemini)).toBe(true);
    const saved = withVideoInputMode(gemini, googleDefault, "Enabled");
    expect(getVideoInputMode(saved, googleExplicit)).toBe("Enabled");

    // 反例：Google 非官方自定义端点、非官方端口与含 userInfo 的 DashScope 均必须拒判
    const customGoogle = mkProvider({
      type: "Google",
      baseUrl: "https://proxy.example.com/v1beta",
      path: "/models",
    });
    expect(resolveNativeWebSearchLabel(customGoogle, "gemini-2.5-flash")).toBeNull();
    expect(isAutoVideoSupported(customGoogle, gemini)).toBe(false);

    const dashOk = mkProvider({
      type: "OpenAI",
      baseUrl: "https://dashscope.aliyuncs.com:443/compatible-mode/v1",
      path: "/chat/completions",
    });
    const dashBadPort = mkProvider({
      type: "OpenAI",
      baseUrl: "https://dashscope.aliyuncs.com:8443/compatible-mode/v1",
      path: "/chat/completions",
    });
    const dashUserInfo = mkProvider({
      type: "OpenAI",
      baseUrl: "https://user:pass@dashscope.aliyuncs.com/compatible-mode/v1",
      path: "/chat/completions",
    });
    const qwen = mkModel("qwen3-vl-plus");
    expect(isAutoVideoSupported(dashOk, qwen)).toBe(true);
    expect(isAutoVideoSupported(dashBadPort, qwen)).toBe(false);
    expect(isAutoVideoSupported(dashUserInfo, qwen)).toBe(false);

    // 反例：OpenAI Responses 拒绝 gpt-5-nano 与误匹配名称
    const resp = mkProvider({ type: "OpenAIResponses", baseUrl: "", path: "" });
    expect(resolveNativeWebSearchLabel(resp, "gpt-5")).toBe("OpenAI");
    expect(resolveNativeWebSearchLabel(resp, "gpt-5-nano")).toBeNull();
    expect(resolveNativeWebSearchLabel(resp, "gpt-500")).toBeNull();
  });

  it("parses Rust tool/call args and tool/result preview/resultChars alongside legacy JVM fields", () => {
    const turns = buildTraceTurns([
      {
        seq: 1,
        ts: 1000,
        type: "turn/start",
        payload: { runId: "r-rust", modelWireId: "gpt-5" },
      },
      {
        seq: 2,
        ts: 1010,
        type: "tool/call",
        payload: { runId: "r-rust", callId: "c-rust", name: "workenv_read_file", args: '{"path":"a.rs"}' },
      },
      {
        seq: 3,
        ts: 1050,
        type: "tool/result",
        payload: {
          runId: "r-rust",
          callId: "c-rust",
          isError: false,
          resultChars: 128,
          preview: "fn main() {}",
        },
      },
      {
        seq: 4,
        ts: 1060,
        type: "tool/call",
        payload: { runId: "r-rust", callId: "c-jvm", name: "todo_read", arguments: "{}" },
      },
      {
        seq: 5,
        ts: 1080,
        type: "tool/result",
        payload: {
          runId: "r-rust",
          callId: "c-jvm",
          isError: false,
          bytes: 42,
          text: "legacy-jvm-output",
        },
      },
      {
        seq: 6,
        ts: 1100,
        type: "turn/end",
        payload: { runId: "r-rust", reason: "completed" },
      },
    ]);

    expect(turns).toHaveLength(1);
    const [rustSpan, jvmSpan] = turns[0].spans;
    expect(rustSpan.label).toBe("工具 · workenv_read_file");
    expect(rustSpan.sublabel).toBe("128 B");
    expect(rustSpan.detailText).toContain('{"path":"a.rs"}');
    expect(rustSpan.detailText).toContain("fn main() {}");
    expect(rustSpan.detailText).not.toContain("长结果已归档");

    expect(jvmSpan.label).toBe("工具 · todo_read");
    expect(jvmSpan.sublabel).toBe("42 B");
    expect(jvmSpan.detailText).toContain("legacy-jvm-output");
  });

  it("allows disabling strict sandbox on non-sandbox nodes while blocking enabling it", () => {
    const noSandboxNode: ServerInfoResponse = {
      name: "NoSandboxNode",
      version: "1.0.0",
      capabilities: ["core.chat", "workenv"],
      sandboxBackend: null,
      sandboxReady: false,
    };
    const sandboxNode: ServerInfoResponse = {
      name: "WinSandboxNode",
      version: "1.0.0",
      capabilities: ["core.chat", "workenv", "sandbox"],
      sandboxBackend: "windows-appcontainer",
      sandboxReady: true,
    };

    // 关键正反例：历史配置在无沙箱节点上已为 strict -> 必须可见且开关未禁用，允许切回 off，拒绝保持/开启 strict
    const stuckStrict = resolveSandboxSwitchState(noSandboxNode, true);
    expect(stuckStrict.supported).toBe(false);
    expect(stuckStrict.visible).toBe(true);
    expect(stuckStrict.switchDisabled).toBe(false);
    expect(stuckStrict.canEnable).toBe(false);
    expect(stuckStrict.canDisable).toBe(true);
    expect(stuckStrict.canChangeTo(false)).toBe(true);
    expect(stuckStrict.canChangeTo(true)).toBe(false);

    // 反例：无沙箱节点且当前 off -> 隐藏且禁止切入 strict
    const noSandboxOff = resolveSandboxSwitchState(noSandboxNode, false);
    expect(noSandboxOff.visible).toBe(false);
    expect(noSandboxOff.switchDisabled).toBe(true);
    expect(noSandboxOff.canChangeTo(true)).toBe(false);

    // 正例：具备沙箱能力的节点支持自由启停
    const supportedOff = resolveSandboxSwitchState(sandboxNode, false);
    expect(supportedOff.supported).toBe(true);
    expect(supportedOff.ready).toBe(true);
    expect(supportedOff.backendLabel).toBe("Windows AppContainer");
    expect(supportedOff.visible).toBe(true);
    expect(supportedOff.switchDisabled).toBe(false);
    expect(supportedOff.canChangeTo(true)).toBe(true);
    expect(supportedOff.canChangeTo(false)).toBe(true);

    // 单一 Tauri 检测真源在测试 Web 环境为 false
    expect(getShellCapabilities().isTauri).toBe(false);
  });

  it("resolves tool group IDs via declarative matchers and dispatches invalidate scopes via table", async () => {
    expect(resolveToolGroupId({ name: "url_content", description: "" })).toBe("webgrab");
    expect(resolveToolGroupId({ name: "code_exec", description: "" })).toBe("agent");
    expect(resolveToolGroupId({ name: "device_adb_shell", description: "" })).toBe("device");
    expect(resolveToolGroupId({ name: "mystery_tool", description: "" })).toBe("other");
    expect(resolveToolGroupId({ name: "device_adb_shell", group: "custom_override", description: "" })).toBe(
      "custom_override",
    );

    let state = {
      activeSessionId: "s1",
      activeWorkspaceId: "ws-old",
      backgroundRevision: 0,
      providers: [],
      workspaces: [],
    } as unknown as ChatState;
    const set = (partial: Partial<ChatState> | ((s: ChatState) => Partial<ChatState>)) => {
      const patch = typeof partial === "function" ? partial(state) : partial;
      state = { ...state, ...patch };
    };
    const get = () => state;
    const fakeClient = {
      listProviders: vi.fn().mockResolvedValue([{ id: "p1", name: "OpenAI" }]),
      listWorkspaces: vi.fn().mockResolvedValue([{ id: "ws-new", name: "New", path: "/tmp" }]),
    };

    dispatchServerEvent(
      set,
      get,
      fakeClient as never,
      { seq: 1, timestampMs: 100, event: { type: "invalidate", scope: "providers" } },
      () => {},
    );
    dispatchServerEvent(
      set,
      get,
      fakeClient as never,
      { seq: 2, timestampMs: 101, event: { type: "invalidate", scope: "background_jobs" } },
      () => {},
    );
    dispatchServerEvent(
      set,
      get,
      fakeClient as never,
      { seq: 3, timestampMs: 102, event: { type: "invalidate", scope: "workspace" } },
      () => {},
    );

    await Promise.resolve();
    await Promise.resolve();
    expect(fakeClient.listProviders).toHaveBeenCalledTimes(1);
    expect(state.backgroundRevision).toBe(1);
    expect(state.activeWorkspaceId).toBe("ws-new");
  });
});
