import { useMemo } from "react";
import {
  FLOW_MODULE_IDS,
  isFlowModuleId,
  type FlowModuleId,
  type FlowSignal,
} from "@/api/flowTypes";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import type { FlowModuleSummary, FlowTrailItem } from "@/store/flowTapStore";

export interface FlowModuleMeta {
  id: FlowModuleId;
  title: string;
  subtitle: string;
  Icon: typeof AppIcons.Work;
  x: number;
  y: number;
  col: number;
  row: number;
}

const BOARD_W = 920;
const BOARD_H = 456;
const NODE_W = 166;
const NODE_H = 74;

export const FLOW_MODULE_META: Record<FlowModuleId, FlowModuleMeta> = {
  client: { id: "client", title: "用户界面", subtitle: "交互与流式渲染", Icon: AppIcons.Chat, x: 115, y: 78, col: 0, row: 0 },
  inbox: { id: "inbox", title: "收件入队", subtitle: "请求受理与排队", Icon: AppIcons.Send, x: 345, y: 78, col: 1, row: 0 },
  prompt: { id: "prompt", title: "提示组装", subtitle: "上下文与钩子编排", Icon: AppIcons.Preset, x: 575, y: 78, col: 2, row: 0 },
  compaction: { id: "compaction", title: "上下文压缩", subtitle: "摘要折叠与预算", Icon: AppIcons.ContextCompress, x: 805, y: 78, col: 3, row: 0 },

  memory: { id: "memory", title: "长期记忆", subtitle: "记忆检索与提炼", Icon: AppIcons.Memory, x: 115, y: 228, col: 0, row: 1 },
  knowledge: { id: "knowledge", title: "知识库", subtitle: "向量与全文 RAG", Icon: AppIcons.Knowledge, x: 345, y: 228, col: 1, row: 1 },
  guard: { id: "guard", title: "安全风控", subtitle: "权限校验与审批", Icon: AppIcons.Permission, x: 575, y: 228, col: 2, row: 1 },
  llm: { id: "llm", title: "模型推理", subtitle: "思考流与工具决策", Icon: AppIcons.Thinking, x: 805, y: 228, col: 3, row: 1 },

  tools: { id: "tools", title: "工具调度", subtitle: "分发与参数校验", Icon: AppIcons.Tool, x: 115, y: 378, col: 0, row: 2 },
  runtime: { id: "runtime", title: "执行舱", subtitle: "Shell / 文件 / CDP / MCP", Icon: AppIcons.Terminal, x: 345, y: 378, col: 1, row: 2 },
  subagent: { id: "subagent", title: "子代理", subtitle: "多代理委派与后台", Icon: AppIcons.Agent, x: 575, y: 378, col: 2, row: 2 },
  storage: { id: "storage", title: "持久落库", subtitle: "会话数据库与归档", Icon: AppIcons.Storage, x: 805, y: 378, col: 3, row: 2 },
};

/** 静态电路板淡底骨架连线（仅作视觉导引，真正在飞的流由 activeFlows 与 trails 实时点亮）。 */
const GUIDE_PAIRS: readonly [FlowModuleId, FlowModuleId][] = [
  ["client", "inbox"],
  ["inbox", "prompt"],
  ["prompt", "compaction"],
  ["memory", "prompt"],
  ["knowledge", "prompt"],
  ["prompt", "guard"],
  ["guard", "llm"],
  ["prompt", "llm"],
  ["llm", "storage"],
  ["llm", "tools"],
  ["tools", "runtime"],
  ["tools", "guard"],
  ["tools", "subagent"],
  ["subagent", "storage"],
];

interface RoutedCurve {
  d: string;
  midX: number;
  midY: number;
}

/**
 * 在 12 模块节点框边缘自动路由平滑贝塞尔曲线：
 * - 自动从源框最近边界出发、落入目标框边缘，避免穿透卡片正文；
 * - 跨行/跨列跳跃（如 `llm -> client`）自动拉出外弧线避让中间卡片；
 * - 双向并发流自动按偏移通道错开，互不遮挡。
 */
function routeEdge(fromId: FlowModuleId, toId: FlowModuleId, laneOffset = 0): RoutedCurve {
  const a = FLOW_MODULE_META[fromId];
  const b = FLOW_MODULE_META[toId];
  if (fromId === toId) {
    const sx = a.x + NODE_W * 0.36;
    const sy = a.y - NODE_H / 2;
    const ex = a.x - NODE_W * 0.36;
    return {
      d: `M ${sx} ${sy} C ${sx + 18} ${sy - 40}, ${ex - 18} ${sy - 40}, ${ex} ${sy}`,
      midX: a.x,
      midY: sy - 32,
    };
  }

  const dx = b.x - a.x;
  const dy = b.y - a.y;
  const hw = NODE_W / 2 + 3;
  const hh = NODE_H / 2 + 3;

  let sx = a.x;
  let sy = a.y;
  let ex = b.x;
  let ey = b.y;

  if (Math.abs(dx) >= Math.abs(dy)) {
    const dir = dx >= 0 ? 1 : -1;
    sx = a.x + dir * hw;
    ex = b.x - dir * hw;
    sy = a.y + laneOffset * 10;
    ey = b.y + laneOffset * 10;
  } else {
    const dir = dy >= 0 ? 1 : -1;
    sy = a.y + dir * hh;
    ey = b.y - dir * hh;
    sx = a.x + laneOffset * 12;
    ex = b.x + laneOffset * 12;
  }

  const mx = (sx + ex) / 2;
  const my = (sy + ey) / 2;
  const len = Math.hypot(ex - sx, ey - sy) || 1;
  const nx = -(ey - sy) / len;
  const ny = (ex - sx) / len;

  const colSpan = Math.abs(b.col - a.col);
  const rowSpan = Math.abs(b.row - a.row);
  let bend = laneOffset * 20;
  if (a.row === b.row && colSpan > 1) {
    bend += a.row === 0 ? -44 : 44;
  } else if (a.col === b.col && rowSpan > 1) {
    bend += a.col >= 2 ? 48 : -48;
  } else if (colSpan >= 2 && rowSpan >= 1) {
    // 对角长距离回传（例如 llm -> client 实时推流），走优雅弧线
    bend += fromId === "llm" && toId === "client" ? -42 : 24;
  }

  const cx = mx + nx * bend;
  const cy = my + ny * bend;
  const midX = 0.25 * sx + 0.5 * cx + 0.25 * ex;
  const midY = 0.25 * sy + 0.5 * cy + 0.25 * ey;

  return {
    d: `M ${sx.toFixed(1)} ${sy.toFixed(1)} Q ${cx.toFixed(1)} ${cy.toFixed(1)} ${ex.toFixed(1)} ${ey.toFixed(1)}`,
    midX,
    midY,
  };
}

function fmtCompactBytes(bytes?: number | null): string {
  if (!bytes || bytes <= 0) return "";
  if (bytes >= 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(1)}MB`;
  if (bytes >= 1024) return `${(bytes / 1024).toFixed(1)}KB`;
  return `${bytes}B`;
}

function formatSignalChip(sig: FlowSignal): string {
  const parts: string[] = [];
  if (sig.subTarget) parts.push(sig.subTarget);
  else if (sig.label) parts.push(sig.label);
  const b = fmtCompactBytes(sig.bytes);
  if (b) parts.push(b);
  else if (sig.count && sig.count > 0) parts.push(`${sig.count}条`);
  else if (sig.durationMs && sig.durationMs > 0) parts.push(`${sig.durationMs}ms`);
  return parts.join(" · ").slice(0, 26);
}

function phaseStrokeColor(phase: string): string {
  if (phase === "wait") return "var(--mio-flow-wait)";
  if (phase === "ok") return "var(--mio-success)";
  if (phase === "deny" || phase === "error") return "var(--mio-danger)";
  if (phase === "cancelled") return "var(--mio-outline)";
  return "var(--mio-flow-active)"; // start / stream：语义流脉冲色
}

function phaseMarkerEnd(phase: string): string {
  if (phase === "wait") return "url(#mio-flow-arrow-wait)";
  if (phase === "ok") return "url(#mio-flow-arrow-ok)";
  if (phase === "deny" || phase === "error") return "url(#mio-flow-arrow-err)";
  if (phase === "cancelled") return "url(#mio-flow-arrow-muted)";
  return "url(#mio-flow-arrow-blue)";
}

/** 按传输体积/条数自适应流脉冲速率（大流更疾、常规流稳健）。 */
function streamDurationSec(sig: FlowSignal): string {
  if (sig.phase === "stream") {
    const score = (sig.bytes ?? 0) / 1024 + (sig.count ?? 0) * 0.6;
    const sec = Math.max(0.38, Math.min(0.75, 0.72 - score * 0.04));
    return `${sec.toFixed(2)}s`;
  }
  return "0.85s";
}

interface LiveFlowBoardProps {
  activeFlows: FlowSignal[];
  trails: FlowTrailItem[];
  modules: Record<FlowModuleId, FlowModuleSummary>;
  selectedModule: FlowModuleId;
  onSelectModule: (id: FlowModuleId) => void;
}

/**
 * 12 模块活体电路板画布：
 * - 固定 3×4 秩序布局 + 淡底骨架线，告别 4.5s 假定时器；
 * - 真实 `activeFlows` 实时亮起蓝色流动虚线 / 橙色等待脉冲；
 * - 终态移除后播放 650ms 翡翠绿/赤红余晖尾迹并自然熄灭；
 * - `runtime` 节点动态亮出当前 `subTarget` 子舱标识。
 */
export function LiveFlowBoard({
  activeFlows,
  trails,
  modules,
  selectedModule,
  onSelectModule,
}: LiveFlowBoardProps) {
  const { activeByModule, runtimeSubTargets } = useMemo(() => {
    const modState = new Map<FlowModuleId, "stream" | "wait">();
    const subs = new Set<string>();
    for (const sig of activeFlows) {
      const kind = sig.phase === "wait" ? "wait" : "stream";
      for (const end of [sig.from, sig.to]) {
        if (isFlowModuleId(end)) {
          const prev = modState.get(end);
          if (!prev || kind === "wait") modState.set(end, kind);
        }
      }
      if (sig.subTarget) subs.add(sig.subTarget);
    }
    return { activeByModule: modState, runtimeSubTargets: [...subs] };
  }, [activeFlows]);

  // 为每条在飞流计算防重叠通道偏移
  const renderedActive = useMemo(() => {
    const pairCount = new Map<string, number>();
    return activeFlows
      .filter((s) => isFlowModuleId(s.from) && isFlowModuleId(s.to))
      .map((sig) => {
        const key = `${sig.from}->${sig.to}`;
        const revKey = `${sig.to}->${sig.from}`;
        const idx = pairCount.get(key) ?? 0;
        pairCount.set(key, idx + 1);
        const hasReverse = activeFlows.some((o) => `${o.from}->${o.to}` === revKey);
        const lane = idx === 0 ? (hasReverse ? 0.65 : 0) : idx * 0.9;
        const curve = routeEdge(sig.from as FlowModuleId, sig.to as FlowModuleId, lane);
        return { sig, curve };
      });
  }, [activeFlows]);

  const renderedTrails = useMemo(
    () =>
      trails
        .filter((t) => isFlowModuleId(t.signal.from) && isFlowModuleId(t.signal.to))
        .map((trail, i) => ({
          trail,
          curve: routeEdge(
            trail.signal.from as FlowModuleId,
            trail.signal.to as FlowModuleId,
            (i % 2 === 0 ? 1 : -1) * 0.25,
          ),
        })),
    [trails],
  );

  return (
    <EntityCard padding="sm" className="flex flex-col gap-2.5">
      <div className="flex flex-wrap items-center justify-between gap-2 px-1 text-[11.5px] text-[var(--mio-text-muted)]">
        <span>12 模块真实数据流探针 · 点击任意模块透视明细</span>
        <span className="flex flex-wrap items-center gap-3">
          <span className="inline-flex items-center gap-1">
            <span className="h-2 w-2 rounded-full bg-[var(--mio-flow-active)]" />
            传输 / 推流
          </span>
          <span className="inline-flex items-center gap-1">
            <span className="h-2 w-2 rounded-full bg-[var(--mio-flow-wait)]" />
            审批 / 等待
          </span>
          <span className="inline-flex items-center gap-1">
            <span className="h-2 w-2 rounded-full bg-[var(--mio-success)]" />
            完成
          </span>
          <span className="inline-flex items-center gap-1">
            <span className="h-2 w-2 rounded-full bg-[var(--mio-danger)]" />
            拒绝 / 异常
          </span>
        </span>
      </div>

      <div className="relative w-full overflow-hidden rounded-[16px] border border-[var(--mio-border)]/65 bg-[var(--mio-bg)]/72">
        <div className="relative w-full" style={{ aspectRatio: `${BOARD_W} / ${BOARD_H}` }}>
          {/* SVG 连线层：底板骨架 + 650ms 余晖尾迹 + 真实在飞流 */}
          <svg
            viewBox={`0 0 ${BOARD_W} ${BOARD_H}`}
            className="pointer-events-none absolute inset-0 h-full w-full"
          >
            <defs>
              <marker id="mio-flow-arrow-blue" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse">
                <path d="M 1 1.5 L 8.5 5 L 1 8.5 z" fill="var(--mio-flow-active)" />
              </marker>
              <marker id="mio-flow-arrow-wait" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse">
                <path d="M 1 1.5 L 8.5 5 L 1 8.5 z" fill="var(--mio-flow-wait)" />
              </marker>
              <marker id="mio-flow-arrow-ok" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse">
                <path d="M 1 1.5 L 8.5 5 L 1 8.5 z" fill="var(--mio-success)" />
              </marker>
              <marker id="mio-flow-arrow-err" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse">
                <path d="M 1 1.5 L 8.5 5 L 1 8.5 z" fill="var(--mio-danger)" />
              </marker>
              <marker id="mio-flow-arrow-muted" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="5.5" markerHeight="5.5" orient="auto-start-reverse">
                <path d="M 1 1.5 L 8.5 5 L 1 8.5 z" fill="var(--mio-outline)" />
              </marker>
            </defs>

            {/* 1. 极淡电路板导轨底线 */}
            {GUIDE_PAIRS.map(([fromId, toId]) => {
              const c = routeEdge(fromId, toId, 0);
              return (
                <path
                  key={`guide-${fromId}-${toId}`}
                  d={c.d}
                  fill="none"
                  stroke="var(--mio-border)"
                  strokeOpacity={0.55}
                  strokeWidth={1.25}
                />
              );
            })}

            {/* 2. 终态 650ms 余晖尾迹 */}
            {renderedTrails.map(({ trail, curve }) => {
              const color = phaseStrokeColor(trail.signal.phase);
              const chip = formatSignalChip(trail.signal);
              return (
                <g key={trail.key} className="mio-flow-trail-fade">
                  <path
                    d={curve.d}
                    fill="none"
                    stroke={color}
                    strokeWidth={2.5}
                    strokeLinecap="round"
                    markerEnd={phaseMarkerEnd(trail.signal.phase)}
                  />
                  {chip && (
                    <text
                      x={curve.midX}
                      y={curve.midY - 6}
                      textAnchor="middle"
                      fontSize="10.5"
                      fontWeight="600"
                      fill={color}
                    >
                      {chip}
                    </text>
                  )}
                </g>
              );
            })}

            {/* 3. 真实在飞连线（start / stream = 蓝色流动虚线，wait = 橙色等待脉冲） */}
            {renderedActive.map(({ sig, curve }) => {
              const color = phaseStrokeColor(sig.phase);
              const isWait = sig.phase === "wait";
              const chip = formatSignalChip(sig);
              return (
                <g key={sig.flowId}>
                  <path
                    d={curve.d}
                    fill="none"
                    stroke={color}
                    strokeOpacity={0.24}
                    strokeWidth={6}
                    strokeLinecap="round"
                  />
                  <path
                    d={curve.d}
                    fill="none"
                    stroke={color}
                    strokeWidth={2.6}
                    strokeLinecap="round"
                    markerEnd={phaseMarkerEnd(sig.phase)}
                    style={!isWait ? { animationDuration: streamDurationSec(sig) } : undefined}
                    className={isWait ? "mio-flow-wait-pulse" : "mio-flow-dash"}
                  />
                  {chip && (
                    <g transform={`translate(${curve.midX.toFixed(1)}, ${(curve.midY - 10).toFixed(1)})`}>
                      <rect
                        x={-(chip.length * 3.6 + 10)}
                        y={-9}
                        width={chip.length * 7.2 + 20}
                        height={17}
                        rx={8.5}
                        fill="var(--mio-surface)"
                        fillOpacity={0.94}
                        stroke={color}
                        strokeOpacity={0.55}
                        strokeWidth={1}
                      />
                      <text
                        x={0}
                        y={3}
                        textAnchor="middle"
                        fontSize="10"
                        fontWeight="600"
                        fill={color}
                      >
                        {chip}
                      </text>
                    </g>
                  )}
                </g>
              );
            })}
          </svg>

          {/* 12 模块交互卡片层 */}
          {FLOW_MODULE_IDS.map((id) => {
            const meta = FLOW_MODULE_META[id];
            const summary = modules[id];
            const liveKind = activeByModule.get(id);
            const selected = selectedModule === id;
            const runtimeBadge =
              id === "runtime"
                ? runtimeSubTargets[0] ?? summary.lastSubTarget
                : null;

            const dotClass =
              liveKind === "wait"
                ? "animate-pulse bg-[var(--mio-flow-wait)]"
                : liveKind === "stream"
                  ? "animate-pulse bg-[var(--mio-flow-active)]"
                  : summary.lastPhase === "error" || summary.lastPhase === "deny"
                    ? "bg-[var(--mio-danger)]"
                    : summary.totalCount > 0
                      ? "bg-[var(--mio-success)]"
                      : "bg-[var(--mio-text-muted)]/40";

            return (
              <button
                key={id}
                type="button"
                onClick={() => onSelectModule(id)}
                style={{
                  left: `${(meta.x / BOARD_W) * 100}%`,
                  top: `${(meta.y / BOARD_H) * 100}%`,
                  width: `${(NODE_W / BOARD_W) * 100}%`,
                  boxShadow: selected
                    ? "var(--mio-shadow-float)"
                    : liveKind === "stream"
                      ? "0 0 0 1px color-mix(in srgb, var(--mio-flow-active) 48%, transparent), 0 8px 22px -10px color-mix(in srgb, var(--mio-flow-active) 55%, transparent)"
                      : liveKind === "wait"
                        ? "0 0 0 1px color-mix(in srgb, var(--mio-flow-wait) 50%, transparent), 0 8px 22px -10px color-mix(in srgb, var(--mio-flow-wait) 50%, transparent)"
                        : undefined,
                }}
                className={`mio-slot-inset mio-tactile absolute -translate-x-1/2 -translate-y-1/2 cursor-pointer rounded-[14px] px-3 py-2 text-left transition-colors ${
                  selected
                    ? "border-[var(--mio-accent)] ring-2 ring-[var(--mio-accent)]/25"
                    : liveKind === "stream"
                      ? "border-[var(--mio-flow-active)]/75"
                      : liveKind === "wait"
                        ? "border-[var(--mio-flow-wait)]/75"
                        : ""
                }`}
              >
                <div className="flex items-center justify-between gap-1.5">
                  <span className="flex min-w-0 items-center gap-1.5">
                    <meta.Icon
                      className={`h-3.5 w-3.5 shrink-0 ${
                        liveKind === "stream"
                          ? "text-[var(--mio-flow-active)]"
                          : liveKind === "wait"
                            ? "text-[var(--mio-flow-wait)]"
                            : selected
                              ? "text-[var(--mio-accent)]"
                              : "text-[var(--mio-text-muted)]"
                      }`}
                    />
                    <span className="truncate text-[12px] font-semibold text-[var(--mio-text)]">
                      {meta.title}
                    </span>
                  </span>
                  <span className={`h-2 w-2 shrink-0 rounded-full ${dotClass}`} />
                </div>

                <div className="mt-1.5 flex items-center justify-between gap-1">
                  <span className="truncate text-[10.5px] text-[var(--mio-text-muted)]">
                    {runtimeBadge ? (
                      <span className="rounded bg-[var(--mio-accent-soft)]/70 px-1.5 py-0.5 font-mono text-[10px] text-[var(--mio-accent-soft-fg)]">
                        {runtimeBadge}
                      </span>
                    ) : (
                      summary.lastLabel || meta.subtitle
                    )}
                  </span>
                  {summary.totalCount > 0 && (
                    <span className="shrink-0 rounded-full bg-[var(--mio-surface-container)] px-1.5 py-0.2 font-mono text-[10px] text-[var(--mio-text-muted)]">
                      {summary.totalCount}
                    </span>
                  )}
                </div>
              </button>
            );
          })}
        </div>
      </div>
    </EntityCard>
  );
}
