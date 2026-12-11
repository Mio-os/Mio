import type {
  GenerationStats,
  LiveViewInfo,
  PendingQuestionInfo,
  SessionPermission,
  TodoItemInfo,
  TokenUsage,
  ToolApprovalInfo,
} from "@/api/types";

export type ObserverNodeId =
  | "input"
  | "context"
  | "guard"
  | "llm"
  | "tools"
  | "subagent"
  | "storage";

export type ObserverEdgeId =
  | "input->context"
  | "context->guard"
  | "context->llm"
  | "guard->llm"
  | "llm->tools"
  | "tools->guard"
  | "tools->context"
  | "tools->subagent"
  | "llm->storage";

export type ObserverNodeStatus = "idle" | "active" | "waiting" | "done" | "error";

export interface ObserverNodeEvent {
  id: string;
  ts: number;
  kind: string;
  title: string;
  detail?: string;
  status?: "ok" | "running" | "warn" | "error";
  durationMs?: number;
}

export interface ObserverNodeRuntime {
  status: ObserverNodeStatus;
  count: number;
  lastActiveAt: number;
  summary: string;
  events: ObserverNodeEvent[];
}

export interface ObserverEdgeRuntime {
  count: number;
  lastFlowAt: number;
  label: string;
}

export interface ObserverHookRecord {
  id: string;
  ts: number;
  hookId: string;
  event: string;
  outcome: string;
  durationMs: number;
  detail?: string;
}

export interface ObserverFeedItem {
  seq: number;
  ts: number;
  type: string;
  nodeId?: ObserverNodeId;
  summary: string;
}

export interface SessionObserverState {
  running: boolean;
  phase: string;
  liveView: LiveViewInfo | null;
  liveUsage: TokenUsage | null;
  liveStats: GenerationStats | null;
  permissionMode: SessionPermission;
  approvals: ToolApprovalInfo[];
  questions: PendingQuestionInfo[];
  todos: TodoItemInfo[];
  pendingQueueCount: number;
  hooks: ObserverHookRecord[];
  nodes: Record<ObserverNodeId, ObserverNodeRuntime>;
  edges: Record<ObserverEdgeId, ObserverEdgeRuntime>;
  feed: ObserverFeedItem[];
  lastUpdatedAt: number;
}

export const ALL_OBSERVER_NODE_IDS: readonly ObserverNodeId[] = [
  "input",
  "context",
  "guard",
  "llm",
  "tools",
  "subagent",
  "storage",
];

export const MAX_NODE_EVENTS = 24;
export const MAX_FEED_ITEMS = 60;
export const MAX_HOOKS = 32;

function emptyNode(): ObserverNodeRuntime {
  return { status: "idle", count: 0, lastActiveAt: 0, summary: "待命", events: [] };
}

function emptyEdge(): ObserverEdgeRuntime {
  return { count: 0, lastFlowAt: 0, label: "" };
}

export function createEmptyObserverSession(): SessionObserverState {
  return {
    running: false,
    phase: "IDLE",
    liveView: null,
    liveUsage: null,
    liveStats: null,
    permissionMode: "GUARDED",
    approvals: [],
    questions: [],
    todos: [],
    pendingQueueCount: 0,
    hooks: [],
    nodes: {
      input: emptyNode(),
      context: emptyNode(),
      guard: emptyNode(),
      llm: emptyNode(),
      tools: emptyNode(),
      subagent: emptyNode(),
      storage: emptyNode(),
    },
    edges: {
      "input->context": emptyEdge(),
      "context->guard": emptyEdge(),
      "context->llm": emptyEdge(),
      "guard->llm": emptyEdge(),
      "llm->tools": emptyEdge(),
      "tools->guard": emptyEdge(),
      "tools->context": emptyEdge(),
      "tools->subagent": emptyEdge(),
      "llm->storage": emptyEdge(),
    },
    feed: [],
    lastUpdatedAt: 0,
  };
}

export function pushNodeEvent(
  prev: SessionObserverState,
  nodeId: ObserverNodeId,
  patch: Partial<ObserverNodeRuntime>,
  eventItem?: ObserverNodeEvent,
): SessionObserverState {
  const cur = prev.nodes[nodeId];
  const baseEvents = patch.events ?? cur.events;
  const nextEvents = eventItem
    ? [eventItem, ...baseEvents.filter((e) => e.id !== eventItem.id)].slice(0, MAX_NODE_EVENTS)
    : baseEvents;
  return {
    ...prev,
    nodes: {
      ...prev.nodes,
      [nodeId]: {
        ...cur,
        ...patch,
        count: patch.count ?? cur.count + (eventItem ? 1 : 0),
        events: nextEvents,
      },
    },
  };
}

export function pulseEdge(
  prev: SessionObserverState,
  edgeId: ObserverEdgeId,
  ts: number,
  label: string,
): SessionObserverState {
  const cur = prev.edges[edgeId];
  return {
    ...prev,
    edges: {
      ...prev.edges,
      [edgeId]: { count: cur.count + 1, lastFlowAt: ts, label },
    },
  };
}

export function settleActiveNodes(
  prev: SessionObserverState,
  terminalStatus: "done" | "error",
): SessionObserverState {
  const nextNodes = { ...prev.nodes };
  for (const id of ALL_OBSERVER_NODE_IDS) {
    if (nextNodes[id].status === "active" || nextNodes[id].status === "waiting") {
      nextNodes[id] = { ...nextNodes[id], status: terminalStatus };
    }
  }
  return { ...prev, nodes: nextNodes };
}

export function appendFeed(
  prev: SessionObserverState,
  item: ObserverFeedItem,
): SessionObserverState {
  return {
    ...prev,
    feed: [item, ...prev.feed].slice(0, MAX_FEED_ITEMS),
    lastUpdatedAt: item.ts,
  };
}
