import type { Dispatch, SetStateAction } from "react";
import type { AutomationTrigger } from "@/api/configTypes";
import { FieldLabel, TextInput } from "@/designsystem";

export type TriggerKind = AutomationTrigger["type"];

export const TRIGGER_LABELS: { value: TriggerKind; label: string }[] = [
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

interface AutomationTriggerFieldsProps {
  trig: TriggerFormState;
  readOnly: boolean;
  intervalText: string;
  roundsText: string;
  delayText: string;
  cronError: string | null;
  setTrig: Dispatch<SetStateAction<TriggerFormState>>;
  onChangeIntervalText: (v: string) => void;
  onChangeRoundsText: (v: string) => void;
  onChangeDelayText: (v: string) => void;
  onClearCronError: () => void;
  onToggleWeekday: (day: number) => void;
}

/** 自动化任务 7 类触发器的表单字段分组。 */
export function AutomationTriggerFields({
  trig,
  readOnly,
  intervalText,
  roundsText,
  delayText,
  cronError,
  setTrig,
  onChangeIntervalText,
  onChangeRoundsText,
  onChangeDelayText,
  onClearCronError,
  onToggleWeekday,
}: AutomationTriggerFieldsProps) {
  return (
    <>
      {(trig.kind === "daily" || trig.kind === "weekly") && (
        <div className="flex flex-col gap-2.5 rounded-[11px] border border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] p-3.5">
          <div className="grid grid-cols-2 gap-3">
            <FieldLabel label="触发时刻 (HH:mm)">
              <TextInput
                type="time"
                disabled={readOnly}
                value={trig.time}
                onChange={(e) => setTrig((p) => ({ ...p, time: e.target.value }))}
                mono
              />
            </FieldLabel>
            <FieldLabel label="时区">
              <TextInput
                disabled={readOnly}
                value={trig.zone}
                onChange={(e) => setTrig((p) => ({ ...p, zone: e.target.value }))}
                mono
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
                    disabled={readOnly}
                    onClick={() => onToggleWeekday(w.day)}
                    className={`mio-tactile h-7 w-7 cursor-pointer rounded-full border text-[12px] disabled:cursor-default disabled:opacity-55 ${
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
          <TextInput
            type="number"
            min={60}
            step={60}
            disabled={readOnly}
            value={intervalText}
            onChange={(e) => onChangeIntervalText(e.target.value)}
            mono
          />
        </FieldLabel>
      )}

      {trig.kind === "cron" && (
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-[1.4fr_1fr]">
          <FieldLabel label="Cron 表达式（5 段）" error={cronError}>
            <TextInput
              disabled={readOnly}
              value={trig.cronExpr}
              invalid={Boolean(cronError)}
              onChange={(e) => {
                setTrig((p) => ({ ...p, cronExpr: e.target.value }));
                if (cronError) onClearCronError();
              }}
              placeholder="0 9 * * 1-5"
              mono
            />
          </FieldLabel>
          <FieldLabel label="时区">
            <TextInput
              disabled={readOnly}
              value={trig.zone}
              onChange={(e) => setTrig((p) => ({ ...p, zone: e.target.value }))}
              mono
            />
          </FieldLabel>
        </div>
      )}

      {trig.kind === "rounds" && (
        <FieldLabel label="每隔多少轮对话触发">
          <TextInput
            type="number"
            min={1}
            disabled={readOnly}
            value={roundsText}
            onChange={(e) => onChangeRoundsText(e.target.value)}
            mono
          />
        </FieldLabel>
      )}

      {trig.kind === "at" && (
        <FieldLabel label="指定触发时间">
          <TextInput
            type="datetime-local"
            disabled={readOnly}
            value={trig.atDatetime}
            onChange={(e) => setTrig((p) => ({ ...p, atDatetime: e.target.value }))}
            mono
          />
        </FieldLabel>
      )}

      {trig.kind === "after" && (
        <FieldLabel label="延迟秒数后单次执行">
          <TextInput
            type="number"
            min={10}
            step={30}
            disabled={readOnly}
            value={delayText}
            onChange={(e) => onChangeDelayText(e.target.value)}
            mono
          />
        </FieldLabel>
      )}
    </>
  );
}
