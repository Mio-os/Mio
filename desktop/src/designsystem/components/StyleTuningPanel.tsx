import { useMemo, useState } from "react";
import { AppIcons } from "../icons/AppIcons";
import {
  sanitizeTuningValues,
  type FloatRangeTuningParam,
  type StyleTuningParam,
  type StyleTuningSchema,
  type StyleTuningSection,
  type StyleTuningValue,
  type StyleTuningValues,
} from "../core/styleTuning";
import { Badge } from "./Badge";
import { Button } from "./Button";
import { ChoiceChip } from "./ChoiceChip";
import { SwitchRow } from "./FormComposites";
import { Slider } from "./FormControls";
import { MenuDivider } from "./OptionRow";
import { Surface } from "./Surface";

export interface StyleTuningPanelProps {
  schema: StyleTuningSchema;
  values: StyleTuningValues;
  isCustomized: boolean;
  onChange: (key: string, value: StyleTuningValue) => void;
  onReset: () => void;
  expanded?: boolean;
  onExpandedChange?: (expanded: boolean) => void;
  defaultExpanded?: boolean;
  title?: string;
  className?: string;
}

const SECTION_ORDER: readonly StyleTuningSection[] = ["surface", "chat", "motion", "display"];
const SECTION_LABELS: Record<StyleTuningSection, string> = {
  surface: "材质与表面",
  chat: "聊天与消息",
  motion: "动效反馈",
  display: "显示增强",
};

function formatFloatValue(param: FloatRangeTuningParam, value: number): string {
  if (param.unit) return `${value}${param.unit}`;
  if (param.min >= 0 && param.max <= 1 && param.step < 1) {
    return `${Math.round(value * 100)}%`;
  }
  return String(value);
}

/**
 * 声明式通用 UI 风格微调与 OS 自治设置原位折叠面板（零 store 依赖、零 ModalDialog）：
 * - 当 `schema.length === 0` 时严格零渲染（返回 `null`）；
 * - 支持 `section` 分组（材质与表面 / 聊天与消息 / 动效反馈 / 显示增强）与纯数据 `visibleWhen` 条件显隐；
 * - 按 `float_range`、`boolean`、`enum` 自动渲染微调项并认领 `foldedBox` 表面槽。
 */
export function StyleTuningPanel({
  schema,
  values,
  isCustomized,
  onChange,
  onReset,
  expanded: controlledExpanded,
  onExpandedChange,
  defaultExpanded = false,
  title = "风格参数微调",
  className = "",
}: StyleTuningPanelProps) {
  const [uncontrolledExpanded, setUncontrolledExpanded] = useState(defaultExpanded);
  const expanded = controlledExpanded ?? uncontrolledExpanded;
  const toggleExpanded = () => {
    const next = !expanded;
    if (controlledExpanded === undefined) {
      setUncontrolledExpanded(next);
    }
    onExpandedChange?.(next);
  };
  const safeValues = useMemo(() => sanitizeTuningValues(schema, values), [schema, values]);

  const visibleParams = useMemo(
    () =>
      schema.filter((param) => {
        if (!param.visibleWhen) return true;
        return (
          Object.prototype.hasOwnProperty.call(safeValues, param.visibleWhen.key) &&
          safeValues[param.visibleWhen.key] === param.visibleWhen.equals
        );
      }),
    [schema, safeValues],
  );

  const groupedSections = useMemo(() => {
    const hasAnySection = visibleParams.some((p) => p.section !== undefined);
    if (!hasAnySection) {
      return [{ id: "all", label: null as string | null, items: visibleParams }];
    }
    const buckets = new Map<string, StyleTuningParam[]>();
    for (const sec of SECTION_ORDER) buckets.set(sec, []);
    const ungrouped: StyleTuningParam[] = [];
    for (const param of visibleParams) {
      if (param.section && buckets.has(param.section)) {
        buckets.get(param.section)!.push(param);
      } else {
        ungrouped.push(param);
      }
    }
    const groups: Array<{ id: string; label: string | null; items: StyleTuningParam[] }> = [];
    for (const sec of SECTION_ORDER) {
      const items = buckets.get(sec)!;
      if (items.length > 0) {
        groups.push({ id: sec, label: SECTION_LABELS[sec], items });
      }
    }
    if (ungrouped.length > 0) {
      groups.push({ id: "other", label: null, items: ungrouped });
    }
    return groups;
  }, [visibleParams]);

  if (schema.length === 0) return null;

  function renderParam(param: StyleTuningParam) {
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
          <div className="text-mio-base font-medium text-[var(--mio-text)]">{param.label}</div>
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
  }

  return (
    <Surface
      slot="foldedBox"
      radius="md"
      data-style-tuning-panel="true"
      className={`mt-mio-base ${className}`.trim()}
    >
      <div className="flex flex-wrap items-center justify-between gap-mio-md px-mio-base py-mio-compact">
        <Button
          variant="ghost"
          aria-expanded={expanded}
          onClick={toggleExpanded}
          className="h-auto min-w-0 flex-1 justify-start gap-mio-md px-0 py-0 text-left font-normal"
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
            {visibleParams.length} 项
          </span>
          {isCustomized && (
            <Badge tone="accent" size="xs">
              已微调
            </Badge>
          )}
        </Button>

        {(expanded || isCustomized) && (
          <Button size="xs" variant="secondary" disabled={!isCustomized} onClick={onReset}>
            恢复默认
          </Button>
        )}
      </div>

      {expanded && (
        <>
          <MenuDivider className="my-0" />
          <div className="flex flex-col gap-mio-base px-mio-base py-mio-base">
            {groupedSections.map((group, idx) => (
              <div
                key={group.id}
                data-tuning-section={group.id}
                className="flex flex-col gap-mio-base"
              >
                {idx > 0 && <MenuDivider className="my-0" />}
                {group.label && (
                  <div className="text-mio-xs font-semibold tracking-wide text-[var(--mio-text-muted)]">
                    {group.label}
                  </div>
                )}
                {group.items.map(renderParam)}
              </div>
            ))}
          </div>
        </>
      )}
    </Surface>
  );
}
