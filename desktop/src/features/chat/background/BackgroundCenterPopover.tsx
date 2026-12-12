import { useEffect, useState } from "react";
import { hasNodeCapability } from "@/api/capabilities";
import type { BackgroundJobSnapshot } from "@/api/configTypes";
import type { ChatSession } from "@/api/types";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { Popover } from "@/designsystem/components/Popover";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";

interface BackgroundCenterPopoverProps {
  open: boolean;
  onClose: () => void;
  sessionId: string | null;
  onOpenSubagent?: (subSessionId: string) => void;
  onActiveCountChange?: (count: number) => void;
}

type DetailDialog = null | "subagents" | "jobs";

/**
 * 右上角第二个图标：后台中心（1:1 还原安卓 `BackgroundCenterButton.kt`：子代理 + 后台任务 + 共享浏览器）。
 */
export function BackgroundCenterPopover({
  open,
  onClose,
  sessionId,
  onOpenSubagent,
  onActiveCountChange,
}: BackgroundCenterPopoverProps) {
  const client = useNodeStore((s) => s.client);
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const hasBrowser = hasNodeCapability(serverInfo, "browser");
  const [subagents, setSubagents] = useState<ChatSession[]>([]);
  const [jobs, setJobs] = useState<BackgroundJobSnapshot[]>([]);
  const [dialog, setDialog] = useState<DetailDialog>(null);

  async function refresh() {
    if (!client) {
      setSubagents([]);
      setJobs([]);
      onActiveCountChange?.(0);
      return;
    }
    const [subs, jobList] = await Promise.all([
      sessionId ? client.listSubagentSessions(sessionId) : Promise.resolve([]),
      client.listBackgroundJobs(),
    ]);
    const scopedJobs = sessionId
      ? jobList.filter((j) => !j.sessionId || j.sessionId === sessionId)
      : jobList;
    setSubagents(subs);
    setJobs(scopedJobs);
    const runningJobs = scopedJobs.filter((j) => j.state === "running").length;
    onActiveCountChange?.(runningJobs);
  }

  useEffect(() => {
    if (!open && dialog === null) return;
    refresh().catch(() => {});
  }, [open, dialog, sessionId, client]);

  const runningJobs = jobs.filter((j) => j.state === "running").length;

  return (
    <>
      <Popover open={open} onClose={onClose} align="right" side="bottom" widthClass="w-[240px]">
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
              {subagents.length > 0 ? `${subagents.length} 个` : "暂无"}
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
              {runningJobs > 0
                ? `运行中 ${runningJobs}/${jobs.length}`
                : jobs.length > 0
                  ? `${jobs.length} 项`
                  : "暂无"}
            </span>
          </button>

          {hasBrowser && (
            <>
              <div className="my-1 h-px bg-[var(--mio-border)]/70" />

              <div className="flex items-center justify-between gap-2 rounded-[11px] px-3 py-2 text-[13px] text-[var(--mio-text-muted)]">
                <span className="flex items-center gap-2.5">
                  <AppIcons.OpenExternal className="h-[18px] w-[18px]" />
                  <span>共享浏览器</span>
                </span>
                <span className="text-[12px]">空闲</span>
              </div>
            </>
          )}
        </div>
      </Popover>

      <ModalDialog
        open={dialog === "subagents"}
        onClose={() => setDialog(null)}
        maxWidthClass="max-w-[460px]"
      >
        <div className="flex h-[50px] items-center justify-between border-b border-[var(--mio-border)]/70 px-5">
          <span className="text-[14.5px] font-semibold">子代理会话</span>
          <button
            type="button"
            onClick={() => setDialog(null)}
            className="cursor-pointer text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
          >
            <AppIcons.Close className="h-4 w-4" />
          </button>
        </div>
        <div className="mio-scroll-hidden max-h-[360px] overflow-y-auto p-3">
          {subagents.length === 0 ? (
            <EmptyState className="py-8" />
          ) : (
            <div className="flex flex-col gap-1.5">
              {subagents.map((sub) => (
                <button
                  key={sub.id}
                  type="button"
                  onClick={() => {
                    setDialog(null);
                    onOpenSubagent?.(sub.id);
                  }}
                  className="flex cursor-pointer items-center justify-between rounded-[12px] border border-[var(--mio-border)]/70 px-3 py-2.5 text-left"
                >
                  <span className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                    {sub.title || sub.id}
                  </span>
                  <AppIcons.ChevronRight className="h-4 w-4 shrink-0 text-[var(--mio-text-muted)]" />
                </button>
              ))}
            </div>
          )}
        </div>
      </ModalDialog>

      <ModalDialog
        open={dialog === "jobs"}
        onClose={() => setDialog(null)}
        maxWidthClass="max-w-[500px]"
      >
        <div className="flex h-[50px] items-center justify-between border-b border-[var(--mio-border)]/70 px-5">
          <span className="text-[14.5px] font-semibold">后台任务</span>
          <button
            type="button"
            onClick={() => setDialog(null)}
            className="cursor-pointer text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
          >
            <AppIcons.Close className="h-4 w-4" />
          </button>
        </div>
        <div className="mio-scroll-hidden max-h-[360px] overflow-y-auto p-3">
          {jobs.length === 0 ? (
            <EmptyState className="py-8" />
          ) : (
            <div className="flex flex-col gap-2">
              {jobs.map((job) => (
                <div
                  key={job.id}
                  className="flex items-center justify-between gap-2 rounded-[12px] border border-[var(--mio-border)]/70 px-3 py-2.5 text-[12.5px]"
                >
                  <div className="min-w-0">
                    <div className="truncate font-medium text-[var(--mio-text)]">
                      {job.title || job.command || job.id}
                    </div>
                    <div className="text-[11px] text-[var(--mio-text-muted)]">{job.state}</div>
                  </div>
                  {job.state === "running" && client && (
                    <button
                      type="button"
                      onClick={() => void client.cancelBackgroundJob(job.id).then(() => refresh())}
                      className="cursor-pointer rounded-[8px] bg-[var(--mio-danger-soft)] px-2.5 py-1 text-[11.5px] font-medium text-[var(--mio-danger)]"
                    >
                      取消
                    </button>
                  )}
                </div>
              ))}
            </div>
          )}
        </div>
      </ModalDialog>
    </>
  );
}
