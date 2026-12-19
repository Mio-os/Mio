import { useCallback, useEffect, useRef, useState } from "react";
import { hasNodeCapability } from "@/api/capabilities";
import type { ActiveBackgroundRun, BackgroundJobSnapshot } from "@/api/configTypes";
import type { WorkspaceCheckpoint } from "@/api/runtimeTypes";
import type { ChatSession } from "@/api/types";
import {
  AppIcons,
  ConfirmDialog,
  EmptyState,
  IconButton,
  ModalDialog,
  Popover,
  showToast,
} from "@/designsystem";
import { useClientScope } from "@/shared";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { BackgroundJobCard, formatShortTime } from "./BackgroundJobCard";
import { SessionCheckpointsDialog } from "./SessionCheckpointsDialog";

interface BackgroundCenterPopoverProps {
  open: boolean;
  onClose: () => void;
  sessionId: string | null;
  onOpenSubagent?: (subSession: ChatSession) => void;
  onOpenSessionId?: (sessionId: string) => void;
  onActiveCountChange?: (count: number) => void;
}

type DetailDialog = null | "subagents" | "jobs" | "checkpoints";

/**
 * 右上角后台中心（1:1 对齐安卓 `BackgroundCenterButton.kt`）：
 * - 实时聚合子代理会话、后台 Shell 作业（可展开实时日志输出）、运行中自动化任务与共享浏览器；
 * - 订阅 `backgroundRevision` 与 `generatingSessions`，角标即使在菜单收起时也保持真实同步；
 * - 接口报错显式呈现，不再静默吞掉假装「暂无」。
 */
export function BackgroundCenterPopover({
  open,
  onClose,
  sessionId,
  onOpenSubagent,
  onOpenSessionId,
  onActiveCountChange,
}: BackgroundCenterPopoverProps) {
  const client = useNodeStore((s) => s.client);
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const generatingSessions = useChatStore((s) => s.generatingSessions);
  const backgroundRevision = useChatStore((s) => s.backgroundRevision);
  const viewedSubagent = useChatStore((s) => s.viewedSubagent);
  const deleteSession = useChatStore((s) => s.deleteSession);

  const hasBrowser = hasNodeCapability(serverInfo, "browser");
  const parentSessionId = viewedSubagent?.parentSessionId || sessionId;

  const [subagents, setSubagents] = useState<ChatSession[]>([]);
  const [activeRunIds, setActiveRunIds] = useState<ReadonlySet<string>>(() => new Set());
  const [jobs, setJobs] = useState<BackgroundJobSnapshot[]>([]);
  const [automations, setAutomations] = useState<ActiveBackgroundRun[]>([]);
  const [checkpoints, setCheckpoints] = useState<WorkspaceCheckpoint[]>([]);
  const [loading, setLoading] = useState(false);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [dialog, setDialog] = useState<DetailDialog>(null);

  const [expandedJobId, setExpandedJobId] = useState<string | null>(null);
  const [jobOutputs, setJobOutputs] = useState<Record<string, string>>({});
  const [loadingOutputId, setLoadingOutputId] = useState<string | null>(null);
  const [deleteSubTarget, setDeleteSubTarget] = useState<ChatSession | null>(null);
  const [deletingSub, setDeletingSub] = useState(false);
  const refreshSeqRef = useRef(0);
  const scope = useClientScope(client);

  useEffect(() => {
    scope.invalidateChannel("jobOutput");
    setJobOutputs({});
    setExpandedJobId(null);
    setLoadingOutputId(null);
    setDeleteSubTarget(null);
    setDeletingSub(false);
    setDialog(null);
  }, [client, scope]);

  const refresh = useCallback(async () => {
    const seq = ++refreshSeqRef.current;
    if (!client) {
      setSubagents([]);
      setActiveRunIds(new Set());
      setJobs([]);
      setAutomations([]);
      setCheckpoints([]);
      setLoadError(null);
      setLoading(false);
      return;
    }
    setLoading(true);
    const errors: string[] = [];
    const [subsRes, runsRes, jobsRes, autoRes, cpRes] = await Promise.allSettled([
      parentSessionId ? client.listSubagentSessions(parentSessionId) : Promise.resolve([]),
      client.listRuns(),
      client.listBackgroundJobs(),
      client.listActiveAutomations(),
      parentSessionId ? client.listSessionCheckpoints(parentSessionId, 50) : Promise.resolve([]),
    ]);
    if (seq !== refreshSeqRef.current) return;

    if (subsRes.status === "fulfilled") {
      setSubagents(subsRes.value);
    } else {
      errors.push(`子代理：${subsRes.reason instanceof Error ? subsRes.reason.message : String(subsRes.reason)}`);
    }

    if (runsRes.status === "fulfilled") {
      const nextIds = new Set<string>();
      for (const r of runsRes.value) {
        const st = String(r.state || "").toUpperCase();
        if (st === "RUNNING" || st === "QUEUED") nextIds.add(r.sessionId);
      }
      setActiveRunIds(nextIds);
    }

    if (jobsRes.status === "fulfilled") {
      // 严格对齐安卓 BackgroundCenterViewModel：新对话（无父会话）不混入其他会话的后台作业
      const scopedJobs = parentSessionId
        ? jobsRes.value.filter((j) => !j.sessionId || j.sessionId === parentSessionId)
        : [];
      setJobs(scopedJobs);
    } else {
      errors.push(`后台作业：${jobsRes.reason instanceof Error ? jobsRes.reason.message : String(jobsRes.reason)}`);
    }

    if (autoRes.status === "fulfilled") {
      setAutomations(autoRes.value);
    } else {
      setAutomations([]);
    }

    if (cpRes.status === "fulfilled") {
      setCheckpoints(cpRes.value);
    } else {
      setCheckpoints([]);
    }

    setLoadError(errors.length > 0 ? errors.join("；") : null);
    setLoading(false);
  }, [client, parentSessionId]);

  useEffect(() => {
    void refresh();
  }, [refresh, backgroundRevision, open, dialog]);

  const isSubRunning = (id: string) => Boolean(generatingSessions[id]) || activeRunIds.has(id);
  const runningSubagents = subagents.filter((sub) => isSubRunning(sub.id)).length;
  const runningJobsList = jobs.filter((j) => j.state.toLowerCase() === "running");
  const finishedJobsList = jobs.filter((j) => j.state.toLowerCase() !== "running");
  const runningJobs = runningJobsList.length;
  const totalActiveCount = runningSubagents + runningJobs + automations.length;

  useEffect(() => {
    onActiveCountChange?.(totalActiveCount);
  }, [totalActiveCount, onActiveCountChange]);

  const fetchJobOutput = useCallback(
    async (jobId: string) => {
      const run = scope.beginChannel("jobOutput");
      if (!run) return;
      setLoadingOutputId(jobId);
      try {
        const text = await run.client.readBackgroundJobOutput(jobId);
        run.apply(() => setJobOutputs((prev) => ({ ...prev, [jobId]: text })));
      } catch (err) {
        run.apply(() =>
          setJobOutputs((prev) => ({
            ...prev,
            [jobId]: `读取输出失败：${err instanceof Error ? err.message : String(err)}`,
          })),
        );
      } finally {
        run.apply(() => setLoadingOutputId((cur) => (cur === jobId ? null : cur)));
      }
    },
    [scope],
  );

  function toggleJobOutput(jobId: string) {
    if (expandedJobId === jobId) {
      setExpandedJobId(null);
      return;
    }
    setExpandedJobId(jobId);
    void fetchJobOutput(jobId);
  }

  async function handleStopSubagent(subId: string) {
    const run = scope.begin();
    if (!run) return;
    try {
      await run.client.stopSession(subId);
      if (!run.isCurrent()) return;
      await refresh();
    } catch (err) {
      run.apply(() =>
        setLoadError(`停止子代理失败：${err instanceof Error ? err.message : String(err)}`),
      );
    }
  }

  async function handleCancelJob(jobId: string) {
    const run = scope.begin();
    if (!run) return;
    try {
      await run.client.cancelBackgroundJob(jobId);
      if (!run.isCurrent()) return;
      await refresh();
    } catch (err) {
      run.apply(() =>
        setLoadError(`取消后台作业失败：${err instanceof Error ? err.message : String(err)}`),
      );
    }
  }

  return (
    <>
      <Popover open={open} onClose={onClose} align="right" side="bottom" widthClass="w-[260px]">
        <div className="flex flex-col gap-0.5 p-1">
          <button
            type="button"
            onClick={() => {
              onClose();
              setDialog("subagents");
            }}
            className="mio-pressable flex w-full cursor-pointer items-center justify-between gap-2 rounded-[11px] px-3 py-2 text-left text-[13px] text-[var(--mio-text)]"
          >
            <span className="flex items-center gap-2.5">
              <AppIcons.Agent className="h-[18px] w-[18px] text-[var(--mio-text-muted)]" />
              <span className="font-medium">子代理</span>
            </span>
            <span className="text-[12px] text-[var(--mio-text-muted)]">
              {runningSubagents > 0
                ? `运行中 ${runningSubagents}/${subagents.length}`
                : subagents.length > 0
                  ? `${subagents.length} 个`
                  : "暂无"}
            </span>
          </button>

          <button
            type="button"
            onClick={() => {
              onClose();
              setDialog("jobs");
            }}
            className="mio-pressable flex w-full cursor-pointer items-center justify-between gap-2 rounded-[11px] px-3 py-2 text-left text-[13px] text-[var(--mio-text)]"
          >
            <span className="flex items-center gap-2.5">
              <AppIcons.BackgroundCenter className="h-[18px] w-[18px] text-[var(--mio-text-muted)]" />
              <span className="font-medium">后台任务</span>
            </span>
            <span className="text-[12px] text-[var(--mio-text-muted)]">
              {runningJobs + automations.length > 0
                ? `运行中 ${runningJobs + automations.length}`
                : jobs.length > 0
                  ? `${jobs.length} 项`
                  : "暂无"}
            </span>
          </button>

          <button
            type="button"
            onClick={() => {
              onClose();
              setDialog("checkpoints");
            }}
            className="mio-pressable flex w-full cursor-pointer items-center justify-between gap-2 rounded-[11px] px-3 py-2 text-left text-[13px] text-[var(--mio-text)]"
          >
            <span className="flex items-center gap-2.5">
              <AppIcons.ResetAfter className="h-[18px] w-[18px] text-[var(--mio-text-muted)]" />
              <span className="font-medium">代码快照</span>
            </span>
            <span className="text-[12px] text-[var(--mio-text-muted)]">
              {checkpoints.length > 0 ? `${checkpoints.length} 个` : "暂无"}
            </span>
          </button>

          {hasBrowser && (
            <>
              <div className="my-1 h-px bg-[var(--mio-border)]/70" />
              <button
                type="button"
                onClick={() => {
                  onClose();
                  showToast("共享浏览器已就绪：AI 调用 browser_* 工具时将通过本机 CDP 自动接管", "info");
                }}
                className="mio-pressable flex w-full cursor-pointer items-center justify-between gap-2 rounded-[11px] px-3 py-2 text-left text-[13px] text-[var(--mio-text)]"
              >
                <span className="flex items-center gap-2.5">
                  <AppIcons.OpenExternal className="h-[18px] w-[18px] text-[var(--mio-text-muted)]" />
                  <span className="font-medium">共享浏览器</span>
                </span>
                <span className="text-[12px] text-[var(--mio-text-muted)]">就绪</span>
              </button>
            </>
          )}

          {loadError && (
            <div className="mt-1 rounded-[9px] bg-[var(--mio-danger-soft)] px-2.5 py-1.5 text-[11px] text-[var(--mio-danger)]">
              {loadError}
            </div>
          )}
        </div>
      </Popover>

      <ModalDialog
        open={dialog === "subagents"}
        onClose={() => setDialog(null)}
        maxWidthClass="max-w-[500px]"
      >
        <div className="flex h-[50px] items-center justify-between border-b border-[var(--mio-border)]/70 px-5">
          <div className="flex items-center gap-2">
            <span className="text-[14.5px] font-semibold">子代理会话</span>
            {subagents.length > 0 && (
              <span className="rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 text-[11px] text-[var(--mio-text-muted)]">
                {subagents.length}
              </span>
            )}
          </div>
          <div className="flex items-center gap-1">
            <IconButton label="刷新" size="sm" onClick={() => void refresh()}>
              <AppIcons.Refresh className={`h-3.5 w-3.5 ${loading ? "animate-spin" : ""}`} />
            </IconButton>
            <IconButton label="关闭" size="sm" onClick={() => setDialog(null)}>
              <AppIcons.Close className="h-4 w-4" />
            </IconButton>
          </div>
        </div>
        <div className="mio-scroll-hidden max-h-[380px] overflow-y-auto p-3">
          {loadError && (
            <div className="mb-2.5 rounded-[10px] border border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-3 py-2 text-[12px] text-[var(--mio-danger)]">
              {loadError}
            </div>
          )}
          {subagents.length === 0 ? (
            <EmptyState className="py-8" />
          ) : (
            <div className="flex flex-col gap-1.5">
              {subagents.map((sub) => {
                const running = isSubRunning(sub.id);
                return (
                  <div
                    key={sub.id}
                    className="mio-pressable flex items-center justify-between gap-2 rounded-[12px] border border-[var(--mio-border)]/70 px-3 py-2.5"
                  >
                    <button
                      type="button"
                      onClick={() => {
                        setDialog(null);
                        onOpenSubagent?.(sub);
                      }}
                      className="flex min-w-0 flex-1 cursor-pointer items-center gap-2.5 text-left"
                    >
                      <span
                        className={`h-2 w-2 shrink-0 rounded-full ${
                          running ? "animate-pulse bg-[var(--mio-accent)]" : "bg-[var(--mio-success)]"
                        }`}
                      />
                      <div className="min-w-0 flex-1">
                        <div className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                          {sub.title || sub.id}
                        </div>
                        <div className="mt-0.5 flex items-center gap-2 text-[11px] text-[var(--mio-text-muted)]">
                          <span>{running ? "运行中" : "已结束"}</span>
                          {sub.updatedAt > 0 && (
                            <span className="font-mono">{formatShortTime(sub.updatedAt)}</span>
                          )}
                        </div>
                      </div>
                    </button>
                    <div className="flex shrink-0 items-center gap-1">
                      {running && client && (
                        <button
                          type="button"
                          onClick={() => void handleStopSubagent(sub.id)}
                          className="mio-tactile cursor-pointer rounded-[8px] bg-[var(--mio-danger-soft)] px-2 py-1 text-[11px] font-medium text-[var(--mio-danger)]"
                        >
                          停止
                        </button>
                      )}
                      {client && (
                        <IconButton
                          label="删除子代理"
                          size="sm"
                          danger
                          onClick={() => setDeleteSubTarget(sub)}
                        >
                          <AppIcons.Delete className="h-3.5 w-3.5" />
                        </IconButton>
                      )}
                      <IconButton
                        label="查看对话"
                        size="sm"
                        onClick={() => {
                          setDialog(null);
                          onOpenSubagent?.(sub);
                        }}
                      >
                        <AppIcons.ChevronRight className="h-4 w-4" />
                      </IconButton>
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      </ModalDialog>

      <ModalDialog
        open={dialog === "jobs"}
        onClose={() => setDialog(null)}
        maxWidthClass="max-w-[560px]"
      >
        <div className="flex h-[50px] items-center justify-between border-b border-[var(--mio-border)]/70 px-5">
          <span className="text-[14.5px] font-semibold">后台任务</span>
          <div className="flex items-center gap-1">
            <IconButton label="刷新" size="sm" onClick={() => void refresh()}>
              <AppIcons.Refresh className={`h-3.5 w-3.5 ${loading ? "animate-spin" : ""}`} />
            </IconButton>
            <IconButton label="关闭" size="sm" onClick={() => setDialog(null)}>
              <AppIcons.Close className="h-4 w-4" />
            </IconButton>
          </div>
        </div>
        <div className="mio-scroll-hidden max-h-[420px] space-y-3 overflow-y-auto p-3.5">
          {loadError && (
            <div className="rounded-[10px] border border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-3 py-2 text-[12px] text-[var(--mio-danger)]">
              {loadError}
            </div>
          )}

          {automations.length > 0 && (
            <div className="space-y-1.5">
              <div className="px-1 text-[11.5px] font-medium text-[var(--mio-text-muted)]">
                运行中的自动化 ({automations.length})
              </div>
              {automations.map((run) => (
                <button
                  key={run.runId}
                  type="button"
                  onClick={() => {
                    setDialog(null);
                    onOpenSessionId?.(run.sessionId);
                  }}
                  className="mio-pressable flex w-full cursor-pointer items-center justify-between gap-2 rounded-[12px] border border-[var(--mio-accent)]/30 bg-[var(--mio-accent-soft)]/35 px-3 py-2 text-left text-[12.5px]"
                >
                  <div className="flex min-w-0 items-center gap-2">
                    <AppIcons.Schedule className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />
                    <div className="min-w-0">
                      <div className="truncate font-medium text-[var(--mio-text)]">
                        {run.title || run.runId}
                      </div>
                      <div className="font-mono text-[11px] text-[var(--mio-text-muted)]">
                        启动于 {formatShortTime(run.startedAt)}
                      </div>
                    </div>
                  </div>
                  <AppIcons.ChevronRight className="h-4 w-4 shrink-0 text-[var(--mio-text-muted)]" />
                </button>
              ))}
            </div>
          )}

          {jobs.length === 0 && automations.length === 0 ? (
            <EmptyState className="py-8" />
          ) : (
            <>
              {runningJobsList.length > 0 && (
                <div className="space-y-2">
                  <div className="px-1 text-[11.5px] font-medium text-[var(--mio-text-muted)]">
                    进行中 ({runningJobsList.length})
                  </div>
                  {runningJobsList.map((job) => (
                    <BackgroundJobCard
                      key={job.id}
                      job={job}
                      expanded={expandedJobId === job.id}
                      output={jobOutputs[job.id]}
                      loadingOutput={loadingOutputId === job.id}
                      canCancel={Boolean(client)}
                      onToggleOutput={() => toggleJobOutput(job.id)}
                      onRefreshOutput={() => void fetchJobOutput(job.id)}
                      onCancel={() => void handleCancelJob(job.id)}
                    />
                  ))}
                </div>
              )}

              {finishedJobsList.length > 0 && (
                <div className="space-y-2">
                  <div className="px-1 text-[11.5px] font-medium text-[var(--mio-text-muted)]">
                    已结束 ({finishedJobsList.length})
                  </div>
                  {finishedJobsList.map((job) => (
                    <BackgroundJobCard
                      key={job.id}
                      job={job}
                      expanded={expandedJobId === job.id}
                      output={jobOutputs[job.id]}
                      loadingOutput={loadingOutputId === job.id}
                      canCancel={false}
                      onToggleOutput={() => toggleJobOutput(job.id)}
                      onRefreshOutput={() => void fetchJobOutput(job.id)}
                      onCancel={() => {}}
                    />
                  ))}
                </div>
              )}
            </>
          )}
        </div>
      </ModalDialog>

      <SessionCheckpointsDialog
        open={dialog === "checkpoints"}
        onClose={() => setDialog(null)}
        sessionId={parentSessionId}
        checkpoints={checkpoints}
        loading={loading}
        onRefresh={() => void refresh()}
      />

      <ConfirmDialog
        open={deleteSubTarget !== null}
        title="删除子代理会话？"
        description={
          deleteSubTarget
            ? `确定删除子代理「${deleteSubTarget.title || deleteSubTarget.id}」及其全部记录？此操作不可撤销。`
            : undefined
        }
        confirmLabel="删除"
        danger
        busy={deletingSub}
        onClose={() => setDeleteSubTarget(null)}
        onConfirm={async () => {
          if (!deleteSubTarget || deletingSub) return;
          const run = scope.begin();
          if (!run) return;
          const targetId = deleteSubTarget.id;
          setDeletingSub(true);
          try {
            await deleteSession(run.client, targetId);
            if (!run.isCurrent()) return;
            setDeleteSubTarget(null);
            await refresh();
          } catch (err) {
            run.apply(() =>
              showToast(
                `删除子代理失败：${err instanceof Error ? err.message : String(err)}`,
                "error",
              ),
            );
          } finally {
            run.apply(() => setDeletingSub(false));
          }
        }}
      />
    </>
  );
}
