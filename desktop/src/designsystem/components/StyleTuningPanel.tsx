import { useMemo, useState } from "react";
import { AppIcons } from "../icons/AppIcons";
import {
  sanitizeTuningValues,
  type FloatRangeTuningParam,
  type StyleTuningSchema,
  type StyleTuningValue,
  type StyleTuningValues,
} from "../theme/styleTuning";
import { Badge } from "./Badge";
import { Button } from "./Button";
import { ChoiceChip } from "./ChoiceChip";
import { Slider, SwitchRow } from "./FormControls";
import { Surface } from "./Surface";

export interface StyleTuningPanelProps {
  schema: StyleTuningSchema;
  values: StyleTuningValues;
  isCustomized: boolean;
  onChange: (key: string, value: StyleTuningValue) => void;
  onReset: () => void;
  defaultExpanded?: boolean;
  title?: string;
  className?: string;
}

function formatFloatValue(param: FloatRangeTuningParam, value: number): string {
  if (param.unit) return `${value}${param.unit}`;
  if (param.min >= 0 && param.max <= 1 && param.step < 1) {
    return `${Math.round(value * 100)}%`;
  }
  return String(value);
}

/**
 * 声明式通用 UI 风格微调原位折叠面板（零 store 依赖、零 ModalDialog）：
 * - 当 `schema.length === 0` 时严格零渲染（返回 `null`）；
 * - 按 `float_range`（滑杆 + 实时数值）、`boolean`（开关行）、`enum`（单选芯片组）自动渲染微调项；
 * - 提供一键「恢复默认」与「已微调」态徽标，全部控件继承设计系统标准原语。
 */
export function StyleTuningPanel({
  schema,
  values,
  isCustomized,
  onChange,
  onReset,
  defaultExpanded = false,
  title = "风格参数微调",
  className = "",
}: StyleTuningPanelProps) {
  const [expanded, setExpanded] = useState(defaultExpanded);
  const safeValues = useMemo(() => sanitizeTuningValues(schema, values), [schema, values]);

  if (schema.length === 0) return null;

  return (
    <Surface
      slot="inset"
      radius="md"
      data-style-tuning-panel="true"
      className={`mt-mio-base border-mio-hairline border-[var(--mio-hairline)] ${className}`.trim()}
    >
      <div className="flex flex-wrap items-center justify-between gap-mio-md px-mio-base py-mio-compact">
        <Button
          variant="ghost"
          aria-expanded={expanded}
          onClick={() => setExpanded((prev) => !prev)}
          className="h-auto min-w-0 flex-1 justify-start gap-mio-md border-0 px-0 py-0 text-left font-normal"
        >
          <AppIcons.ChevronDown
            className={`h-4 w-4 shrink-0 text-[var(--mio-text-muted)] transition-transform ${
              expanded ? "rotate-180" : "-rotate-90"
            }`}
          />
          <span className="truncate text-mio-base font-medium text-[var(--mio-text)]">
            {title}
          </span>
          <span className="shrink-0 font-mono text-mio-xs text-[var(--mio-text-muted)]">
            {schema.length} 项
          </span>
          {isCustomized && (
            <Badge tone="accent" size="xs">
              已微调
            </Badge>
          )}
        </Button>

        {(expanded || isCustomized) && (
          <Button
            size="xs"
            variant="secondary"
            disabled={!isCustomized}
            onClick={onReset}
          >
            恢复默认
          </Button>
        )}
      </div>

      {expanded && (
        <div className="flex flex-col gap-mio-base border-t-mio-hairline border-[var(--mio-hairline)] px-mio-base py-mio-base">
          {schema.map((param) => {
            if (param.kind === "float_range") {
              const numVal = safeValues[param.key] as number;
              return (
                <div key={param.key} className="flex flex-col gap-mio-xs">
                  <div className="flex flex-wrap items-center justify-between gap-mio-md">
                    <div className="min-w-0 flex-1">
                      <div className="flex items-center gap-mio-md text-mio-base text-[var(--mio-text)]">
                        <span className="font-medium">{param.label}</span>
                        <span className="font-mono text-mio-xs text-[var(--mio-text-muted)]">
                          {formatFloatValue(param, numVal)}
                        </span>
                      </div>
                      {param.description && (
                        <div className="mt-0.5 text-mio-xs leading-relaxed text-[var(--mio-text-muted)]">
                          {param.description}
                        </div>
                      )}
                    </div>
                    <Slider
                      label={param.label}
                      min={param.min}
                      max={param.max}
                      step={param.step}
                      value={numVal}
                      onChange={(next) => onChange(param.key, next)}
                    />
                  </div>
                </div>
              );
            }

            if (param.kind === "boolean") {
              const boolVal = safeValues[param.key] as boolean;
              return (
                <SwitchRow
                  key={param.key}
                  label={param.label}
                  description={param.description}
                  checked={boolVal}
                  onChange={(next) => onChange(param.key, next)}
                />
              );
            }

            const strVal = safeValues[param.key] as string;
            return (
              <div key={param.key} className="flex flex-col gap-mio-sm">
                <div>
                  <div className="text-mio-base font-medium text-[var(--mio-text)]">
                    {param.label}
                  </div>
                  {param.description && (
                    <div className="mt-0.5 text-mio-xs leading-relaxed text-[var(--mio-text-muted)]">
                      {param.description}
                    </div>
                  )}
                </div>
                <div className="flex flex-wrap gap-mio-md">
                  {param.options.map((opt) => (
                    <ChoiceChip
                      key={opt.value}
                      selected={strVal === opt.value}
                      shape="rounded"
                      size="sm"
                      onClick={() => onChange(param.key, opt.value)}
                    >
                      {opt.label}
                    </ChoiceChip>
                  ))}
                </div>
              </div>
            );
          })}
        </div>
      )}
    </Surface>
  );
}
