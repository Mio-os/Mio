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
import { DisconnectedCard, useClientScope } from "@/shared";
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
  const scope = useClientScope(client);

  async function reload(preferId?: string | null) {
    const run = scope.beginChannel("load");
    if (!run) return;
    const [tRes, mRes, pRes] = await Promise.allSettled([
      run.client.listAutomations(),
      run.client.listModels(),
      run.client.listPresets(),
    ]);
    if (!run.isCurrent()) return;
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
    else setError(null);
  }

  useEffect(() => {
    scope.invalidateChannel("load");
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
    const run = scope.begin();
    if (!run) return;
    reload(null).catch((e) => {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    });
  }, [client]);

  useEffect(() => {
    if (scopeRev === 0) return;
    const run = scope.begin();
    if (!run) return;
    reload().catch((e) => {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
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
    if (!client || creatingTask || !selected || selected.anchorType !== "SESSION" || !selected.anchorId) {
      setExecError(null);
      return;
    }
    const run = scope.beginChannel("execError");
    if (!run) return;
    void run.client
      .getAutomationExecutionError(selected.anchorId)
      .then((msg) => {
        run.apply(() => setExecError(msg));
      })
      .catch((e) => {
        run.apply(() => {
          setExecError(null);
          setError(`加载最近执行异常失败：${e instanceof Error ? e.message : String(e)}`);
        });
      });
    return () => {
      scope.invalidateChannel("execError");
    };
  }, [client, creatingTask, selected?.id, selected?.anchorType, selected?.anchorId]);

  if (!client) return <DisconnectedCard />;

  async function handleSave(next: AutomationTask) {
    const run = scope.begin();
    if (!run) return;
    setError(null);
    setNotice(null);
    try {
      await run.client.upsertAutomation(next);
      if (!run.isCurrent()) return;
      setCreatingTask(null);
      await reload(next.id);
      run.apply(() => setNotice("自动化任务已保存"));
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    }
  }

  async function handleCopy(t: AutomationTask) {
    if (actionBusy) return;
    const run = scope.begin();
    if (!run) return;
    setActionBusy(true);
    setError(null);
    try {
      await run.client.copyAutomation(t.id, `${t.title}（副本）`);
      if (!run.isCurrent()) return;
      await reload();
      run.apply(() => setNotice(`已复制任务：${t.title}`));
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setActionBusy(false));
    }
  }

  async function handleRun(t: AutomationTask) {
    if (actionBusy) return;
    const run = scope.begin();
    if (!run) return;
    setActionBusy(true);
    setError(null);
    try {
      await run.client.runAutomation(t.id, activeSessionId ?? undefined);
      if (!run.isCurrent()) return;
      setNotice(`已触发：${t.title}`);
      await reload(t.id);
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setActionBusy(false));
    }
  }

  async function handleToggleEnabled(t: AutomationTask, enabled: boolean) {
    if (actionBusy) return;
    const run = scope.begin();
    if (!run) return;
    setActionBusy(true);
    setError(null);
    try {
      await run.client.upsertAutomation({ ...t, enabled });
      if (!run.isCurrent()) return;
      await reload(t.id);
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setActionBusy(false));
    }
  }

  async function handleToggleScope(t: AutomationTask) {
    if (actionBusy) return;
    const run = scope.begin();
    if (!run) return;
    setError(null);
    setNotice(null);
    const nextType = t.anchorType === "GLOBAL" ? "SESSION" : "GLOBAL";
    if (nextType === "SESSION" && !activeSessionId) {
      setError("请先在工作页打开一个会话后再绑定到会话作用域");
      return;
    }
    setActionBusy(true);
    try {
      const res = await run.client.setAutomationScope(
        t.id,
        nextType,
        nextType === "SESSION" ? (activeSessionId ?? "") : "",
      );
      if (!run.isCurrent()) return;
      await reload(t.id);
      run.apply(() => {
        if (res === "APPLIED") {
          setNotice(`作用域已切换为${nextType === "GLOBAL" ? "全局" : "当前会话"}`);
        } else if (res === "MISSING_SESSION") {
          setError("作用域切换失败：当前会话不存在或尚未保存");
        } else if (res === "MISSING_TASK") {
          setError("作用域切换失败：目标定时任务已不存在");
        } else {
          setError(`作用域切换失败（${res}）`);
        }
      });
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setActionBusy(false));
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner
        error={error}
        notice={notice}
        onDismiss={() => {
          setError(null);
          setNotice(null);
        }}
      />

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
                setError(null);
                setNotice(null);
                setCreatingTask(null);
                setSelectedId(t.id);
              }}
              title={t.title || t.id}
              badge={
                <span className="shrink-0 rounded-mio-pill bg-[var(--mio-surface-container)] px-1.5 py-0.5 text-mio-2xs text-[var(--mio-text-muted)]">
                  {t.anchorType === "SESSION" ? "会话" : "全局"}
                </span>
              }
              subtitle={`${formatAutomationTrigger(t.triggers[0])} · ${t.runCount} 次`}
              trailing={
                <span
                  className={`h-2 w-2 shrink-0 rounded-mio-pill ${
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
          if (!deleteTarget) return;
          const run = scope.begin();
          if (!run) return;
          const target = deleteTarget;
          const nextSelectedId = selectedId === target.id ? null : selectedId;
          try {
            await run.client.deleteAutomation(target.id);
          } catch (e) {
            if (!run.isCurrent()) return;
            throw e;
          }
          if (!run.isCurrent()) return;
          setDeleteTarget(null);
          setError(null);
          setNotice(`已删除任务：${target.title}`);
          await reload(nextSelectedId).catch((e) => {
            run.apply(() => setError(e instanceof Error ? e.message : String(e)));
          });
        }}
      />
    </div>
  );
}
