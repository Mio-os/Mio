import {
  AppIcons,
  Badge,
  EmptyState,
  EntityCard,
  IconButton,
  resolveStyleKit,
  SegmentedPill,
  showToast,
  Surface,
} from "@/designsystem";
import { memo, useCallback, useEffect, useMemo, useState } from "react";
import { useClientScope } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";
import { useThemeStore } from "@/store/themeStore";
import {
  buildTraceTurns,
  filterSessionNetworkLogs,
  fmtTraceClock,
  fmtTraceDuration,
  formatTraceTurnReason,
  isErrorTraceTurnReason,
  spanBarColor,
  type TraceFilter,
  type TraceSource,
} from "./traceModel";

/**
 * 升级版会话轨迹瀑布流（接入共享会话 SWR 缓存 + Prompt 原文快照按需加载 + 网络抓包对照）。
 */
export const SessionTraceView = memo(function SessionTraceView({
  sessionId,
  visible = true,
}: {
  sessionId: string | null;
  visible?: boolean;
}) {
  const client = useNodeStore((s) => s.client);
  const styleKitId = useThemeStore((s) => s.styleKitId);
  const isLiveContentChrome = resolveStyleKit(styleKitId).chromeBlurTarget === "live_content";
  const scope = useClientScope(client);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const cachedLogs = usePageCacheStore((s) => (sessionId ? s.sessionLogs[sessionId] : undefined));
  const netLogs = usePageCacheStore((s) => s.networkLogs);
  const ensureSessionInsights = usePageCacheStore((s) => s.ensureSessionInsights);

  const records = cachedLogs?.records ?? [];
  const [source, setSource] = useState<TraceSource>("waterfall");
  const [filter, setFilter] = useState<TraceFilter>("all");
  const [expandedId, setExpandedId] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);
  const [snapshots, setSnapshots] = useState<Record<string, string>>({});
  const [loadingHash, setLoadingHash] = useState<string | null>(null);

  const load = useCallback(
    async (force = false) => {
      const run = scope.beginChannel("load");
      if (!run) return;
      const hasWarmData = Boolean(cachedLogs) || netLogs.length > 0;
      if (force || !hasWarmData) setLoading(true);
      try {
        await ensureSessionInsights(run.client, activeNodeId, sessionId, {
          includeNet: true,
          force,
        });
      } finally {
        run.apply(() => setLoading(false));
      }
    },
    [scope, activeNodeId, sessionId, cachedLogs, netLogs.length, ensureSessionInsights],
  );

  useEffect(() => {
    scope.invalidateChannel("load");
    scope.invalidateChannel("snapshot");
    setSnapshots({});
    setExpandedId(null);
    setLoadingHash(null);
    setLoading(false);
  }, [client, sessionId, scope]);

  useEffect(() => {
    if (!visible) return;
    void load(false);
  }, [client, visible, load]);

  async function loadPromptSnapshot(hash: string) {
    if (snapshots[hash] !== undefined) return;
    const run = scope.beginChannel("snapshot");
    if (!run) return;
    setLoadingHash(hash);
    try {
      const text = await run.client.getPromptSnapshot(hash);
      run.apply(() =>
        setSnapshots((prev) => ({ ...prev, [hash]: text ?? "（服务端未保留该快照原文）" })),
      );
    } catch (e) {
      run.apply(() => showToast(e instanceof Error ? e.message : String(e), "error"));
    } finally {
      run.apply(() => setLoadingHash((prev) => (prev === hash ? null : prev)));
    }
  }

  const turns = useMemo(() => buildTraceTurns(records), [records]);
  const sessionNetLogs = useMemo(
    () => filterSessionNetworkLogs(netLogs, records, sessionId),
    [netLogs, records, sessionId],
  );

  const filteredTurns = useMemo(() => {
    if (filter === "all") return turns;
    return turns
      .map((t) => ({
        ...t,
        spans: t.spans.filter((s) => {
          if (filter === "tool") return s.category === "tool";
          if (filter === "llm") return s.category === "llm" || s.category === "context";
          if (filter === "error") return Boolean(s.isError);
          return true;
        }),
      }))
      .filter(
        (t) => t.spans.length > 0 || (filter === "error" && isErrorTraceTurnReason(t.reason)),
      );
  }, [turns, filter]);

  return (
    <div
      className={`mio-scroll-reserved flex min-h-0 flex-1 flex-col pb-8 pl-6 pr-mio-xl ${
        isLiveContentChrome
          ? "pt-[calc(var(--mio-top-bar-inset)+var(--mio-space-lg))]"
          : "mio-scroll-top-fade mt-[var(--mio-top-bar-inset)] pt-4"
      }`}
    >
      <div className="mx-auto flex min-h-full w-full max-w-[1060px] flex-1 flex-col gap-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex flex-wrap items-center gap-3">
            <span className="text-mio-md font-semibold text-[var(--mio-text)]">会话轨迹</span>
            <SegmentedPill
              size="sm"
              value={source}
              onChange={setSource}
              options={[
                { value: "waterfall", label: `执行瀑布流 (${turns.length} 轮)` },
                { value: "network", label: `网络请求 (${sessionNetLogs.length})` },
              ]}
            />
          </div>

          <div className="flex items-center gap-2">
            {source === "waterfall" && (
              <SegmentedPill
                size="sm"
                value={filter}
                onChange={setFilter}
                options={[
                  { value: "all", label: "全部" },
                  { value: "tool", label: "工具" },
                  { value: "llm", label: "推理与上下文" },
                  { value: "error", label: "异常" },
                ]}
              />
            )}
            <IconButton label="刷新轨迹" size="sm" onClick={() => void load(true)} disabled={loading}>
              <AppIcons.Refresh className={`h-4 w-4 ${loading ? "animate-spin" : ""}`} />
            </IconButton>
          </div>
        </div>

        {loading && records.length === 0 && sessionNetLogs.length === 0 ? (
          <div className="flex justify-center py-12">
            <AppIcons.Loading className="h-5 w-5 animate-spin text-[var(--mio-accent)]" />
          </div>
        ) : source === "network" ? (
          sessionNetLogs.length === 0 ? (
            <EntityCard className="flex flex-1 items-center justify-center py-12">
              <EmptyState size="panel" icon="Heartbeat" />
            </EntityCard>
          ) : (
            <div className="flex flex-col gap-2">
              {sessionNetLogs.slice(0, 40).map((entry) => {
                const open = expandedId === entry.id;
                const ok = !entry.error && (!entry.responseCode || entry.responseCode < 400);
                return (
                  <EntityCard key={entry.id} padding="sm" className="flex flex-col gap-2">
                    <button
                      type="button"
                      onClick={() => setExpandedId(open ? null : entry.id)}
                      className="flex w-full cursor-pointer items-center justify-between gap-3 text-left text-mio-sm"
                    >
                      <div className="flex min-w-0 items-center gap-2">
                        <Badge
                          tone={ok ? "neutral" : "danger"}
                          mono
                          className={ok ? "px-2 font-semibold text-[var(--mio-text)]" : "px-2 font-semibold"}
                        >
                          {entry.method} {entry.responseCode ?? "ERR"}
                        </Badge>
                        <span className="truncate font-mono text-mio-sm text-[var(--mio-text)]">
                          {entry.url}
                        </span>
                      </div>
                      <span className="shrink-0 font-mono text-mio-xs text-[var(--mio-text-muted)]">
                        {entry.durationMs != null ? fmtTraceDuration(entry.durationMs) : "—"} ·{" "}
                        {fmtTraceClock(entry.timestamp)}
                      </span>
                    </button>
                    {open && (
                      <pre className="m-0 max-h-[260px] overflow-auto rounded-mio-sm border border-[var(--mio-border)]/70 bg-[var(--mio-bg)] p-3 font-mono text-mio-xs leading-relaxed text-[var(--mio-text)]">
                        {entry.error || entry.responseBody || "（无响应正文）"}
                      </pre>
                    )}
                  </EntityCard>
                );
              })}
            </div>
          )
        ) : filteredTurns.length === 0 ? (
          <EntityCard className="flex flex-1 items-center justify-center py-12">
            <EmptyState size="panel" icon="ViewTrace" />
          </EntityCard>
        ) : (
          filteredTurns.map((turn) => {
            const totalMs = Math.max(1, turn.endMs - turn.startMs);
            return (
              <EntityCard key={`turn-${turn.index}-${turn.startMs}`} className="flex flex-col gap-3">
                <div className="flex flex-wrap items-center justify-between gap-2 border-b border-[var(--mio-border)]/60 pb-2.5">
                  <div className="flex items-center gap-2">
                    <span className="text-mio-base font-semibold text-[var(--mio-text)]">
                      第 {turn.index} 轮
                    </span>
                    {turn.model && (
                      <Badge tone="neutral" size="sm" mono>
                        {turn.model}
                      </Badge>
                    )}
                    <span
                      className={`rounded-full px-2 py-0.5 text-mio-xs font-medium ${
                        isErrorTraceTurnReason(turn.reason)
                          ? "bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]"
                          : "bg-[var(--mio-accent-soft)]/60 text-[var(--mio-accent-soft-fg)]"
                      }`}
                    >
                      {formatTraceTurnReason(turn.reason)}
                    </span>
                  </div>
                  <span className="font-mono text-mio-xs text-[var(--mio-text-muted)]">
                    {fmtTraceClock(turn.startMs)} · 总耗时 {fmtTraceDuration(turn.endMs - turn.startMs)}
                  </span>
                </div>

                <div className="mio-scroll-hidden overflow-x-auto">
                <div className="flex min-w-[472px] flex-col gap-1.5">
                  {turn.spans.map((span) => {
                    const dur = Math.max(0, span.endMs - span.startMs);
                    const leftPct = Math.min(96, Math.max(0, ((span.startMs - turn.startMs) / totalMs) * 100));
                    const widthPct = Math.min(100 - leftPct, Math.max(2.5, (dur / totalMs) * 100));
                    const open = expandedId === span.id;
                    const snapText = span.snapshotHash ? snapshots[span.snapshotHash] : undefined;

                    return (
                      <div key={span.id} className="flex flex-col">
                        <button
                          type="button"
                          onClick={() => setExpandedId(open ? null : span.id)}
                          className="grid w-full cursor-pointer grid-cols-[minmax(240px,1.75fr)_minmax(140px,1.6fr)_68px] items-center gap-3 rounded-mio-sm px-2.5 py-1.5 text-left"
                        >
                          <div className="flex min-w-0 items-center gap-2">
                            <span className={`h-2 w-2 shrink-0 rounded-full ${spanBarColor(span)}`} />
                            <span className="truncate text-mio-sm text-[var(--mio-text)]">
                              {span.label}
                            </span>
                            {span.sublabel && (
                              <span className="shrink-0 font-mono text-mio-2xs text-[var(--mio-text-muted)]">
                                {span.sublabel}
                              </span>
                            )}
                          </div>

                          <div className="relative h-2.5 w-full overflow-hidden rounded-full bg-[var(--mio-surface-container)]">
                            <div
                              style={{ left: `${leftPct}%`, width: `${widthPct}%` }}
                              className={`absolute top-0 bottom-0 rounded-full ${spanBarColor(span)}`}
                            />
                          </div>

                          <span className="text-right font-mono text-mio-xs text-[var(--mio-text-muted)]">
                            {dur > 0 ? fmtTraceDuration(dur) : "瞬时"}
                          </span>
                        </button>

                        {open && (
                          <div className="mx-2.5 my-1.5 flex flex-col gap-2">
                            <pre className="m-0 max-h-[240px] overflow-auto rounded-mio-sm border border-[var(--mio-border)]/70 bg-[var(--mio-bg)] p-3 font-mono text-mio-xs leading-relaxed whitespace-pre-wrap text-[var(--mio-text)]">
                              {span.detailText || JSON.stringify(span.raw, null, 2)}
                            </pre>
                            {span.snapshotHash && (
                              <div className="flex flex-col gap-1.5">
                                {snapText === undefined ? (
                                  <button
                                    type="button"
                                    disabled={loadingHash === span.snapshotHash}
                                    onClick={() => void loadPromptSnapshot(span.snapshotHash!)}
                                    className="mio-tactile w-fit cursor-pointer rounded-full border border-[var(--mio-accent)]/50 bg-[var(--mio-accent-soft)]/50 px-3 py-1 text-mio-xs font-medium text-[var(--mio-accent-soft-fg)] disabled:opacity-50"
                                  >
                                    {loadingHash === span.snapshotHash
                                      ? "拉取 Prompt 快照中…"
                                      : "查看完整 Prompt 原文快照"}
                                  </button>
                                ) : (
                                  <Surface as="pre" slot="codeBlock" className="m-0 max-h-[320px] overflow-auto rounded-mio-sm border-[var(--mio-accent)]/35 p-3 font-mono text-mio-xs leading-relaxed whitespace-pre-wrap text-[var(--mio-text)]">
                                    {snapText}
                                  </Surface>
                                )}
                              </div>
                            )}
                          </div>
                        )}
                      </div>
                    );
                  })}
                </div>
                </div>
              </EntityCard>
            );
          })
        )}
      </div>
    </div>
  );
});
