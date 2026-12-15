import type { BackgroundJobSnapshot } from "@/api/configTypes";
import { Badge, EmptyState, Surface } from "@/designsystem";

export function formatShortTime(ts?: number): string {
  if (!ts) return "";
  const d = new Date(ts);
  const hh = String(d.getHours()).padStart(2, "0");
  const mi = String(d.getMinutes()).padStart(2, "0");
  const ss = String(d.getSeconds()).padStart(2, "0");
  return `${hh}:${mi}:${ss}`;
}

export function formatJobState(state: string): { label: string; running: boolean; danger: boolean } {
  const s = state.toLowerCase();
  if (s === "running") return { label: "运行中", running: true, danger: false };
  if (s === "finished" || s === "completed" || s === "succeeded" || s === "done") {
    return { label: "已完成", running: false, danger: false };
  }
  if (s === "failed" || s === "error") return { label: "失败", running: false, danger: true };
  if (s === "cancelled" || s === "canceled") {
    return { label: "已取消", running: false, danger: false };
  }
  return { label: state, running: false, danger: false };
}

function formatJobKind(kind?: string): string {
  const k = (kind ?? "").toLowerCase();
  if (!k) return "";
  if (k === "shell" || k === "process") return "Shell";
  if (k === "video") return "视频";
  if (k === "image" || k === "comfy" || k === "comfyui") return "图像";
  if (k === "automation") return "自动化";
  return kind ?? "";
}

function formatDuration(startedAt?: number, finishedAt?: number | null): string {
  if (!startedAt || !finishedAt || finishedAt < startedAt) return "";
  const sec = Math.max(0, Math.round((finishedAt - startedAt) / 1000));
  if (sec < 60) return `${sec}s`;
  const m = Math.floor(sec / 60);
  const rem = sec % 60;
  return rem > 0 ? `${m}m ${rem}s` : `${m}m`;
}

interface BackgroundJobCardProps {
  job: BackgroundJobSnapshot;
  expanded: boolean;
  output?: string;
  loadingOutput: boolean;
  canCancel: boolean;
  onToggleOutput: () => void;
  onRefreshOutput: () => void;
  onCancel: () => void;
}

/** 后台作业单行卡片（展示类型、状态、耗时、错误、产物与可折叠实时输出）。 */
export function BackgroundJobCard({
  job,
  expanded,
  output,
  loadingOutput,
  canCancel,
  onToggleOutput,
  onRefreshOutput,
  onCancel,
}: BackgroundJobCardProps) {
  const st = formatJobState(job.state);
  const kindLabel = formatJobKind(job.kind);
  const durationLabel = formatDuration(job.startedAt, job.finishedAt);

  return (
    <div className="rounded-[12px] border border-[var(--mio-border)]/70 p-3 text-[12.5px]">
      <div className="flex items-center justify-between gap-2">
        <div className="min-w-0 flex-1">
          <div className="flex items-center gap-1.5">
            {kindLabel && <Badge>{kindLabel}</Badge>}
            <span className="truncate font-medium text-[var(--mio-text)]">
              {job.title || job.command || job.id}
            </span>
          </div>
          <div className="mt-0.5 flex flex-wrap items-center gap-2 text-[11px] text-[var(--mio-text-muted)]">
            <span
              className={
                st.danger
                  ? "font-medium text-[var(--mio-danger)]"
                  : st.running
                    ? "font-medium text-[var(--mio-accent)]"
                    : ""
              }
            >
              {st.label}
            </span>
            {typeof job.exit === "number" && <span className="font-mono">exit={job.exit}</span>}
            {durationLabel && <span className="font-mono">{durationLabel}</span>}
            {job.startedAt && <span className="font-mono">{formatShortTime(job.startedAt)}</span>}
          </div>
          {job.summary && (
            <div className="mt-1 truncate text-[11.5px] text-[var(--mio-text-muted)]">
              {job.summary}
            </div>
          )}
          {job.error && (
            <div className="mt-1.5 rounded-[8px] bg-[var(--mio-danger-soft)] px-2 py-1 text-[11px] text-[var(--mio-danger)]">
              {job.error}
            </div>
          )}
          {job.artifacts && job.artifacts.length > 0 && (
            <div className="mt-1.5 flex flex-wrap gap-1">
              {job.artifacts.map((art, idx) => {
                const label =
                  typeof art === "string"
                    ? art
                    : art?.label?.trim() || art?.uri?.trim() || art?.kind?.trim() || `产物 ${idx + 1}`;
                const title =
                  typeof art === "string" ? art : [art?.kind, art?.uri].filter(Boolean).join(" · ");
                return (
                  <Badge
                    key={`${idx}-${typeof art === "string" ? art : art?.uri || art?.label || art?.kind || idx}`}
                    pill={false}
                    mono
                    className="max-w-full truncate"
                    title={title || label}
                  >
                    {label}
                  </Badge>
                );
              })}
            </div>
          )}
        </div>
        <div className="flex shrink-0 items-center gap-1.5">
          <button
            type="button"
            onClick={onToggleOutput}
            className="mio-tactile cursor-pointer rounded-[8px] border border-[var(--mio-border)]/70 px-2.5 py-1 text-[11.5px] text-[var(--mio-text-muted)]"
          >
            {expanded ? "收起输出" : "查看输出"}
          </button>
          {st.running && canCancel && (
            <button
              type="button"
              onClick={onCancel}
              className="mio-tactile cursor-pointer rounded-[8px] bg-[var(--mio-danger-soft)] px-2.5 py-1 text-[11.5px] font-medium text-[var(--mio-danger)]"
            >
              取消
            </button>
          )}
        </div>
      </div>

      {expanded && (
        <div className="mt-2.5 space-y-1.5">
          <div className="flex items-center justify-between text-[11px] text-[var(--mio-text-muted)]">
            <span className="truncate font-mono">{job.command || job.id}</span>
            <button
              type="button"
              disabled={loadingOutput}
              onClick={onRefreshOutput}
              className="mio-tactile cursor-pointer text-[var(--mio-accent)] disabled:opacity-45"
            >
              {loadingOutput ? "读取中…" : "刷新输出"}
            </button>
          </div>
          {loadingOutput && output === undefined ? (
            <Surface as="pre" slot="codeBlock" className="mio-scroll-hidden m-0 max-h-[200px] select-text overflow-auto rounded-[10px] px-3 py-2 font-mono text-[11.5px] leading-relaxed whitespace-pre-wrap break-all text-[var(--mio-text)]">
              正在读取输出…
            </Surface>
          ) : output ? (
            <Surface as="pre" slot="codeBlock" className="mio-scroll-hidden m-0 max-h-[200px] select-text overflow-auto rounded-[10px] px-3 py-2 font-mono text-[11.5px] leading-relaxed whitespace-pre-wrap break-all text-[var(--mio-text)]">
              {output}
            </Surface>
          ) : (
            <Surface slot="codeBlock" className="rounded-[10px]">
              <EmptyState label="暂无输出" className="py-4" />
            </Surface>
          )}
        </div>
      )}
    </div>
  );
}
