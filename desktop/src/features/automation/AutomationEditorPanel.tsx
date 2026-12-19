import { useEffect, useRef, useState } from "react";
import type { AutomationTask, AutomationTrigger, TavernPreset } from "@/api/configTypes";
import type { ChatSession, ModelInfo } from "@/api/types";
import {
  FieldLabel,
  TextInput,
  Select,
  TextArea,
  Button,
} from "@/designsystem";
import {
  CANONICAL_LOCAL_TOOL_GROUP_IDS,
  getLocalToolGroupMeta,
  validateCronExpression,
} from "@/shared";

import {
  AutomationTriggerFields,
  TRIGGER_LABELS,
  type TriggerFormState,
  type TriggerKind,
} from "./AutomationTriggerFields";

export type { TriggerFormState };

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
      return {
        type: "every",
        intervalSeconds: Math.max(60, Math.round(state.intervalSeconds || 3600)),
      };
    case "cron":
      return { type: "cron", expression: state.cronExpr.trim() || "0 9 * * *", zone };
    case "rounds":
      return { type: "rounds", everyNTurns: Math.max(1, Math.round(state.everyNTurns || 5)) };
    case "at": {
      const ts = state.atDatetime ? Date.parse(state.atDatetime) : Date.now() + 3600_000;
      return { type: "at", instant: Number.isFinite(ts) ? ts : Date.now() + 3600_000 };
    }
    case "after":
      return {
        type: "after",
        delaySeconds: Math.max(10, Math.round(state.delaySeconds || 300)),
      };
  }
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

interface AutomationEditorPanelProps {
  task: AutomationTask;
  isNew: boolean;
  readOnly?: boolean;
  execError: string | null;
  models: ModelInfo[];
  presets: TavernPreset[];
  sessions: ChatSession[];
  onCancel?: () => void;
  onValidationError?: (msg: string | null) => void;
  onSave: (next: AutomationTask) => Promise<void>;
}

/**
 * 自动化任务内联编辑面板（主从右侧直出，零弹窗；覆盖全部 7 类触发器、执行方式与工具组绑定）。
 */
export function AutomationEditorPanel({
  task,
  isNew,
  readOnly = false,
  execError,
  models,
  presets,
  sessions,
  onCancel,
  onValidationError,
  onSave,
}: AutomationEditorPanelProps) {
  const [draft, setDraft] = useState<AutomationTask>(() => ({
    ...task,
    toolGroups: [...(task.toolGroups ?? [])],
  }));
  const [trig, setTrig] = useState<TriggerFormState>(() => initTriggerForm(task.triggers[0]));
  const [intervalText, setIntervalText] = useState(() =>
    String(initTriggerForm(task.triggers[0]).intervalSeconds),
  );
  const [roundsText, setRoundsText] = useState(() =>
    String(initTriggerForm(task.triggers[0]).everyNTurns),
  );
  const [delayText, setDelayText] = useState(() =>
    String(initTriggerForm(task.triggers[0]).delaySeconds),
  );
  const [cronError, setCronError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const lastTaskIdRef = useRef(task.id);
  const prevServerHeaderRef = useRef({
    enabled: task.enabled,
    anchorType: task.anchorType,
    anchorId: task.anchorId,
    runCount: task.runCount,
    scopeAvailable: task.scopeAvailable,
  });

  useEffect(() => {
    if (lastTaskIdRef.current === task.id) {
      const prevHeader = prevServerHeaderRef.current;
      const patch: Partial<AutomationTask> = {};
      if (task.enabled !== prevHeader.enabled) patch.enabled = task.enabled;
      if (task.anchorType !== prevHeader.anchorType || task.anchorId !== prevHeader.anchorId) {
        patch.anchorType = task.anchorType;
        patch.anchorId = task.anchorId;
      }
      if (task.runCount !== prevHeader.runCount) patch.runCount = task.runCount;
      if (task.scopeAvailable !== prevHeader.scopeAvailable) {
        patch.scopeAvailable = task.scopeAvailable;
      }
      prevServerHeaderRef.current = {
        enabled: task.enabled,
        anchorType: task.anchorType,
        anchorId: task.anchorId,
        runCount: task.runCount,
        scopeAvailable: task.scopeAvailable,
      };
      if (Object.keys(patch).length > 0) {
        setDraft((cur) => ({ ...cur, ...patch }));
      }
      return;
    }
    lastTaskIdRef.current = task.id;
    prevServerHeaderRef.current = {
      enabled: task.enabled,
      anchorType: task.anchorType,
      anchorId: task.anchorId,
      runCount: task.runCount,
      scopeAvailable: task.scopeAvailable,
    };
    const nextTrig = initTriggerForm(task.triggers[0]);
    setDraft({ ...task, toolGroups: [...(task.toolGroups ?? [])] });
    setTrig(nextTrig);
    setIntervalText(String(nextTrig.intervalSeconds));
    setRoundsText(String(nextTrig.everyNTurns));
    setDelayText(String(nextTrig.delaySeconds));
    setCronError(null);
  }, [task]);

  const chatModels = models.filter((m) => m.type === "CHAT");
  const mainSessions = sessions.filter((s) => s.sessionType !== "SUBAGENT");

  function toggleWeekday(day: number) {
    if (readOnly) return;
    setTrig((prev) => {
      const has = prev.weekdays.includes(day);
      const next = has ? prev.weekdays.filter((d) => d !== day) : [...prev.weekdays, day];
      return { ...prev, weekdays: next.length > 0 ? next : [day] };
    });
  }

  function toggleToolGroup(groupId: string) {
    if (readOnly) return;
    const has = draft.toolGroups.includes(groupId);
    setDraft({
      ...draft,
      toolGroups: has
        ? draft.toolGroups.filter((g) => g !== groupId)
        : [...draft.toolGroups, groupId],
    });
  }

  async function handleSubmit() {
    if (readOnly || saving || !draft.title.trim()) return;
    if (trig.kind === "cron") {
      const err = validateCronExpression(trig.cronExpr);
      if (err) {
        setCronError(err);
        onValidationError?.(err);
        return;
      }
    }
    let effectiveTrig = trig;
    if (trig.kind === "every") {
      const raw = intervalText.trim();
      const val = Number(raw);
      if (!raw || !Number.isInteger(val) || val < 60) {
        onValidationError?.("重复间隔须为不小于 60 的整数（秒）");
        return;
      }
      effectiveTrig = { ...trig, intervalSeconds: val };
    } else if (trig.kind === "rounds") {
      const raw = roundsText.trim();
      const val = Number(raw);
      if (!raw || !Number.isInteger(val) || val < 1) {
        onValidationError?.("对话轮次须为不小于 1 的整数");
        return;
      }
      effectiveTrig = { ...trig, everyNTurns: val };
    } else if (trig.kind === "after") {
      const raw = delayText.trim();
      const val = Number(raw);
      if (!raw || !Number.isInteger(val) || val < 10) {
        onValidationError?.("延迟秒数须为不小于 10 的整数");
        return;
      }
      effectiveTrig = { ...trig, delaySeconds: val };
    }
    setCronError(null);
    onValidationError?.(null);
    setSaving(true);
    try {
      const built = buildTriggerFromForm(effectiveTrig);
      const nextTriggers = [built, ...draft.triggers.slice(1)];
      const isOneShot = nextTriggers.every((t) => t.type === "at" || t.type === "after");
      await onSave({
        ...draft,
        title: draft.title.trim(),
        prompt: draft.prompt.trim(),
        triggers: nextTriggers,
        recurring: !isOneShot,
        updatedAt: Date.now(),
      });
    } finally {
      setSaving(false);
    }
  }

  return (
    <div className="flex flex-col gap-3.5">
      {execError && (
        <div className="rounded-[10px] border border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-3 py-2 text-[12px] text-[var(--mio-danger)]">
          最近执行异常：{execError}
        </div>
      )}

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
        <FieldLabel label="任务标题">
          <TextInput
            autoFocus={isNew}
            disabled={readOnly}
            value={draft.title}
            onChange={(e) => setDraft({ ...draft, title: e.target.value })}
          />
        </FieldLabel>
        <FieldLabel label="触发器类型">
          <Select
            disabled={readOnly}
            value={trig.kind}
            onChange={(e) => {
              setTrig((prev) => ({ ...prev, kind: e.target.value as TriggerKind }));
              if (cronError) {
                setCronError(null);
                onValidationError?.(null);
              }
            }}
          >
            {TRIGGER_LABELS.map((item) => (
              <option key={item.value} value={item.value}>
                {item.label}
              </option>
            ))}
          </Select>
        </FieldLabel>
      </div>

      <AutomationTriggerFields
        trig={trig}
        readOnly={readOnly}
        intervalText={intervalText}
        roundsText={roundsText}
        delayText={delayText}
        cronError={cronError}
        setTrig={setTrig}
        onChangeIntervalText={setIntervalText}
        onChangeRoundsText={setRoundsText}
        onChangeDelayText={setDelayText}
        onClearCronError={() => setCronError(null)}
        onToggleWeekday={toggleWeekday}
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
        <FieldLabel label="执行方式">
          <Select
            disabled={readOnly}
            value={draft.execution}
            onChange={(e) =>
              setDraft({ ...draft, execution: e.target.value as AutomationTask["execution"] })
            }
          >
            {EXECUTION_OPTIONS.map((opt) => (
              <option key={opt.value} value={opt.value}>
                {opt.label}
              </option>
            ))}
          </Select>
        </FieldLabel>
        <FieldLabel label="作用域绑定">
          <Select
            disabled={readOnly}
            value={draft.anchorType === "SESSION" ? draft.anchorId : "__GLOBAL__"}
            onChange={(e) => {
              const v = e.target.value;
              if (v === "__GLOBAL__") {
                setDraft({ ...draft, anchorType: "GLOBAL", anchorId: "" });
              } else {
                setDraft({ ...draft, anchorType: "SESSION", anchorId: v });
              }
            }}
          >
            <option value="__GLOBAL__">全局定时任务</option>
            {mainSessions.map((s) => (
              <option key={s.id} value={s.id}>
                会话：{s.title || s.id}
              </option>
            ))}
          </Select>
        </FieldLabel>
        <FieldLabel label="覆盖模型（可选）">
          <Select
            disabled={readOnly}
            value={draft.modelId}
            onChange={(e) => setDraft({ ...draft, modelId: e.target.value })}
          >
            <option value="">跟随默认聊天模型</option>
            {chatModels.map((m) => (
              <option key={m.id} value={m.id}>
                {m.name || m.wireId}
              </option>
            ))}
          </Select>
        </FieldLabel>
        <FieldLabel label="覆盖预设（可选）">
          <Select
            disabled={readOnly}
            value={draft.presetId}
            onChange={(e) => setDraft({ ...draft, presetId: e.target.value })}
          >
            <option value="">跟随默认预设</option>
            {presets.map((p) => (
              <option key={p.id} value={p.id}>
                {p.name || p.id}
              </option>
            ))}
          </Select>
        </FieldLabel>
      </div>

      <div className="flex flex-col gap-1.5">
        <span className="text-[12px] text-[var(--mio-text-muted)]">
          常驻启用工具组（已选 {draft.toolGroups.length}）
        </span>
        <div className="flex flex-wrap gap-1.5 rounded-[11px] border border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] p-2.5">
          {Array.from(CANONICAL_LOCAL_TOOL_GROUP_IDS).map((gid) => {
            const g = getLocalToolGroupMeta(gid);
            const active = draft.toolGroups.includes(g.id);
            return (
              <button
                key={g.id}
                type="button"
                disabled={readOnly}
                onClick={() => toggleToolGroup(g.id)}
                className={`mio-tactile mio-pressable cursor-pointer rounded-[8px] border px-2.5 py-0.5 text-[11.5px] disabled:cursor-default disabled:opacity-55 ${
                  active
                    ? "border-[var(--mio-accent)]/60 bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                    : "border-[var(--mio-hairline)] text-[var(--mio-text-muted)]"
                }`}
              >
                {g.name}
              </button>
            );
          })}
        </div>
      </div>

      <FieldLabel label="执行提示词">
        <TextArea
          rows={4}
          disabled={readOnly}
          value={draft.prompt}
          onChange={(e) => setDraft({ ...draft, prompt: e.target.value })}
        />
      </FieldLabel>

      <div className="flex justify-end gap-2 pt-1">
        {onCancel && (
          <Button onClick={onCancel} variant="secondary">
            取消
          </Button>
        )}
        {!readOnly && (
          <Button
            disabled={saving || !draft.title.trim()}
            onClick={() => void handleSubmit()}
            variant="primary"
          >
            {saving ? "保存中…" : isNew ? "创建任务" : "保存任务"}
          </Button>
        )}
      </div>
    </div>
  );
}
