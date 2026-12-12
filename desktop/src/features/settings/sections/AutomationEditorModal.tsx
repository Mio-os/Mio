import { useEffect, useState } from "react";
import type { AutomationTask, AutomationTrigger, TavernPreset } from "@/api/configTypes";
import type { ChatSession, ModelInfo } from "@/api/types";
import { FIELD_CLS, FieldLabel, GHOST_BTN_CLS, PRIMARY_BTN_CLS } from "@/designsystem";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { CANONICAL_LOCAL_TOOL_GROUP_IDS, getLocalToolGroupMeta } from "@/shared/tools/localToolMeta";

type TriggerKind = AutomationTrigger["type"];

const TRIGGER_LABELS: { value: TriggerKind; label: string }[] = [
  { value: "daily", label: "每日定时" },
  { value: "weekly", label: "每周定时" },
  { value: "every", label: "固定间隔" },
  { value: "cron", label: "Cron 表达式" },
  { value: "rounds", label: "对话轮次" },
  { value: "at", label: "指定时刻（单次）" },
  { value: "after", label: "延迟执行（单次）" },
];

const WEEKDAYS = [
  { day: 1, label: "一" },
  { day: 2, label: "二" },
  { day: 3, label: "三" },
  { day: 4, label: "四" },
  { day: 5, label: "五" },
  { day: 6, label: "六" },
  { day: 7, label: "日" },
];

const EXECUTION_OPTIONS: { value: AutomationTask["execution"]; label: string }[] = [
  { value: "CHILD", label: "独立子会话运行" },
  { value: "SESSION_WAKE", label: "唤醒目标会话" },
  { value: "INJECT", label: "向目标会话注入提示" },
];

function localZone(): string {
  try {
    return Intl.DateTimeFormat().resolvedOptions().timeZone || "Asia/Shanghai";
  } catch {
    return "Asia/Shanghai";
  }
}

function toDatetimeLocal(ms: number): string {
  const d = new Date(ms);
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

export function buildTriggerFromForm(state: TriggerFormState): AutomationTrigger {
  const zone = state.zone.trim() || localZone();
  switch (state.kind) {
    case "daily":
      return { type: "daily", time: state.time || "09:00", zone };
    case "weekly":
      return {
        type: "weekly",
        time: state.time || "09:00",
        zone,
        weekdays: state.weekdays.length > 0 ? [...state.weekdays].sort((a, b) => a - b) : [1],
      };
    case "every":
      return { type: "every", intervalSeconds: Math.max(60, Math.round(state.intervalSeconds || 3600)) };
    case "cron":
      return { type: "cron", expression: state.cronExpr.trim() || "0 9 * * *", zone };
    case "rounds":
      return { type: "rounds", everyNTurns: Math.max(1, Math.round(state.everyNTurns || 5)) };
    case "at": {
      const ts = state.atDatetime ? Date.parse(state.atDatetime) : Date.now() + 3600_000;
      return { type: "at", instant: Number.isFinite(ts) ? ts : Date.now() + 3600_000 };
    }
    case "after":
      return { type: "after", delaySeconds: Math.max(10, Math.round(state.delaySeconds || 300)) };
  }
}

export interface TriggerFormState {
  kind: TriggerKind;
  time: string;
  zone: string;
  weekdays: number[];
  intervalSeconds: number;
  cronExpr: string;
  everyNTurns: number;
  atDatetime: string;
  delaySeconds: number;
}

function initTriggerForm(t?: AutomationTrigger): TriggerFormState {
  const base: TriggerFormState = {
    kind: t?.type ?? "daily",
    time: "09:00",
    zone: localZone(),
    weekdays: [1, 2, 3, 4, 5],
    intervalSeconds: 3600,
    cronExpr: "0 9 * * *",
    everyNTurns: 5,
    atDatetime: toDatetimeLocal(Date.now() + 3600_000),
    delaySeconds: 300,
  };
  if (!t) return base;
  switch (t.type) {
    case "daily":
      return { ...base, kind: "daily", time: t.time || "09:00", zone: t.zone || base.zone };
    case "weekly":
      return {
        ...base,
        kind: "weekly",
        time: t.time || "09:00",
        zone: t.zone || base.zone,
        weekdays: t.weekdays?.length ? [...t.weekdays] : [1],
      };
    case "every":
      return { ...base, kind: "every", intervalSeconds: t.intervalSeconds || 3600 };
    case "cron":
      return { ...base, kind: "cron", cronExpr: t.expression || "0 9 * * *", zone: t.zone || base.zone };
    case "rounds":
      return { ...base, kind: "rounds", everyNTurns: t.everyNTurns || 5 };
    case "at":
      return { ...base, kind: "at", atDatetime: toDatetimeLocal(t.instant || Date.now() + 3600_000) };
    case "after":
      return { ...base, kind: "after", delaySeconds: t.delaySeconds || 300 };
  }
}

interface AutomationEditorModalProps {
  task: AutomationTask | null;
  isNew: boolean;
  execError: string | null;
  models: ModelInfo[];
  presets: TavernPreset[];
  sessions: ChatSession[];
  onClose: () => void;
  onSave: (next: AutomationTask) => Promise<void>;
}

/**
 * 自动化任务完整新建 / 编辑弹窗（对齐安卓全 7 类触发器、执行方式、模型/预设/工具组与目标会话绑定）。
 */
export function AutomationEditorModal({
  task,
  isNew,
  execError,
  models,
  presets,
  sessions,
  onClose,
  onSave,
}: AutomationEditorModalProps) {
  const [draft, setDraft] = useState<AutomationTask | null>(null);
  const [trig, setTrig] = useState<TriggerFormState>(() => initTriggerForm());
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    if (!task) {
      setDraft(null);
      return;
    }
    setDraft({ ...task, toolGroups: [...(task.toolGroups ?? [])] });
    setTrig(initTriggerForm(task.triggers[0]));
  }, [task]);

  const chatModels = models.filter((m) => m.type === "CHAT");
  const mainSessions = sessions.filter((s) => s.sessionType !== "SUBAGENT");

  function toggleWeekday(day: number) {
    setTrig((prev) => {
      const has = prev.weekdays.includes(day);
      const next = has ? prev.weekdays.filter((d) => d !== day) : [...prev.weekdays, day];
      return { ...prev, weekdays: next.length > 0 ? next : [day] };
    });
  }

  function toggleToolGroup(groupId: string) {
    if (!draft) return;
    const has = draft.toolGroups.includes(groupId);
    setDraft({
      ...draft,
      toolGroups: has ? draft.toolGroups.filter((g) => g !== groupId) : [...draft.toolGroups, groupId],
    });
  }

  async function handleSubmit() {
    if (!draft || !draft.title.trim()) return;
    setSaving(true);
    try {
      const built = buildTriggerFromForm(trig);
      const isOneShot = built.type === "at" || built.type === "after";
      await onSave({
        ...draft,
        title: draft.title.trim(),
        prompt: draft.prompt.trim(),
        triggers: [built],
        recurring: !isOneShot,
        updatedAt: Date.now(),
      });
    } finally {
      setSaving(false);
    }
  }

  return (
    <ModalDialog open={draft !== null} onClose={onClose} maxWidthClass="max-w-[580px]">
      {draft && (
        <>
          <div className="flex h-[52px] shrink-0 items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
            <span className="text-[15px] font-semibold text-[var(--mio-text)]">
              {isNew ? "新建自动化任务" : "编辑自动化任务"}
            </span>
            <IconButton label="关闭" size="sm" onClick={onClose}>
              <AppIcons.Close className="h-4 w-4" />
            </IconButton>
          </div>
          <div className="mio-scroll-reserved flex min-h-0 flex-1 flex-col gap-3.5 py-4 pl-5 pr-[14px]">
            {execError && (
              <div className="rounded-[10px] border border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-3 py-2 text-[12px] text-[var(--mio-danger)]">
                最近执行异常：{execError}
              </div>
            )}

            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <FieldLabel label="任务标题">
                <input
                  autoFocus
                  value={draft.title}
                  onChange={(e) => setDraft({ ...draft, title: e.target.value })}
                  className={FIELD_CLS}
                />
              </FieldLabel>
              <FieldLabel label="触发器类型">
                <select
                  value={trig.kind}
                  onChange={(e) => setTrig((prev) => ({ ...prev, kind: e.target.value as TriggerKind }))}
                  className={FIELD_CLS}
                >
                  {TRIGGER_LABELS.map((item) => (
                    <option key={item.value} value={item.value}>
                      {item.label}
                    </option>
                  ))}
                </select>
              </FieldLabel>
            </div>

            {/* 按所选触发器动态渲染精确参数 */}
            {(trig.kind === "daily" || trig.kind === "weekly") && (
              <div className="flex flex-col gap-2.5 rounded-[12px] border border-[var(--mio-border)]/70 p-3">
                <div className="grid grid-cols-2 gap-3">
                  <FieldLabel label="触发时刻 (HH:mm)">
                    <input
                      type="time"
                      value={trig.time}
                      onChange={(e) => setTrig((p) => ({ ...p, time: e.target.value }))}
                      className={`${FIELD_CLS} font-mono`}
                    />
                  </FieldLabel>
                  <FieldLabel label="时区">
                    <input
                      value={trig.zone}
                      onChange={(e) => setTrig((p) => ({ ...p, zone: e.target.value }))}
                      className={`${FIELD_CLS} font-mono`}
                    />
                  </FieldLabel>
                </div>
                {trig.kind === "weekly" && (
                  <div className="flex flex-wrap items-center gap-1.5">
                    <span className="mr-1 text-[11.5px] text-[var(--mio-text-muted)]">周几：</span>
                    {WEEKDAYS.map((w) => {
                      const active = trig.weekdays.includes(w.day);
                      return (
                        <button
                          key={w.day}
                          type="button"
                          onClick={() => toggleWeekday(w.day)}
                          className={`mio-tactile h-7 w-7 cursor-pointer rounded-full border text-[12px] ${
                            active
                              ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/75 font-medium text-[var(--mio-accent-soft-fg)]"
                              : "border-[var(--mio-border)] text-[var(--mio-text-muted)]"
                          }`}
                        >
                          {w.label}
                        </button>
                      );
                    })}
                  </div>
                )}
              </div>
            )}

            {trig.kind === "every" && (
              <FieldLabel label="重复间隔（秒，最少 60 秒）">
                <input
                  type="number"
                  min={60}
                  step={60}
                  value={trig.intervalSeconds}
                  onChange={(e) =>
                    setTrig((p) => ({ ...p, intervalSeconds: Number(e.target.value) || 60 }))
                  }
                  className={`${FIELD_CLS} font-mono`}
                />
              </FieldLabel>
            )}

            {trig.kind === "cron" && (
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-[1.4fr_1fr]">
                <FieldLabel label="Cron 表达式（5 段）">
                  <input
                    value={trig.cronExpr}
                    onChange={(e) => setTrig((p) => ({ ...p, cronExpr: e.target.value }))}
                    placeholder="0 9 * * 1-5"
                    className={`${FIELD_CLS} font-mono`}
                  />
                </FieldLabel>
                <FieldLabel label="时区">
                  <input
                    value={trig.zone}
                    onChange={(e) => setTrig((p) => ({ ...p, zone: e.target.value }))}
                    className={`${FIELD_CLS} font-mono`}
                  />
                </FieldLabel>
              </div>
            )}

            {trig.kind === "rounds" && (
              <FieldLabel label="每隔多少轮对话触发">
                <input
                  type="number"
                  min={1}
                  value={trig.everyNTurns}
                  onChange={(e) => setTrig((p) => ({ ...p, everyNTurns: Number(e.target.value) || 1 }))}
                  className={`${FIELD_CLS} font-mono`}
                />
              </FieldLabel>
            )}

            {trig.kind === "at" && (
              <FieldLabel label="指定触发时间">
                <input
                  type="datetime-local"
                  value={trig.atDatetime}
                  onChange={(e) => setTrig((p) => ({ ...p, atDatetime: e.target.value }))}
                  className={`${FIELD_CLS} font-mono`}
                />
              </FieldLabel>
            )}

            {trig.kind === "after" && (
              <FieldLabel label="延迟秒数后单次执行">
                <input
                  type="number"
                  min={10}
                  step={30}
                  value={trig.delaySeconds}
                  onChange={(e) =>
                    setTrig((p) => ({ ...p, delaySeconds: Number(e.target.value) || 60 }))
                  }
                  className={`${FIELD_CLS} font-mono`}
                />
              </FieldLabel>
            )}

            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <FieldLabel label="执行方式">
                <select
                  value={draft.execution}
                  onChange={(e) =>
                    setDraft({ ...draft, execution: e.target.value as AutomationTask["execution"] })
                  }
                  className={FIELD_CLS}
                >
                  {EXECUTION_OPTIONS.map((opt) => (
                    <option key={opt.value} value={opt.value}>
                      {opt.label}
                    </option>
                  ))}
                </select>
              </FieldLabel>
              <FieldLabel label="作用域绑定">
                <select
                  value={draft.anchorType === "SESSION" ? draft.anchorId : "__GLOBAL__"}
                  onChange={(e) => {
                    const v = e.target.value;
                    if (v === "__GLOBAL__") {
                      setDraft({ ...draft, anchorType: "GLOBAL", anchorId: "" });
                    } else {
                      setDraft({ ...draft, anchorType: "SESSION", anchorId: v });
                    }
                  }}
                  className={FIELD_CLS}
                >
                  <option value="__GLOBAL__">全局定时任务</option>
                  {mainSessions.map((s) => (
                    <option key={s.id} value={s.id}>
                      会话：{s.title || s.id}
                    </option>
                  ))}
                </select>
              </FieldLabel>
              <FieldLabel label="覆盖模型（可选）">
                <select
                  value={draft.modelId}
                  onChange={(e) => setDraft({ ...draft, modelId: e.target.value })}
                  className={FIELD_CLS}
                >
                  <option value="">跟随默认聊天模型</option>
                  {chatModels.map((m) => (
                    <option key={m.id} value={m.id}>
                      {m.name || m.wireId}
                    </option>
                  ))}
                </select>
              </FieldLabel>
              <FieldLabel label="覆盖预设（可选）">
                <select
                  value={draft.presetId}
                  onChange={(e) => setDraft({ ...draft, presetId: e.target.value })}
                  className={FIELD_CLS}
                >
                  <option value="">跟随默认预设</option>
                  {presets.map((p) => (
                    <option key={p.id} value={p.id}>
                      {p.name || p.id}
                    </option>
                  ))}
                </select>
              </FieldLabel>
            </div>

            <div className="flex flex-col gap-1.5">
              <span className="text-[12px] text-[var(--mio-text-muted)]">
                常驻启用工具组（已选 {draft.toolGroups.length}）
              </span>
              <div className="flex flex-wrap gap-1.5 rounded-[11px] border border-[var(--mio-border)]/70 p-2.5">
                {Array.from(CANONICAL_LOCAL_TOOL_GROUP_IDS).map((gid) => {
                  const g = getLocalToolGroupMeta(gid);
                  const active = draft.toolGroups.includes(g.id);
                  return (
                    <button
                      key={g.id}
                      type="button"
                      onClick={() => toggleToolGroup(g.id)}
                      className={`mio-tactile cursor-pointer rounded-full border px-2.5 py-0.5 text-[11.5px] ${
                        active
                          ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                          : "border-[var(--mio-border)]/70 text-[var(--mio-text-muted)]"
                      }`}
                    >
                      {g.name}
                    </button>
                  );
                })}
              </div>
            </div>

            <FieldLabel label="执行提示词">
              <textarea
                rows={4}
                value={draft.prompt}
                onChange={(e) => setDraft({ ...draft, prompt: e.target.value })}
                className={`${FIELD_CLS} resize-y`}
              />
            </FieldLabel>
          </div>
          <div className="flex shrink-0 justify-end gap-2 border-t border-[var(--mio-border)]/70 px-5 py-3">
            <button type="button" onClick={onClose} className={GHOST_BTN_CLS}>
              取消
            </button>
            <button
              type="button"
              disabled={saving || !draft.title.trim()}
              onClick={() => void handleSubmit()}
              className={PRIMARY_BTN_CLS}
            >
              {saving ? "保存中…" : "保存任务"}
            </button>
          </div>
        </>
      )}
    </ModalDialog>
  );
}
