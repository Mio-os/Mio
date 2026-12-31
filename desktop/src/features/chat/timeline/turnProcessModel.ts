import type { ChatMessage, ChatMessagePart, ToolCallStatus } from "@/api/types";

export type BubbleGroupPosition = "solo" | "first" | "middle" | "last";

export type ProcessPart = Extract<ChatMessagePart, { type: "thinking" | "tool" | "hook" }>;

export type ImagePart = Extract<ChatMessagePart, { type: "image" }>;

export interface AssistantContentBatch {
  batchKey: string;
  proseAnchorKey: string;
  parts: ChatMessagePart[];
  copyableText: string;
}

export type ProcessTimelineEntry =
  | { kind: "step"; key: string; part: ProcessPart; pairedImages: ImagePart[] }
  | { kind: "prose_marker"; key: string; preview: string; proseAnchorKey: string }
  | {
      kind: "event_marker";
      key: string;
      source: string;
      receiptPlacement?: string | null;
      preview: string;
      body: string;
    };

export type SegmentActivity =
  | { kind: "thinking" }
  | { kind: "tooling"; name: string; status: ToolCallStatus; argsBytes: number }
  | { kind: "hooking"; title: string }
  | {
      kind: "done";
      seconds: number;
      thinkingCount: number;
      tools: number;
      hooks: number;
      backgroundTools: number;
      events: number;
    };

export interface AssistantProcessTimeline {
  entries: ProcessTimelineEntry[];
  activity: SegmentActivity;
  thinkingSeconds: number;
  thinkingCount: number;
  toolCount: number;
  hookCount: number;
  eventCount: number;
  hasRunningStep: boolean;
  hasFailedStep: boolean;
  hasProcess: boolean;
}

export type TurnTimelineSource =
  | { kind: "assistant"; messageId: string; parts: readonly ChatMessagePart[] }
  | { kind: "intra_turn_event"; message: ChatMessage };

export const EMPTY_PROCESS_TIMELINE: AssistantProcessTimeline = {
  entries: [],
  activity: {
    kind: "done",
    seconds: 0,
    thinkingCount: 0,
    tools: 0,
    hooks: 0,
    backgroundTools: 0,
    events: 0,
  },
  thinkingSeconds: 0,
  thinkingCount: 0,
  toolCount: 0,
  hookCount: 0,
  eventCount: 0,
  hasRunningStep: false,
  hasFailedStep: false,
  hasProcess: false,
};

const PROSE_MARKER_MAX_CHARS = 48;

const FOREGROUND_ACTIVE_STATUSES: ReadonlySet<ToolCallStatus> = new Set([
  "STREAMING_ARGS",
  "AWAITING_APPROVAL",
  "RUNNING",
]);

const ERROR_LIKE_STATUSES: ReadonlySet<ToolCallStatus> = new Set([
  "FAILED",
  "TIMED_OUT",
  "DENIED",
]);

const INTERRUPTED_LIKE_STATUSES: ReadonlySet<ToolCallStatus> = new Set([
  "INTERRUPTED",
  "CANCELLED",
]);

const HOOK_ERROR_RE = /(fail|error|deny|block|reject|timeout)/i;
const HOOK_RUNNING_RE = /^(running|in_progress)$/i;

/** 零分配 UTF-8 字节长度计算（避免每帧 new TextEncoder().encode 分配整份 Uint8Array）。 */
export function utf8ByteLength(text: string): number {
  if (!text) return 0;
  let bytes = 0;
  for (let i = 0; i < text.length; i++) {
    const code = text.charCodeAt(i);
    if (code <= 0x7f) {
      bytes += 1;
    } else if (code <= 0x7ff) {
      bytes += 2;
    } else if (code >= 0xd800 && code <= 0xdbff && i + 1 < text.length) {
      const next = text.charCodeAt(i + 1);
      if (next >= 0xdc00 && next <= 0xdfff) {
        bytes += 4;
        i += 1;
      } else {
        bytes += 3;
      }
    } else {
      bytes += 3;
    }
  }
  return bytes;
}

export function formatByteSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  return `${(bytes / 1024).toFixed(1)} KB`;
}

/** 统一推导 10 态工具生命周期状态（前台活跃态在回合结束后冻结，BACKGROUNDED 跨回合保留）。 */
export function resolveToolCallStatus(
  part: Extract<ChatMessagePart, { type: "tool" }>,
  isTurnActive: boolean,
): ToolCallStatus {
  if (part.status) {
    if (!isTurnActive && FOREGROUND_ACTIVE_STATUSES.has(part.status)) {
      return part.status === "STREAMING_ARGS" ? "INTERRUPTED" : "CANCELLED";
    }
    return part.status;
  }
  if (part.running) {
    return isTurnActive ? "RUNNING" : "INTERRUPTED";
  }
  return "SUCCEEDED";
}

function joinBatchCopyableText(parts: readonly ChatMessagePart[]): string {
  const chunks: string[] = [];
  for (const part of parts) {
    if (part.type === "text" && part.content) chunks.push(part.content);
    else if (part.type === "summary" && part.content) chunks.push(part.content);
    else if (part.type === "a2ui" && part.raw) chunks.push(part.raw);
  }
  return chunks.join("\n\n");
}

function formatProseMarkerPreview(raw: string): string {
  const collapsed = raw.replace(/\s+/g, " ").trim();
  if (!collapsed) return "";
  if (collapsed.length <= PROSE_MARKER_MAX_CHARS) return collapsed;
  return `${collapsed.slice(0, PROSE_MARKER_MAX_CHARS - 1).trimEnd()}…`;
}

function batchProsePreview(batch: AssistantContentBatch): string {
  const textChunks: string[] = [];
  for (const part of batch.parts) {
    if (part.type === "text" && part.content.trim().length > 0) {
      textChunks.push(part.content);
    }
  }
  return textChunks.length > 0 ? formatProseMarkerPreview(textChunks.join(" ")) : "";
}

type PartitionedItem =
  | { kind: "process"; part: ProcessPart }
  | { kind: "tool_image"; part: ImagePart }
  | { kind: "batch"; batch: AssistantContentBatch };

function partitionAssistantParts(
  messageId: string,
  parts: readonly ChatMessagePart[],
): PartitionedItem[] {
  const items: PartitionedItem[] = [];
  let afterToolInRun = false;
  let batchIdx = 0;
  let currentBatch: ChatMessagePart[] = [];

  const flushBatch = () => {
    if (currentBatch.length === 0) return;
    const batchKey = `batch:${batchIdx}`;
    items.push({
      kind: "batch",
      batch: {
        batchKey,
        proseAnchorKey: `${messageId}:${batchKey}`,
        parts: currentBatch,
        copyableText: joinBatchCopyableText(currentBatch),
      },
    });
    currentBatch = [];
    batchIdx += 1;
  };

  for (const part of parts) {
    switch (part.type) {
      case "tool":
        afterToolInRun = true;
        flushBatch();
        items.push({ kind: "process", part });
        break;
      case "thinking":
      case "hook":
        afterToolInRun = false;
        flushBatch();
        items.push({ kind: "process", part });
        break;
      case "text":
        if (part.content.trim().length > 0) {
          afterToolInRun = false;
          currentBatch.push(part);
        }
        break;
      case "image":
        if (afterToolInRun) {
          items.push({ kind: "tool_image", part });
        } else {
          currentBatch.push(part);
        }
        break;
      case "document":
      case "a2ui":
      case "mcp_app":
      case "summary":
      case "web_search":
        afterToolInRun = false;
        currentBatch.push(part);
        break;
      case "deliverable":
      case "native_state":
        break;
      default: {
        const _exhaustive: never = part;
        void _exhaustive;
        break;
      }
    }
  }
  flushBatch();
  return items;
}

/** 判定助手消息是否含主对话区可见正文/成果（仅紧跟 tool 的回显图不计入正文，避免无宿主图片静默丢失）。 */
export function hasVisibleAssistantBody(parts: readonly ChatMessagePart[]): boolean {
  let afterToolInRun = false;
  for (const part of parts) {
    switch (part.type) {
      case "tool":
        afterToolInRun = true;
        break;
      case "thinking":
      case "hook":
        afterToolInRun = false;
        break;
      case "text":
        if (part.content.trim().length > 0) {
          afterToolInRun = false;
          return true;
        }
        break;
      case "image":
        if (!afterToolInRun) return true;
        break;
      case "document":
      case "a2ui":
      case "mcp_app":
      case "summary":
      case "web_search":
        afterToolInRun = false;
        return true;
      case "deliverable":
      case "native_state":
        break;
      default: {
        const _exhaustive: never = part;
        void _exhaustive;
        break;
      }
    }
  }
  return false;
}

/** 按 thinking/tool/hook 边界切分单条消息内的有序正文段与 proseAnchorKey（供单气泡顺排与过程跳转高亮），并同步剥离工具回显图。 */
export function extractAssistantContentBatches(
  messageId: string,
  parts: readonly ChatMessagePart[],
): AssistantContentBatch[] {
  const batches: AssistantContentBatch[] = [];
  for (const item of partitionAssistantParts(messageId, parts)) {
    if (item.kind === "batch") {
      batches.push(item.batch);
    }
  }
  return batches;
}

type FlatTimelineItem =
  | PartitionedItem
  | { kind: "intra_turn_event"; message: ChatMessage };

function resolveTimelineActivity(
  allSteps: readonly ProcessPart[],
  isTurnActive: boolean,
  thinkingRunning: boolean,
  thinkingSeconds: number,
  thinkingCount: number,
  toolCount: number,
  hookCount: number,
  backgroundTools: number,
  eventCount: number,
): SegmentActivity {
  if (isTurnActive) {
    for (let i = allSteps.length - 1; i >= 0; i--) {
      const step = allSteps[i];
      if (step.type === "tool") {
        const st = resolveToolCallStatus(step, isTurnActive);
        if (FOREGROUND_ACTIVE_STATUSES.has(st)) {
          return {
            kind: "tooling",
            name: step.name,
            status: st,
            argsBytes: st === "STREAMING_ARGS" ? utf8ByteLength(step.arguments) : 0,
          };
        }
      } else if (step.type === "hook" && step.running) {
        return { kind: "hooking", title: step.title || step.hookId };
      }
    }
    if (thinkingRunning) return { kind: "thinking" };
  }
  return {
    kind: "done",
    seconds: thinkingSeconds,
    thinkingCount,
    tools: toolCount,
    hooks: hookCount,
    backgroundTools,
    events: eventCount,
  };
}

/** 汇总整回合思考/工具/钩子、配对工具回显图、交错正文标记与折入事件，生成统一过程时间线。 */
export function extractTurnProcessTimeline(
  sources: ReadonlyArray<TurnTimelineSource>,
  isTurnActive: boolean,
): AssistantProcessTimeline {
  if (sources.length === 0) return EMPTY_PROCESS_TIMELINE;

  const flatItems: FlatTimelineItem[] = [];
  for (const src of sources) {
    if (src.kind === "assistant") {
      const partitioned = partitionAssistantParts(src.messageId, src.parts);
      for (const item of partitioned) flatItems.push(item);
    } else {
      flatItems.push({ kind: "intra_turn_event", message: src.message });
    }
  }

  let lastProcessIndex = -1;
  for (let i = flatItems.length - 1; i >= 0; i--) {
    const kind = flatItems[i].kind;
    if (kind === "process" || kind === "intra_turn_event") {
      lastProcessIndex = i;
      break;
    }
  }
  if (lastProcessIndex < 0) return EMPTY_PROCESS_TIMELINE;

  const entries: ProcessTimelineEntry[] = [];
  const allProcessParts: ProcessPart[] = [];
  let thinkOrd = 0;
  let proseOrd = 0;
  let eventOrd = 0;
  const toolOrd = new Map<string, number>();
  const hookOrd = new Map<string, number>();

  let thinkingSeconds = 0;
  let thinkingRunning = false;
  let thinkingCount = 0;
  let toolCount = 0;
  let backgroundTools = 0;
  let hookCount = 0;
  let eventCount = 0;
  let runningToolName: string | null = null;
  let runningHookTitle: string | null = null;
  let hasFailedStep = false;
  let lastToolEntry: Extract<ProcessTimelineEntry, { kind: "step" }> | null = null;

  for (let i = 0; i < flatItems.length; i++) {
    const item = flatItems[i];
    if (item.kind === "process") {
      const part = item.part;
      allProcessParts.push(part);
      if (part.type === "thinking") {
        lastToolEntry = null;
        thinkingCount += 1;
        if (!part.finishedAt) {
          if (isTurnActive) thinkingRunning = true;
        } else if (part.createdAt > 0) {
          thinkingSeconds += Math.max(0, (part.finishedAt - part.createdAt) / 1000);
        }
        entries.push({
          kind: "step",
          key: `think:${thinkOrd++}`,
          part,
          pairedImages: [],
        });
      } else if (part.type === "tool") {
        toolCount += 1;
        const st = resolveToolCallStatus(part, isTurnActive);
        if (st === "BACKGROUNDED") backgroundTools += 1;
        if (isTurnActive && FOREGROUND_ACTIVE_STATUSES.has(st)) {
          runningToolName = part.name;
        } else if (ERROR_LIKE_STATUSES.has(st) || INTERRUPTED_LIKE_STATUSES.has(st)) {
          hasFailedStep = true;
        }
        const expectedRunning = st === "BACKGROUNDED";
        const storedPart =
          !isTurnActive && (part.status !== st || part.running !== expectedRunning)
            ? { ...part, status: st, running: expectedRunning }
            : part;
        const ord = toolOrd.get(part.name) ?? 0;
        toolOrd.set(part.name, ord + 1);
        const stepEntry: Extract<ProcessTimelineEntry, { kind: "step" }> = {
          kind: "step",
          key: `tool:${part.name}:${ord}`,
          part: storedPart,
          pairedImages: [],
        };
        lastToolEntry = stepEntry;
        entries.push(stepEntry);
      } else {
        lastToolEntry = null;
        hookCount += 1;
        const staleHook = !isTurnActive && part.running;
        if (isTurnActive && part.running) runningHookTitle = part.title || part.hookId;
        else if (staleHook || HOOK_ERROR_RE.test(part.status ?? "")) hasFailedStep = true;
        const rawStatus = part.status?.trim() ?? "";
        const storedHook = staleHook
          ? { ...part, running: false, status: !rawStatus || HOOK_RUNNING_RE.test(rawStatus) ? "interrupted" : part.status }
          : part;
        const id = `${part.hookId}:${part.stage}`;
        const ord = hookOrd.get(id) ?? 0;
        hookOrd.set(id, ord + 1);
        entries.push({ kind: "step", key: `hook:${id}:${ord}`, part: storedHook, pairedImages: [] });
      }
    } else if (item.kind === "tool_image") {
      if (lastToolEntry) {
        lastToolEntry.pairedImages.push(item.part);
      }
    } else if (item.kind === "intra_turn_event") {
      lastToolEntry = null;
      eventCount += 1;
      const body = item.message.parts
        .filter((p): p is Extract<ChatMessagePart, { type: "text" }> => p.type === "text")
        .map((p) => p.content)
        .join("\n");
      entries.push({
        kind: "event_marker",
        key: `event:${item.message.id}:${eventOrd++}`,
        source: item.message.source,
        receiptPlacement: item.message.receiptPlacement,
        preview: formatProseMarkerPreview(body),
        body,
      });
    } else {
      lastToolEntry = null;
      if (i < lastProcessIndex) {
        const preview = batchProsePreview(item.batch);
        if (preview) {
          entries.push({
            kind: "prose_marker",
            key: `prose:${proseOrd++}`,
            preview,
            proseAnchorKey: item.batch.proseAnchorKey,
          });
        }
      }
    }
  }

  const hasProcess = entries.some((e) => e.kind === "step" || e.kind === "event_marker");
  if (!hasProcess) return EMPTY_PROCESS_TIMELINE;

  const activity = resolveTimelineActivity(
    allProcessParts,
    isTurnActive,
    thinkingRunning,
    thinkingSeconds,
    thinkingCount,
    toolCount,
    hookCount,
    backgroundTools,
    eventCount,
  );
  return {
    entries,
    activity,
    thinkingSeconds,
    thinkingCount,
    toolCount,
    hookCount,
    eventCount,
    hasRunningStep:
      isTurnActive && (runningToolName !== null || runningHookTitle !== null || thinkingRunning),
    hasFailedStep,
    hasProcess: true,
  };
}

/** 回合顶栏右侧紧凑「流程」胶囊文案。 */
export function formatTurnPillLabel(timeline: AssistantProcessTimeline): string {
  const act = timeline.activity;
  if (act.kind === "thinking") return "正在思考…";
  if (act.kind === "tooling") {
    if (act.status === "STREAMING_ARGS") return `准备 ${act.name} 参数…`;
    if (act.status === "AWAITING_APPROVAL") return `等待确认 ${act.name}…`;
    return `调用 ${act.name}…`;
  }
  if (act.kind === "hooking") return `执行 ${act.title}…`;

  const sec = act.seconds >= 0.1 ? act.seconds.toFixed(1) : "";
  const total = act.thinkingCount + act.tools + act.hooks + act.events;
  if (act.thinkingCount === 0 && act.tools === 0 && act.hooks === 0 && act.events > 0) {
    return `${act.events} 项过程`;
  }
  if (act.events > 0 && (act.tools > 0 || act.hooks > 0)) {
    return `${total} 项过程`;
  }
  if (act.hooks > 0 && act.tools > 0) {
    return `${total} 项过程`;
  }
  if (act.thinkingCount === 0 && act.tools > 0) {
    return `${act.tools} 次工具`;
  }
  if (act.thinkingCount === 0 && act.hooks > 0) {
    return `${act.hooks} 个钩子`;
  }
  if (act.tools > 0) {
    return sec ? `${sec}s · ${act.tools} 工具` : `${act.tools} 次工具`;
  }
  if (act.hooks > 0) {
    return sec ? `${sec}s · ${act.hooks} 钩子` : `${act.hooks} 个钩子`;
  }
  if (act.events > 0) {
    return sec ? `${sec}s · ${act.events} 事件` : `${total} 项过程`;
  }
  if (act.thinkingCount > 0) {
    return sec ? `已思考 ${sec}s` : "思考过程";
  }
  return `${timeline.entries.length} 项过程`;
}

/** 检视面板完整过程摘要文案（含流式参数字节数与后台运行工具计数）。 */
export function formatTurnSummaryLabel(timeline: AssistantProcessTimeline): string {
  const act = timeline.activity;
  if (act.kind === "thinking") return "正在思考…";
  if (act.kind === "tooling") {
    if (act.status === "STREAMING_ARGS") {
      return act.argsBytes > 0
        ? `正在准备 ${act.name} 参数 · ${formatByteSize(act.argsBytes)}`
        : `正在准备 ${act.name} 参数…`;
    }
    if (act.status === "AWAITING_APPROVAL") {
      return `等待确认 ${act.name}…`;
    }
    return `正在调用 ${act.name}…`;
  }
  if (act.kind === "hooking") return `正在执行 ${act.title}…`;

  const secLabel = act.seconds >= 0.1 ? `${act.seconds.toFixed(1)} 秒` : "";
  const bits: string[] = [];
  if (act.thinkingCount > 0) {
    bits.push(secLabel ? `已思考 ${secLabel}` : "思考过程");
  }
  if (act.tools > 0) bits.push(`${act.tools} 次工具`);
  if (act.backgroundTools > 0) bits.push(`${act.backgroundTools} 项后台运行中`);
  if (act.hooks > 0) bits.push(`${act.hooks} 个钩子`);
  if (act.events > 0) bits.push(`${act.events} 条事件`);
  return bits.join(" · ") || `${timeline.entries.length} 步过程`;
}
