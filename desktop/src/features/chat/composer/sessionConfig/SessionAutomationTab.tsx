import { useEffect, useState } from "react";
import type { AutomationTask, AutomationTrigger } from "@/api/configTypes";
import {
  AppIcons,
  Button,
  CardGroup,
  EmptyState,
  ListRow,
  TactileSwitch,
} from "@/designsystem";
import { useClientScope } from "@/shared";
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
  const scope = useClientScope(client);
  const activeSessionId = useChatStore((s) => s.activeSessionId);
  const [tasks, setTasks] = useState<AutomationTask[]>([]);
  const [loading, setLoading] = useState(true);
  const [runningId, setRunningId] = useState<string | null>(null);

  async function reload() {
    const run = scope.beginChannel("load");
    if (!run) return;
    const all = await run.client.listAutomations();
    run.apply(() => setTasks(all));
  }

  useEffect(() => {
    scope.invalidateChannel("load");
    setTasks([]);
    setRunningId(null);
    const run = scope.beginChannel("load");
    if (!run) {
      setLoading(false);
      return;
    }
    setLoading(true);
    run.client
      .listAutomations()
      .then((all) => {
        run.apply(() => setTasks(all));
      })
      .catch((e) => {
        run.apply(() => onStatus(null, e instanceof Error ? e.message : String(e)));
      })
      .finally(() => {
        run.apply(() => setLoading(false));
      });
  }, [client, scope]);

  async function handleToggle(task: AutomationTask, enabled: boolean) {
    const run = scope.begin();
    if (!run) return;
    try {
      await run.client.upsertAutomation({ ...task, enabled });
      if (!run.isCurrent()) return;
      await reload();
    } catch (e) {
      run.apply(() => onStatus(null, e instanceof Error ? e.message : String(e)));
    }
  }

  async function handleRun(task: AutomationTask) {
    const run = scope.begin();
    if (!run) return;
    setRunningId(task.id);
    onStatus(null, null);
    try {
      const msg = await run.client.runAutomation(task.id, activeSessionId ?? undefined);
      run.apply(() => onStatus(msg || `已触发自动化任务「${task.title}」`));
    } catch (e) {
      run.apply(() => onStatus(null, e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setRunningId(null));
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
    <CardGroup
      title={`本会话关联自动化（${relevant.length}）`}
      variant="inset"
      padding="list"
      divided
    >
      {relevant.length === 0 ? (
        <EmptyState className="py-8" />
      ) : (
        relevant.map((t) => {
          const isSystem = String(t.kind ?? "").toUpperCase() === "SYSTEM";
          return (
            <ListRow
              key={t.id}
              appearance="grouped"
              title={isSystem ? `${t.title}（系统内置）` : t.title}
              subtitle={
                <span className="font-mono">
                  {summarizeTrigger(t.triggers)} ·{" "}
                  {t.execution === "SESSION_WAKE"
                    ? "原会话唤醒"
                    : t.execution === "CHILD"
                      ? "独立子会话"
                      : t.execution === "INJECT"
                        ? "会话内注入"
                        : t.execution}
                </span>
              }
              trailing={
                <>
                  <Button
                    disabled={runningId === t.id}
                    onClick={() => void handleRun(t)}
                    variant="secondary"
                  >
                    {runningId === t.id ? "运行中…" : "立即运行"}
                  </Button>
                  {!isSystem && (
                    <TactileSwitch
                      checked={t.enabled}
                      onChange={(enabled) => void handleToggle(t, enabled)}
                      label={t.title}
                    />
                  )}
                </>
              }
            />
          );
        })
      )}
    </CardGroup>
  );
}
