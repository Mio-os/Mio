import type { FlowModuleId, FlowSignal } from "@/api/flowTypes";
import type { ChatSession } from "@/api/types";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import type {
  ContextBusChannel,
  ContextBusSlice,
  FlowEdgeRecord,
  FlowModuleSummary,
} from "@/store/flowTapStore";

export interface FlowModuleMeta {
  id: FlowModuleId;
  title: string;
  subtitle: string;
  Icon: typeof AppIcons.Work;
}

export const FLOW_MODULE_META: Record<FlowModuleId, FlowModuleMeta> = {
  client: { id: "client", title: "用户界面", subtitle: "交互与双轨流式渲染", Icon: AppIcons.Chat },
  inbox: { id: "inbox", title: "收件入队", subtitle: "请求受理与排队", Icon: AppIcons.Send },
  prompt: { id: "prompt", title: "中央上下文总线", subtitle: "Shared Context Bus", Icon: AppIcons.Preset },
  compaction: { id: "compaction", title: "上下文压缩", subtitle: "摘要折叠与预算", Icon: AppIcons.ContextCompress },
  memory: { id: "memory", title: "长期记忆", subtitle: "记忆检索与提炼", Icon: AppIcons.Memory },
  knowledge: { id: "knowledge", title: "知识库", subtitle: "向量与全文 RAG", Icon: AppIcons.Knowledge },
  guard: { id: "guard", title: "安全风控", subtitle: "权限校验与审批", Icon: AppIcons.Permission },
  llm: { id: "llm", title: "模型推理", subtitle: "思考流与工具决策", Icon: AppIcons.Thinking },
  tools: { id: "tools", title: "工具调度", subtitle: "分发与参数校验", Icon: AppIcons.Tool },
  runtime: { id: "runtime", title: "执行舱", subtitle: "Shell / 文件 / CDP / MCP", Icon: AppIcons.Terminal },
  subagent: { id: "subagent", title: "子代理", subtitle: "多代理委派与后台", Icon: AppIcons.Agent },
  storage: { id: "storage", title: "持久落库", subtitle: "会话数据库与归档", Icon: AppIcons.Storage },
};

export const PHASE_LABELS: Record<string, string> = {
  start: "启动",
  stream: "推流",
  wait: "等待",
  ok: "完成",
  deny: "拒绝",
  error: "异常",
  cancelled: "取消",
};

export type FiberTone =
  | "active"
  | "thinking"
  | "wait"
  | "success"
  | "danger"
  | "accent"
  | "subagent"
  | "muted";

export function toneCssVar(tone: FiberTone): string {
  switch (tone) {
    case "thinking":
      return "var(--mio-flow-thinking)";
    case "wait":
      return "var(--mio-flow-wait)";
    case "success":
      return "var(--mio-success)";
    case "danger":
      return "var(--mio-danger)";
    case "accent":
      return "var(--mio-accent)";
    case "subagent":
      return "var(--mio-flow-subagent)";
    case "muted":
      return "var(--mio-text-muted)";
    default:
      return "var(--mio-flow-active)";
  }
}

export function phaseBadgeClass(phase: string): string {
  if (phase === "start" || phase === "stream") {
    return "bg-[color-mix(in_srgb,var(--mio-flow-active)_16%,transparent)] text-[var(--mio-flow-active)]";
  }
  if (phase === "wait") {
    return "bg-[color-mix(in_srgb,var(--mio-flow-wait)_18%,transparent)] text-[var(--mio-flow-wait)]";
  }
  if (phase === "ok") return "bg-[var(--mio-success)]/15 text-[var(--mio-success)]";
  if (phase === "deny" || phase === "error") {
    return "bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]";
  }
  return "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]";
}

export function fmtClock(ts: number): string {
  if (!ts) return "—";
  return new Date(ts).toLocaleTimeString([], {
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
  });
}

export function fmtBytes(bytes?: number | null): string | null {
  if (!bytes || bytes <= 0) return null;
  if (bytes >= 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
  if (bytes >= 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${bytes} B`;
}

export function fmtDuration(ms?: number | null): string {
  if (ms === null || ms === undefined || ms < 0) return "—";
  if (ms >= 1000) return `${(ms / 1000).toFixed(2)}s`;
  return `${Math.round(ms)}ms`;
}

export function extractSubagentIdFromPort(port?: string | null): string | null {
  if (!port || !port.startsWith("subagent.")) return null;
  const id = port.slice("subagent.".length).trim();
  return id || null;
}

export interface PatchbayPin {
  id: string;
  label: string;
  side: "left" | "right";
  offsetY: number;
  tone: FiberTone;
  metric?: string | null;
  active?: boolean;
  hasTraffic?: boolean;
  moduleId: FlowModuleId;
}

export interface PatchbayCard {
  id: string;
  kind: "standard" | "bus" | "runtime" | "subagent";
  title: string;
  subtitle: string;
  Icon: typeof AppIcons.Work;
  moduleIds: FlowModuleId[];
  x: number;
  y: number;
  width: number;
  height: number;
  pins: PatchbayPin[];
  activeCount: number;
  waitCount: number;
  errorCount: number;
  totalHits: number;
  subagentId?: string;
  subagentIndex?: number;
  badge?: string | null;
}

export interface PatchbayFiber {
  edgeKey: string;
  d: string;
  sx: number;
  sy: number;
  ex: number;
  ey: number;
  fromCardId: string;
  toCardId: string;
  fromPinId: string;
  toPinId: string;
  fromModule: string;
  toModule: string;
  tone: FiberTone;
  state: "active" | "wait" | "flare" | "history";
  fastStream: boolean;
  hitCount: number;
  label: string;
  signal: FlowSignal;
}

export type PatchbaySelection =
  | {
      kind: "card";
      cardId: string;
      moduleIds: FlowModuleId[];
      title: string;
      subtitle: string;
      focusPort?: string | null;
      subagentId?: string | null;
    }
  | {
      kind: "fiber";
      edgeKey: string;
    };

export interface PatchbayScene {
  width: number;
  height: number;
  cards: PatchbayCard[];
  fibers: PatchbayFiber[];
  guidePaths: string[];
  totalContextBytes: number;
}

export interface BuildSceneInput {
  activeFlows: FlowSignal[];
  edgeHistory: Record<string, FlowEdgeRecord>;
  contextBreakdown: Partial<Record<ContextBusChannel, ContextBusSlice>>;
  modules: Record<FlowModuleId, FlowModuleSummary>;
  subagents: ChatSession[];
  nowMs: number;
  activeModelName: string | null;
  messageCount: number;
}
