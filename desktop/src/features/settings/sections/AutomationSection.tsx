import { useEffect, useRef, useState } from "react";
import type { AutomationTask, AutomationTrigger } from "@/api/configTypes";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { ListRow } from "@/designsystem/components/ListRow";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { FIELD_CLS, FieldLabel, GHOST_BTN_CLS, PRIMARY_BTN_CLS, StatusBanner } from "@/designsystem";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";

function formatTrigger(t?: AutomationTrigger): string {
  if (!t) return "手动触发";
  switch (t.type) {
    case "daily":
      return `每日 ${t.time}`;
    case "every":
      return `每 ${t.intervalSeconds}s`;
    case "cron":
      return `Cron: ${t.expression}`;
    case "rounds":
      return `每 ${t.everyNTurns} 轮`;
    default:
      return t.type;
  }
}

interface AutomationSectionProps {
  createSignal: number;
}

/**
 * 设置分区：自动化任务（新建/编辑/复制/切换作用域/查看执行错误/立即触发/启停/删除）。
 */
export function AutomationSection({ createSignal }: AutomationSectionProps) {
  const client = useNodeStore((s) => s.client);
  const activeSessionId = useChatStore((s) => s.activeSessionId);
  const [tasks, setTasks] = useState<AutomationTask[]>([]);
  const [editing, setEditing] = useState<AutomationTask | null>(null);
  const [execError, setExecError] = useState<string | null>(null);
  const [dailyTime, setDailyTime] = useState("09:00");
  const [deleteTarget, setDeleteTarget] = useState<AutomationTask | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

  async function reload() {
    if (!client) return;
    setTasks(await client.listAutomations());
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      const now = Date.now();
      setDailyTime("09:00");
      setExecError(null);
      setEditing({
        id: `auto-${now}`,
        title: "",
        kind: "USER",
        enabled: true,
        triggers: [{ type: "daily", time: "09:00", zone: "Asia/Shanghai" }],
        anchorType: "GLOBAL",
        anchorId: "",
        execution: "CHILD",
        modelId: "",
        presetId: "",
        toolGroups: [],
        recurring: true,
        createdAt: now,
        updatedAt: now,
        runCount: 0,
        prompt: "",
      });
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  if (!client) return <DisconnectedCard />;

  function openEdit(t: AutomationTask) {
    const first = t.triggers[0];
    setDailyTime(first && first.type === "daily" ? first.time : "09:00");
    setEditing({ ...t });
    setExecError(null);
    if (client && t.anchorType === "SESSION" && t.anchorId) {
      void client
        .getAutomationExecutionError(t.anchorId)
        .then((msg) => setExecError(msg))
        .catch(() => {});
    }
  }

  async function handleSave() {
    if (!client || !editing || !editing.title.trim()) return;
    setError(null);
    setNotice(null);
    try {
      const nextTriggers: AutomationTrigger[] =
        editing.triggers.length > 0 && editing.triggers[0].type !== "daily"
          ? editing.triggers
          : [{ type: "daily", time: dailyTime || "09:00", zone: "Asia/Shanghai" }];
      await client.upsertAutomation({
        ...editing,
        title: editing.title.trim(),
        prompt: editing.prompt.trim(),
        triggers: nextTriggers,
        updatedAt: Date.now(),
      });
      setEditing(null);
      await reload();
      setNotice("自动化任务已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  async function handleCopy(t: AutomationTask) {
    if (!client) return;
    setError(null);
    try {
      await client.copyAutomation(t.id, `${t.title}（副本）`);
      await reload();
      setNotice(`已复制任务：${t.title}`);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  async function handleToggleScope(t: AutomationTask) {
    if (!client) return;
    setError(null);
    const nextType = t.anchorType === "GLOBAL" ? "SESSION" : "GLOBAL";
    if (nextType === "SESSION" && !activeSessionId) {
      setError("请先在工作页打开一个会话后再绑定到会话作用域");
      return;
    }
    try {
      const res = await client.setAutomationScope(
        t.id,
        nextType,
        nextType === "SESSION" ? (activeSessionId ?? "") : "",
      );
      await reload();
      setNotice(
        res === "APPLIED"
          ? `作用域已切换为${nextType === "GLOBAL" ? "全局" : "当前会话"}`
          : `作用域切换返回：${res}`,
      );
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />

      <CardGroup title={`定时任务（${tasks.length}）`} padding="list" divided>
        {tasks.length === 0 ? (
          <EmptyState className="py-8" />
        ) : (
          tasks.map((t) => (
            <ListRow
              key={t.id}
              appearance="grouped"
              stopTrailingPropagation
              onClick={() => openEdit(t)}
              title={t.title}
              badge={
                <span className="rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 text-[10.5px] text-[var(--mio-text-muted)]">
                  {t.anchorType === "SESSION" ? "会话绑定" : "全局"}
                </span>
              }
              subtitle={`${formatTrigger(t.triggers[0])} · 已运行 ${t.runCount} 次`}
              trailing={
                <>
                  <button
                    type="button"
                    onClick={() =>
                      void client
                        .runAutomation(t.id, activeSessionId ?? undefined)
                        .then(() => {
                          setNotice(`已触发：${t.title}`);
                          return reload();
                        })
                        .catch((e) => setError(String(e)))
                    }
                    className={GHOST_BTN_CLS}
                  >
                    运行
                  </button>
                  <button
                    type="button"
                    onClick={() => void handleToggleScope(t)}
                    className={GHOST_BTN_CLS}
                  >
                    {t.anchorType === "GLOBAL" ? "绑当前会话" : "转全局"}
                  </button>
                  <IconButton label="复制任务" size="sm" onClick={() => void handleCopy(t)}>
                    <AppIcons.Copy className="h-3.5 w-3.5" />
                  </IconButton>
                  <TactileSwitch
                    checked={t.enabled}
                    onChange={(enabled) =>
                      void client.upsertAutomation({ ...t, enabled }).then(() => reload())
                    }
                    label={t.title}
                  />
                  <IconButton
                    label="删除任务"
                    size="sm"
                    danger
                    onClick={() => setDeleteTarget(t)}
                  >
                    <AppIcons.Delete className="h-3.5 w-3.5" />
                  </IconButton>
                </>
              }
            />
          ))
        )}
      </CardGroup>

      <ModalDialog open={editing !== null} onClose={() => setEditing(null)} maxWidthClass="max-w-[460px]">
        {editing && (
          <>
            <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="text-[15px] font-semibold text-[var(--mio-text)]">
                {tasks.some((x) => x.id === editing.id) ? "编辑自动化任务" : "新建自动化任务"}
              </span>
              <IconButton label="关闭" size="sm" onClick={() => setEditing(null)}>
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>
            <div className="flex flex-col gap-3.5 p-5">
              {execError && (
                <div className="rounded-[10px] border border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-3 py-2 text-[12px] text-[var(--mio-danger)]">
                  最近执行异常：{execError}
                </div>
              )}
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-[1fr_130px]">
                <FieldLabel label="任务标题">
                  <input
                    autoFocus
                    value={editing.title}
                    onChange={(e) => setEditing({ ...editing, title: e.target.value })}
                    className={FIELD_CLS}
                  />
                </FieldLabel>
                <FieldLabel label="每日时刻">
                  <input
                    value={dailyTime}
                    onChange={(e) => setDailyTime(e.target.value)}
                    placeholder="09:00"
                    className={`${FIELD_CLS} font-mono`}
                  />
                </FieldLabel>
              </div>
              <FieldLabel label="触发指令">
                <textarea
                  rows={3}
                  value={editing.prompt}
                  onChange={(e) => setEditing({ ...editing, prompt: e.target.value })}
                  className={`${FIELD_CLS} resize-y`}
                />
              </FieldLabel>
              <div className="flex justify-end gap-2 pt-1">
                <button type="button" onClick={() => setEditing(null)} className={GHOST_BTN_CLS}>
                  取消
                </button>
                <button
                  type="button"
                  disabled={!editing.title.trim()}
                  onClick={() => void handleSave()}
                  className={PRIMARY_BTN_CLS}
                >
                  保存任务
                </button>
              </div>
            </div>
          </>
        )}
      </ModalDialog>

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除自动化任务？"
        description={
          deleteTarget ? `确定删除自动化任务「${deleteTarget.title}」？` : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteTarget(null)}
        onConfirm={async () => {
          if (!client || !deleteTarget) return;
          const target = deleteTarget;
          setDeleteTarget(null);
          await client.deleteAutomation(target.id);
          await reload();
          setNotice(`已删除任务：${target.title}`);
        }}
      />
    </div>
  );
}
