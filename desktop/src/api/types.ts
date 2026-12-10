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

export interface Assistant {
  id: string;
  name: string;
  avatar: string;
  description: string;
}

export interface ChatSession {
  id: string;
  title: string;
  assistantId: string;
  createdAt: number;
  updatedAt: number;
  pinned: boolean;
  sessionType: "MAIN" | "SUBAGENT";
  depth: number;
}

export interface Provider {
  id: string;
  name: string;
  type: string;
  enabled: boolean;
  kind: "MODEL" | "VOICE";
}

export interface ModelInfo {
  id: string;
  wireId: string;
  name: string;
  providerId: string;
  providerName: string;
  type: string;
}

export interface ServerEventEnvelope {
  seq: number;
  timestampMs: number;
  event: {
    type: string;
    serverTimeMs?: number;
    resumed?: boolean;
    scope?: string;
    id?: string;
  };
}
