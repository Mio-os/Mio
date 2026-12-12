/**
 * 活体数据流可观测性（Flow Tap）标准协议模型：
 * 1:1 逐字对齐 `design/docs/Client-Server协议与API契约.md` §3.3、
 * JVM `FlowModules`/`FlowPhase`/`FlowPorts` 与 Rust `core-rs/crates/mio-model/src/flow.rs`。
 */

export const FLOW_MODULE_IDS = [
  "client",
  "inbox",
  "prompt",
  "memory",
  "knowledge",
  "compaction",
  "guard",
  "llm",
  "tools",
  "runtime",
  "subagent",
  "storage",
] as const;

export type FlowModuleId = (typeof FLOW_MODULE_IDS)[number];

export type FlowPhase =
  | "start"
  | "stream"
  | "wait"
  | "ok"
  | "deny"
  | "error"
  | "cancelled";

/** 标准模块针脚常量表（双核一致，未携带时前端平滑回退到模块主锚点）。 */
export const FLOW_PORTS = {
  STORAGE_PRESET: "preset",
  STORAGE_HISTORY: "history",
  STORAGE_SKILLS: "skills",
  STORAGE_MESSAGES: "storage.messages",
  MEMORY_RECALL: "recall",
  KNOWLEDGE_SEARCH: "search",
  TOOLS_CATALOG: "catalog",
  TOOLS_RESULT: "results",

  BUS_ASSEMBLE: "bus.assemble",
  BUS_PRESET: "bus.preset",
  BUS_HISTORY: "bus.history",
  BUS_MEMORY: "bus.memory",
  BUS_SKILLS: "bus.skills",
  BUS_TOOLS: "bus.tools",
  BUS_KNOWLEDGE: "bus.knowledge",
  BUS_TOOL_RESULT: "bus.tool_result",
  BUS_OUT: "bus.out",

  CLIENT_SEND: "client.send",
  CLIENT_THINKING: "client.thinking",
  CLIENT_REPLY: "client.reply",
  INBOX_INGRESS: "inbox.ingress",
  INBOX_TURN: "inbox.turn",
  LLM_REQUEST: "llm.request",
  LLM_THINKING: "llm.thinking",
  LLM_REPLY: "llm.reply",
  LLM_TOOL_CALL: "llm.tool_call",
  LLM_COMMIT: "llm.commit",

  TOOLS_DISPATCH: "tools.dispatch",
  TOOLS_EXEC: "tools.exec",
  TOOLS_SUBAGENT_RESULT: "tools.subagent_result",
  GUARD_APPROVAL: "guard.approval",
  GUARD_PERMISSION: "guard.permission",
  GUARD_HOOK: "guard.hook",
  COMPACTION_FOLD: "compaction.fold",
} as const;

export function isFlowModuleId(raw: string): raw is FlowModuleId {
  return (FLOW_MODULE_IDS as readonly string[]).includes(raw);
}

export function isTerminalFlowPhase(phase: string): boolean {
  return phase === "ok" || phase === "deny" || phase === "error" || phase === "cancelled";
}

export interface FlowSignal {
  flowId: string;
  seq: number;
  ts: number;
  sessionId?: string | null;
  parentSessionId?: string | null;
  runId?: string | null;
  from: string;
  to: string;
  fromPort?: string | null;
  toPort?: string | null;
  subTarget?: string | null;
  phase: FlowPhase | string;
  label: string;
  bytes?: number | null;
  count?: number | null;
  durationMs?: number | null;
  detail?: string | null;
}

export interface FlowSnapshot {
  topologyVersion: number;
  serverTimeMs: number;
  activeFlows: FlowSignal[];
  recentFlows: FlowSignal[];
}

export type FlowStreamScope = "session" | "global";

export interface FlowStreamHandlers {
  onSnapshot: (snapshot: FlowSnapshot) => void;
  onSignal: (signal: FlowSignal) => void;
  onHeartbeat?: (serverTimeMs: number) => void;
  onError?: (err: Error) => void;
}

/** 统一解析 `/api/v1/flow/stream` 的命名 SSE 帧并派发给调用方。 */
export function dispatchFlowSseFrame(
  eventName: string,
  data: string,
  handlers: FlowStreamHandlers,
) {
  if (!data) return;
  try {
    const parsed = JSON.parse(data) as Record<string, unknown>;
    if (eventName === "flow_snapshot") {
      handlers.onSnapshot({
        topologyVersion: Number(parsed.topologyVersion ?? 1),
        serverTimeMs: Number(parsed.serverTimeMs ?? Date.now()),
        activeFlows: Array.isArray(parsed.activeFlows) ? (parsed.activeFlows as FlowSignal[]) : [],
        recentFlows: Array.isArray(parsed.recentFlows) ? (parsed.recentFlows as FlowSignal[]) : [],
      });
    } else if (eventName === "flow_signal" || (!eventName && typeof parsed.flowId === "string")) {
      handlers.onSignal(parsed as unknown as FlowSignal);
    } else if (eventName === "heartbeat") {
      const ts = Number(
        parsed.timestampMs ??
          (parsed.event as Record<string, unknown> | undefined)?.serverTimeMs ??
          Date.now(),
      );
      handlers.onHeartbeat?.(ts);
    }
  } catch {
    // 忽略非 JSON 保活注释帧
  }
}
