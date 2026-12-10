export interface HealthResponse {
  ok: boolean;
  protocolVersion: number;
}

export interface ServerInfoResponse {
  nodeId: string;
  name: string;
  osName: string;
  arch: string;
  protocolVersion: number;
  capabilities: string[];
  platform: string;
  runtimeMode: string;
}

/** 侧边栏主角：真实宿主机工作区（对齐 `core/model/Workspace.kt`）。 */
export interface Workspace {
  id: string;
  name: string;
  path: string;
  avatar: string;
  createdAt: number;
  updatedAt: number;
}

/** 可选挂载的角色卡/提示词模板（不再作为顶层工作区或会话过滤项）。 */
export interface Assistant {
  id: string;
  name: string;
  avatar: string;
  description: string;
  firstMessage?: string;
}

export interface SessionConfig {
  workspaceId?: string;
  workDir?: string;
}

export interface ChatSession {
  id: string;
  title: string;
  assistantId: string;
  modelId?: string | null;
  createdAt: number;
  updatedAt: number;
  pinned: boolean;
  parentSessionId?: string | null;
  config?: SessionConfig | null;
  sessionType: "MAIN" | "SUBAGENT";
  depth: number;
}

export interface Provider {
  id: string;
  name: string;
  type: "OpenAI" | "OpenAIResponses" | "Google" | "Claude" | string;
  enabled: boolean;
  kind: "MODEL" | "VOICE";
}

export interface ModelInfo {
  id: string;
  wireId: string;
  name: string;
  providerId: string;
  providerName: string;
  type: "CHAT" | "EMBEDDING" | "IMAGE" | "RERANK" | "TTS" | "ASR" | string;
  contextTokens?: number;
}

export type ChatRole = "User" | "Assistant";

export type ChatMessagePart =
  | {
      type: "thinking";
      content: string;
      createdAt?: number;
      finishedAt?: number | null;
      signature?: string | null;
    }
  | {
      type: "text";
      content: string;
    }
  | {
      type: "tool";
      name: string;
      content?: string;
      arguments?: string;
      running?: boolean;
      toolCallId?: string | null;
    }
  | {
      type: "hook";
      hookId: string;
      stage: string;
      title: string;
      detail?: string;
      status?: string;
      durationMs?: number | null;
      running?: boolean;
    }
  | {
      type: "image";
      url: string;
    }
  | {
      type: "document";
      url: string;
      fileName: string;
    }
  | {
      type: "summary";
      content: string;
      foldedFromId: string;
      foldedToId: string;
      createdAt?: number;
    }
  | {
      type: "deliverable";
      path: string;
      description: string;
    }
  | {
      type: "a2ui";
      raw: string;
    }
  | {
      type: "web_search";
      report?: unknown;
    }
  | {
      type: "mcp_app";
      serverId: string;
      toolName: string;
      resourceUri: string;
      title?: string;
    };

export interface TokenUsage {
  promptTokens?: number;
  completionTokens?: number;
  totalTokens?: number;
}

export interface GenerationStats {
  durationMs?: number;
  firstTokenMs?: number;
  tokensPerSecond?: number;
}

export interface ChatMessage {
  id: string;
  role: ChatRole;
  parts: ChatMessagePart[];
  slotId?: string | null;
  slotOrder?: number;
  versionIndex?: number;
  isSelected?: boolean;
  modelId?: string | null;
  source?: string;
  createdAt: number;
  finishedAt?: number | null;
  usage?: TokenUsage | null;
  stats?: GenerationStats | null;
}

export interface SessionTimeline {
  messages: ChatMessage[];
  versions: Record<string, string[]>;
}

export type PartPatch =
  | { type: "append_text"; index: number; delta: string }
  | { type: "append_thinking"; index: number; delta: string; finishedAt?: number | null }
  | { type: "append_part"; part: ChatMessagePart }
  | { type: "replace_part"; index: number; part: ChatMessagePart }
  | { type: "reset"; parts: ChatMessagePart[] };

export type ServerEvent =
  | { type: "heartbeat"; serverTimeMs: number; resumed?: boolean }
  | {
      type: "invalidate";
      scope: string;
      id?: string | null;
      replyId?: string | null;
      message?: ChatMessage | null;
      versions?: string[] | null;
    }
  | { type: "display_started"; sessionId: string; replyId?: string | null }
  | { type: "display_ended"; sessionId: string; replyId?: string | null }
  | { type: "display_failed"; sessionId: string; message: string; runId?: string | null }
  | {
      type: "display_parts";
      sessionId: string;
      replyId?: string | null;
      parts: ChatMessagePart[];
    }
  | {
      type: "display_parts_delta";
      sessionId: string;
      replyId?: string | null;
      baseRev: number;
      rev: number;
      ops: PartPatch[];
    }
  | {
      type: "display_stats";
      sessionId: string;
      replyId?: string | null;
      usage: TokenUsage;
      stats: GenerationStats;
    }
  | {
      type: "live_state";
      sessionId: string;
      running: boolean;
      live?: {
        replyId?: string | null;
        phase?: string;
        retry?: { attempt: number; maxAttempts: number; reason: string; delayMs: number } | null;
      } | null;
    }
  | { type: string; [key: string]: unknown };

export interface ServerEventEnvelope {
  seq: number;
  timestampMs: number;
  event: ServerEvent;
}

export interface SendChatRequest {
  sessionId: string | null;
  workspaceId?: string;
  assistantId?: string;
  modelId: string;
  text: string;
  requestId: string;
}

export interface SendChatResponse {
  accepted: boolean;
  sessionId: string;
  runId: string;
  queued: boolean;
  message?: string | null;
}

export interface SavedNodeProfile {
  id: string;
  name: string;
  baseUrl: string;
  token: string;
}
