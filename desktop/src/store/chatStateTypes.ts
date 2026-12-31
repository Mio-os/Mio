import type { TavernPreset } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import type {
  Assistant,
  ChatMessage,
  ChatMessagePart,
  ChatSession,
  CompressResponse,
  LiveDisplayStats,
  LiveViewInfo,
  ModelInfo,
  PendingMessageItem,
  PendingQuestionInfo,
  Provider,
  ServerEventEnvelope,
  SessionConfig,
  SessionGoalInfo,
  SessionPermission,
  TodoItemInfo,
  ToolApprovalInfo,
  Workspace,
  WorkspaceConfig,
} from "@/api/types";

export interface LiveReplyOverlay {
  sessionId: string;
  replyId: string;
  parts: ChatMessagePart[];
  rev: number;
  startedAt: number;
  /** 重新生成时指向被原地替换的旧版本消息 ID，流式期间与落库瞬间绝不堆叠双气泡。 */
  replacingMessageId?: string | null;
}

export interface BannerErrorRetry {
  sessionId: string;
  error: string;
}

export interface ChatState {
  workspaces: Workspace[];
  activeWorkspaceId: string | null;
  assistants: Assistant[];
  presets: TavernPreset[];
  providers: Provider[];
  models: ModelInfo[];
  sessions: ChatSession[];
  activeSubagents: ChatSession[];
  viewedSubagent: ChatSession | null;
  globalConfig: SessionConfig | null;
  workspaceConfigs: Record<string, WorkspaceConfig>;
  draftConfigByWorkspace: Record<string, Partial<SessionConfig>>;
  draftPermissionByWorkspace: Record<string, SessionPermission>;

  activeSessionId: string | null;
  activeRunId: string | null;
  selectedModelId: string;
  sessionPermission: SessionPermission;
  permissionChallengeId: string | null;

  messages: ChatMessage[];
  versions: Record<string, string[]>;
  liveReply: LiveReplyOverlay | null;
  liveView: LiveViewInfo | null;
  liveStats: LiveDisplayStats | null;
  activeGoal: SessionGoalInfo | null;
  todos: TodoItemInfo[];
  pendingQueue: PendingMessageItem[];
  approvalsBySession: Record<string, ToolApprovalInfo[]>;
  questionsBySession: Record<string, PendingQuestionInfo[]>;
  pendingApprovals: ToolApprovalInfo[];
  pendingQuestions: PendingQuestionInfo[];
  generatingSessions: Record<string, boolean>;
  backgroundRevision: number;
  loadingTimeline: boolean;
  bannerError: string | null;
  bannerErrorRetry: BannerErrorRetry | null;

  sidebarOpen: boolean;
  inspectorOpen: boolean;

  resetForNodeSwitch: () => void;
  setSidebarOpen: (open: boolean) => void;
  setInspectorOpen: (open: boolean) => void;
  clearError: () => void;

  hydrateFromClient: (client: MioBackendClient) => Promise<void>;
  selectModel: (client: MioBackendClient | null, modelId: string) => Promise<void>;
  selectThinkingLevel: (client: MioBackendClient | null, index: number) => Promise<boolean>;
  selectPermission: (client: MioBackendClient | null, mode: SessionPermission) => Promise<void>;
  confirmPermission: (client: MioBackendClient | null) => Promise<void>;
  cancelPermission: (client: MioBackendClient | null) => Promise<void>;
  updateSessionConfig: (
    client: MioBackendClient | null,
    patch: Partial<SessionConfig>,
  ) => Promise<SessionConfig | null>;
  resetSessionConfig: (client: MioBackendClient | null) => Promise<SessionConfig | null>;
  promoteDraftToWorkspaceDefault: (client: MioBackendClient | null) => Promise<boolean>;
  resetDraftToWorkspaceDefault: () => void;
  setSessionAssistant: (client: MioBackendClient | null, assistantId: string) => Promise<boolean>;
  compressSession: (client: MioBackendClient | null) => Promise<CompressResponse | null>;
  selectWorkspace: (client: MioBackendClient | null, workspaceId: string) => Promise<void>;
  createWorkspace: (client: MioBackendClient | null, name: string, path: string) => Promise<string | null>;
  renameWorkspace: (
    client: MioBackendClient | null,
    workspaceId: string,
    name: string,
  ) => Promise<string | null>;
  updateWorkspaceAvatar: (
    client: MioBackendClient | null,
    workspaceId: string,
    avatar: string | null,
  ) => Promise<string | null>;
  deleteWorkspace: (client: MioBackendClient | null, workspaceId: string) => Promise<string | null>;
  selectSession: (
    client: MioBackendClient | null,
    sessionId: string | null,
    subagentMeta?: ChatSession | null,
  ) => Promise<void>;
  refreshSubagents: (
    client: MioBackendClient | null,
    parentSessionId?: string | null,
  ) => Promise<void>;
  startNewChat: () => void;
  sendMessage: (
    client: MioBackendClient | null,
    text: string,
    extraParts?: ChatMessagePart[],
  ) => Promise<boolean>;
  enqueueMessage: (
    client: MioBackendClient | null,
    parts: ChatMessagePart[],
  ) => Promise<boolean>;
  stopAndSendPending: (client: MioBackendClient | null, pendingId: string) => Promise<void>;
  promotePending: (client: MioBackendClient | null, pendingId: string) => Promise<void>;
  deletePending: (client: MioBackendClient | null, pendingId: string) => Promise<void>;
  stopCurrent: (client: MioBackendClient | null) => Promise<void>;
  stopSession: (client: MioBackendClient | null, sessionId: string) => Promise<boolean>;
  branchSession: (
    client: MioBackendClient | null,
    sessionId?: string | null,
  ) => Promise<string | null>;
  editMessage: (
    client: MioBackendClient | null,
    messageId: string,
    text: string,
  ) => Promise<boolean>;
  resetAfterMessage: (client: MioBackendClient | null, messageId: string) => Promise<void>;
  unfoldSummary: (client: MioBackendClient | null, summaryId: string) => Promise<void>;
  regenerateMessage: (client: MioBackendClient | null, messageId: string) => Promise<void>;
  deleteMessage: (client: MioBackendClient | null, messageId: string) => Promise<void>;
  deleteTurnMessages: (client: MioBackendClient | null, messageIds: string[]) => Promise<void>;
  selectVersion: (client: MioBackendClient | null, versionId: string) => Promise<void>;
  resolveApproval: (
    client: MioBackendClient | null,
    requestId: string,
    allow: boolean,
    rememberPattern?: string | null,
  ) => Promise<void>;
  answerQuestion: (
    client: MioBackendClient | null,
    questionId: string,
    answer: string,
  ) => Promise<void>;
  renameSession: (client: MioBackendClient | null, sessionId: string, title: string) => Promise<void>;
  togglePinSession: (client: MioBackendClient | null, sessionId: string, pinned: boolean) => Promise<void>;
  deleteSession: (client: MioBackendClient | null, sessionId: string) => Promise<boolean>;
  batchPinSessions: (client: MioBackendClient | null, ids: string[], pinned: boolean) => Promise<void>;
  batchDeleteSessions: (client: MioBackendClient | null, ids: string[]) => Promise<void>;
  handleServerEvent: (
    client: MioBackendClient | null,
    env: ServerEventEnvelope,
    onHeartbeat: (ms: number) => void,
  ) => void;
}
