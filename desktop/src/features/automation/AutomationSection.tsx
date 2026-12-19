import { useEffect, useRef, useState } from "react";
import type { AutomationTask, AutomationTrigger, TavernPreset } from "@/api/configTypes";
import type { ModelInfo } from "@/api/types";
import {
  AppIcons,
  Button,
  CardGroup,
  ConfirmDialog,
  DetailPanelHeader,
  IconButton,
  ListRow,
  MasterDetailLayout,
  StatusBanner,
  TactileSwitch,
} from "@/designsystem";
import { DisconnectedCard } from "@/shared";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";
import { AutomationEditorPanel } from "./AutomationEditorPanel";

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

function makeDraftTask(): AutomationTask {
  const now = Date.now();
  return {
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
    consecutiveMisses: 0,
    action: "PROMPT",
    position: "AFTER_REPLY",
    returnResult: false,
    presetBindingRequired: false,
    bindingOverrides: { fields: {} },
    scopeAvailable: true,
    prompt: "",
  };
}

interface AutomationSectionProps {
  createSignal: number;
}

/**
 * 设置模块：自动化任务（主从双栏直出，零编辑弹窗；左侧任务列表，右侧全参数配置与立即触发）。
 */
export function AutomationSection({ createSignal }: AutomationSectionProps) {
  const client = useNodeStore((s) => s.client);
  const scopeRev = useScopeRevision("automations", "active_automations");
  const activeSessionId = useChatStore((s) => s.activeSessionId);
  const sessions = useChatStore((s) => s.sessions);
  const [tasks, setTasks] = useState<AutomationTask[]>([]);
  const [models, setModels] = useState<ModelInfo[]>([]);
  const [presets, setPresets] = useState<TavernPreset[]>([]);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [creatingTask, setCreatingTask] = useState<AutomationTask | null>(null);
  const [execError, setExecError] = useState<string | null>(null);
  const [actionBusy, setActionBusy] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<AutomationTask | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);
  const clientRef = useRef(client);
  clientRef.current = client;
  const loadSeqRef = useRef(0);

  async function reload(preferId?: string | null) {
    if (!client) return;
    const reqClient = client;
    const seq = ++loadSeqRef.current;
    const [tRes, mRes, pRes] = await Promise.allSettled([
      reqClient.listAutomations(),
      reqClient.listModels(),
      reqClient.listPresets(),
    ]);
    if (seq !== loadSeqRef.current || clientRef.current !== reqClient) return;
    if (tRes.status === "rejected") {
      throw tRes.reason;
    }
    const tList = tRes.value;
    const errs: string[] = [];
    if (mRes.status === "fulfilled") setModels(mRes.value);
    else {
      errs.push(
        `加载模型列表失败：${mRes.reason instanceof Error ? mRes.reason.message : String(mRes.reason)}`,
      );
    }
    if (pRes.status === "fulfilled") setPresets(pRes.value);
    else {
      errs.push(
        `加载预设列表失败：${pRes.reason instanceof Error ? pRes.reason.message : String(pRes.reason)}`,
      );
    }
    setTasks(tList);
    setSelectedId((prev) => {
      const target = preferId !== undefined ? preferId : prev;
      if (target && tList.some((t) => t.id === target)) return target;
      return tList[0]?.id ?? null;
    });
    if (errs.length > 0) setError(errs.join("；"));
  }

  useEffect(() => {
    loadSeqRef.current += 1;
    setTasks([]);
    setModels([]);
    setPresets([]);
    setSelectedId(null);
    setCreatingTask(null);
    setExecError(null);
    setActionBusy(false);
    setDeleteTarget(null);
    setNotice(null);
    setError(null);
    if (!client) return;
    const reqClient = client;
    reload(null).catch((e) => {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    });
  }, [client]);

  useEffect(() => {
    if (!client || scopeRev === 0) return;
    const reqClient = client;
    reload().catch((e) => {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    });
  }, [scopeRev]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      setExecError(null);
      setError(null);
      setNotice(null);
      setCreatingTask(makeDraftTask());
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  const selected = tasks.find((t) => t.id === selectedId) ?? null;

  useEffect(() => {
    if (!client || creatingTask || !selected) {
      setExecError(null);
      return;
    }
    if (selected.anchorType === "SESSION" && selected.anchorId) {
      let cancelled = false;
      const reqClient = client;
      void reqClient
        .getAutomationExecutionError(selected.anchorId)
        .then((msg) => {
          if (!cancelled && clientRef.current === reqClient) setExecError(msg);
        })
        .catch((e) => {
          if (!cancelled && clientRef.current === reqClient) {
            setExecError(null);
            setError(`加载最近执行异常失败：${e instanceof Error ? e.message : String(e)}`);
          }
        });
      return () => {
        cancelled = true;
      };
    }
    setExecError(null);
    return undefined;
  }, [client, creatingTask, selected?.id, selected?.anchorType, selected?.anchorId]);

  if (!client) return <DisconnectedCard />;

  async function handleSave(next: AutomationTask) {
    if (!client) return;
    const reqClient = client;
    setError(null);
    setNotice(null);
    try {
      await reqClient.upsertAutomation(next);
      if (clientRef.current !== reqClient) return;
      setCreatingTask(null);
      await reload(next.id);
      if (clientRef.current === reqClient) setNotice("自动化任务已保存");
    } catch (e) {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    }
  }

  async function handleCopy(t: AutomationTask) {
    if (!client || actionBusy) return;
    const reqClient = client;
    setActionBusy(true);
    setError(null);
    try {
      await reqClient.copyAutomation(t.id, `${t.title}（副本）`);
      if (clientRef.current !== reqClient) return;
      await reload();
      if (clientRef.current === reqClient) setNotice(`已复制任务：${t.title}`);
    } catch (e) {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    } finally {
      if (clientRef.current === reqClient) setActionBusy(false);
    }
  }

  async function handleRun(t: AutomationTask) {
    if (!client || actionBusy) return;
    const reqClient = client;
    setActionBusy(true);
    setError(null);
    try {
      await reqClient.runAutomation(t.id, activeSessionId ?? undefined);
      if (clientRef.current !== reqClient) return;
      setNotice(`已触发：${t.title}`);
      await reload(t.id);
    } catch (e) {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    } finally {
      if (clientRef.current === reqClient) setActionBusy(false);
    }
  }

  async function handleToggleEnabled(t: AutomationTask, enabled: boolean) {
    if (!client || actionBusy) return;
    const reqClient = client;
    setActionBusy(true);
    setError(null);
    try {
      await reqClient.upsertAutomation({ ...t, enabled });
      if (clientRef.current !== reqClient) return;
      await reload(t.id);
    } catch (e) {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    } finally {
      if (clientRef.current === reqClient) setActionBusy(false);
    }
  }

  async function handleToggleScope(t: AutomationTask) {
    if (!client || actionBusy) return;
    setError(null);
    const nextType = t.anchorType === "GLOBAL" ? "SESSION" : "GLOBAL";
    if (nextType === "SESSION" && !activeSessionId) {
      setError("请先在工作页打开一个会话后再绑定到会话作用域");
      return;
    }
    const reqClient = client;
    setActionBusy(true);
    try {
      const res = await reqClient.setAutomationScope(
        t.id,
        nextType,
        nextType === "SESSION" ? (activeSessionId ?? "") : "",
      );
      if (clientRef.current !== reqClient) return;
      await reload(t.id);
      if (clientRef.current === reqClient) {
        setNotice(
          res === "APPLIED"
            ? `作用域已切换为${nextType === "GLOBAL" ? "全局" : "当前会话"}`
            : `作用域切换返回：${res}`,
        );
      }
    } catch (e) {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    } finally {
      if (clientRef.current === reqClient) setActionBusy(false);
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />

      <MasterDetailLayout
        leftWidth={260}
        listTitle={`定时任务（${tasks.length}）`}
        emptyIcon="Schedule"
        listEmpty={tasks.length === 0}
        listContent={tasks.map((t) => {
          const active = !creatingTask && t.id === selected?.id;
          return (
            <ListRow
              key={t.id}
              appearance="grouped"
              active={active}
              dimmed={!t.enabled}
              onClick={() => {
                setCreatingTask(null);
                setSelectedId(t.id);
              }}
              title={t.title || t.id}
              badge={
                <span className="shrink-0 rounded-full bg-[var(--mio-surface-container)] px-1.5 py-0.5 text-[10px] text-[var(--mio-text-muted)]">
                  {t.anchorType === "SESSION" ? "会话" : "全局"}
                </span>
              }
              subtitle={`${formatAutomationTrigger(t.triggers[0])} · ${t.runCount} 次`}
              trailing={
                <span
                  className={`h-2 w-2 shrink-0 rounded-full ${
                    t.enabled ? "bg-[var(--mio-success)]" : "bg-[var(--mio-border)]"
                  }`}
                />
              }
            />
          );
        })}
        detailContent={
          creatingTask ? (
            <CardGroup>
              <DetailPanelHeader title="新建自动化任务" subtitle="支持全部 7 类触发器与会话作用域绑定" />
              <div className="mt-4">
                <AutomationEditorPanel
                  task={creatingTask}
                  isNew
                  execError={null}
                  models={models}
                  presets={presets}
                  sessions={sessions}
                  onCancel={() => {
                    setError(null);
                    setCreatingTask(null);
                  }}
                  onValidationError={(msg) => {
                    setError(msg);
                    if (msg) setNotice(null);
                  }}
                  onSave={handleSave}
                />
              </div>
            </CardGroup>
          ) : selected ? (
            (() => {
              const isSystem = String(selected.kind ?? "").toUpperCase() === "SYSTEM";
              return (
                <CardGroup>
                  <DetailPanelHeader
                    title={selected.title || selected.id}
                    subtitle={`${isSystem ? "系统内置（只读） · " : ""}${formatAutomationTrigger(selected.triggers[0])} · 已运行 ${selected.runCount} 次`}
                    actions={
                      <div className="flex flex-wrap items-center gap-1.5">
                        <Button
                          disabled={actionBusy}
                          onClick={() => void handleRun(selected)}
                          variant="secondary"
                        >
                          运行
                        </Button>
                        {!isSystem && (
                          <>
                            <Button
                              disabled={actionBusy}
                              onClick={() => void handleToggleScope(selected)}
                              variant="secondary"
                            >
                              {selected.anchorType === "GLOBAL" ? "绑当前会话" : "转全局"}
                            </Button>
                            <IconButton
                              label="复制任务"
                              size="sm"
                              disabled={actionBusy}
                              onClick={() => void handleCopy(selected)}
                            >
                              <AppIcons.Copy className="h-3.5 w-3.5" />
                            </IconButton>
                            <TactileSwitch
                              checked={selected.enabled}
                              disabled={actionBusy}
                              onChange={(enabled) => void handleToggleEnabled(selected, enabled)}
                              label={selected.title}
                            />
                            <IconButton
                              label="删除任务"
                              size="sm"
                              danger
                              onClick={() => setDeleteTarget(selected)}
                            >
                              <AppIcons.Delete className="h-3.5 w-3.5" />
                            </IconButton>
                          </>
                        )}
                      </div>
                    }
                  />
                  <div className="mt-4">
                    <AutomationEditorPanel
                      task={selected}
                      isNew={false}
                      readOnly={isSystem}
                      execError={execError}
                      models={models}
                      presets={presets}
                      sessions={sessions}
                      onValidationError={(msg) => {
                        setError(msg);
                        if (msg) setNotice(null);
                      }}
                      onSave={handleSave}
                    />
                  </div>
                </CardGroup>
              );
            })()
          ) : null
        }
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
          const reqClient = client;
          const target = deleteTarget;
          const nextSelectedId = selectedId === target.id ? null : selectedId;
          try {
            await reqClient.deleteAutomation(target.id);
          } catch (e) {
            if (clientRef.current !== reqClient) return;
            throw e;
          }
          if (clientRef.current !== reqClient) return;
          setDeleteTarget(null);
          setError(null);
          setNotice(`已删除任务：${target.title}`);
          await reload(nextSelectedId).catch((e) => {
            if (clientRef.current === reqClient) {
              setError(e instanceof Error ? e.message : String(e));
            }
          });
        }}
      />
    </div>
  );
}
