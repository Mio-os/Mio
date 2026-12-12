import { useEffect, useState } from "react";
import type { AutomationTask, AutomationTrigger } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { GHOST_BTN_CLS } from "@/features/settings/sections/SocketGuard";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";

interface SessionAutomationTabProps {
  onStatus: (notice: string | null, error?: string | null) => void;
}

function summarizeTrigger(triggers: AutomationTrigger[]): string {
  const first = triggers[0];
  if (!first) return "手动触发";
  switch (first.type) {
    case "cron":
      return `Cron · ${first.expression}`;
    case "daily":
      return `每日 · ${first.time}`;
    case "weekly":
      return `每周 · ${first.time}`;
    case "every":
      return `每 ${first.intervalSeconds} 秒`;
    case "rounds":
      return `每 ${first.everyNTurns} 轮`;
    case "after":
      return `${first.delaySeconds} 秒后`;
    case "at":
      return "定时触发";
    default:
      return "计划任务";
  }
}

/**
 * 会话配置盒 → 本会话自动化面板：
 * 查看并启停当前会话可用自动化任务，支持在当前会话直接触发一次运行。
 */
export function SessionAutomationTab({ onStatus }: SessionAutomationTabProps) {
  const client = useNodeStore((s) => s.client);
  const activeSessionId = useChatStore((s) => s.activeSessionId);
  const [tasks, setTasks] = useState<AutomationTask[]>([]);
  const [loading, setLoading] = useState(true);
  const [runningId, setRunningId] = useState<string | null>(null);

  async function reload() {
    if (!client) return;
    const all = await client.listAutomations();
    setTasks(all);
  }

  useEffect(() => {
    if (!client) return;
    setLoading(true);
    reload()
      .catch((e) => onStatus(null, e instanceof Error ? e.message : String(e)))
      .finally(() => setLoading(false));
  }, [client]);

  async function handleRun(task: AutomationTask) {
    if (!client) return;
    setRunningId(task.id);
    onStatus(null, null);
    try {
      const msg = await client.runAutomation(task.id, activeSessionId ?? undefined);
      onStatus(msg || `已触发自动化任务「${task.title}」`);
    } catch (e) {
      onStatus(null, e instanceof Error ? e.message : String(e));
    } finally {
      setRunningId(null);
    }
  }

  if (loading) {
    return (
      <div className="flex items-center justify-center py-10 text-[12.5px] text-[var(--mio-text-muted)]">
        <AppIcons.Loading className="mr-2 h-4 w-4 animate-spin" />
        正在加载自动化任务…
      </div>
    );
  }

  const relevant = activeSessionId
    ? tasks.filter(
        (t) =>
          t.anchorType === "GLOBAL" ||
          !t.anchorId ||
          (t.anchorType === "SESSION" && t.anchorId === activeSessionId),
      )
    : tasks;

  return (
    <EntityCard className="flex flex-col gap-2.5">
      <div className="text-[12.5px] font-semibold text-[var(--mio-accent)]">
        本会话关联自动化（{relevant.length}）
      </div>
      {relevant.length === 0 ? (
        <EmptyState className="py-8" />
      ) : (
        <div className="flex flex-col gap-2">
          {relevant.map((t) => (
            <div
              key={t.id}
              className="flex items-center justify-between gap-3 rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 px-3 py-2.5"
            >
              <div className="min-w-0">
                <div className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                  {t.title}
                </div>
                <div className="truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
                  {summarizeTrigger(t.triggers)} · {t.execution}
                </div>
              </div>
              <div className="flex shrink-0 items-center gap-2">
                <button
                  type="button"
                  disabled={runningId === t.id}
                  onClick={() => void handleRun(t)}
                  className={GHOST_BTN_CLS}
                >
                  {runningId === t.id ? "运行中…" : "立即运行"}
                </button>
                <TactileSwitch
                  checked={t.enabled}
                  onChange={(enabled) =>
                    client && void client.upsertAutomation({ ...t, enabled }).then(() => reload())
                  }
                  label={t.title}
                />
              </div>
            </div>
          ))}
        </div>
      )}
    </EntityCard>
  );
}
