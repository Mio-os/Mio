import { useEffect, useRef, useState } from "react";
import type { AutomationTask, AutomationTrigger, TavernPreset } from "@/api/configTypes";
import type { ModelInfo } from "@/api/types";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { ListRow } from "@/designsystem/components/ListRow";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { GHOST_BTN_CLS, StatusBanner } from "@/designsystem";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { AutomationEditorModal } from "./AutomationEditorModal";

const WEEK_TEXT: Record<number, string> = {
  1: "周一",
  2: "周二",
  3: "周三",
  4: "周四",
  5: "周五",
  6: "周六",
  7: "周日",
};

export function formatAutomationTrigger(t?: AutomationTrigger): string {
  if (!t) return "手动触发";
  switch (t.type) {
    case "daily":
      return `每日 ${t.time}`;
    case "weekly":
      return `每${(t.weekdays ?? []).map((d) => WEEK_TEXT[d] ?? `周${d}`).join("/")} ${t.time}`;
    case "every":
      return t.intervalSeconds >= 3600 && t.intervalSeconds % 3600 === 0
        ? `每 ${t.intervalSeconds / 3600} 小时`
        : t.intervalSeconds >= 60 && t.intervalSeconds % 60 === 0
          ? `每 ${t.intervalSeconds / 60} 分钟`
          : `每 ${t.intervalSeconds} 秒`;
    case "cron":
      return `Cron: ${t.expression}`;
    case "rounds":
      return `每 ${t.everyNTurns} 轮对话`;
    case "at":
      return `定时 ${new Date(t.instant).toLocaleString()}`;
    case "after":
      return `延迟 ${t.delaySeconds} 秒`;
  }
}

interface AutomationSectionProps {
  createSignal: number;
}

/**
 * 设置分区：自动化任务（全 7 类触发器 / 执行方式 / 绑定 / 复制 / 作用域切换 / 立即触发 / 确认删除）。
 */
export function AutomationSection({ createSignal }: AutomationSectionProps) {
  const client = useNodeStore((s) => s.client);
  const activeSessionId = useChatStore((s) => s.activeSessionId);
  const sessions = useChatStore((s) => s.sessions);
  const [tasks, setTasks] = useState<AutomationTask[]>([]);
  const [models, setModels] = useState<ModelInfo[]>([]);
  const [presets, setPresets] = useState<TavernPreset[]>([]);
  const [editing, setEditing] = useState<{ task: AutomationTask; isNew: boolean } | null>(null);
  const [execError, setExecError] = useState<string | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<AutomationTask | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

  async function reload() {
    if (!client) return;
    const [tList, mList, pList] = await Promise.all([
      client.listAutomations(),
      client.listModels().catch(() => [] as ModelInfo[]),
      client.listPresets().catch(() => [] as TavernPreset[]),
    ]);
    setTasks(tList);
    setModels(mList);
    setPresets(pList);
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      const now = Date.now();
      setExecError(null);
      setEditing({
        isNew: true,
        task: {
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
        },
      });
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  if (!client) return <DisconnectedCard />;

  function openEdit(t: AutomationTask) {
    setEditing({ isNew: false, task: { ...t } });
    setExecError(null);
    if (client && t.anchorType === "SESSION" && t.anchorId) {
      void client
        .getAutomationExecutionError(t.anchorId)
        .then((msg) => setExecError(msg))
        .catch(() => {});
    }
  }

  async function handleSave(next: AutomationTask) {
    if (!client) return;
    setError(null);
    setNotice(null);
    try {
      await client.upsertAutomation(next);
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
              subtitle={`${formatAutomationTrigger(t.triggers[0])} · 已运行 ${t.runCount} 次`}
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

      <AutomationEditorModal
        task={editing?.task ?? null}
        isNew={editing?.isNew ?? false}
        execError={execError}
        models={models}
        presets={presets}
        sessions={sessions}
        onClose={() => setEditing(null)}
        onSave={handleSave}
      />

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除自动化任务？"
        description={deleteTarget ? `确定删除自动化任务「${deleteTarget.title}」？` : undefined}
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
