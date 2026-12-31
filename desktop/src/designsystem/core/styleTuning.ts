/**
 * 开放式 StylePack 微调参数契约与白名单清洗器（内核零具体风格硬编码）：
 * - 每个风格包通过 `tuningSchema` 同时声明“可调参数 + 设置 UI 渲染规格”；
 * - `sanitizeTuningValues` 为全站唯一权威白名单清洗入口：仅保留 schema 声明的 key，
 *   一律丢弃未声明字段（含历史 `baseKind`、`grainOpacity` 或原型污染键），并按类型严格钳位/步进规整。
 */

export type StyleTuningSection = "surface" | "chat" | "motion" | "display";
export type StyleTuningValue = number | boolean | string;

export interface StyleTuningVisibleWhen {
  readonly key: string;
  readonly equals: StyleTuningValue;
}

export interface FloatRangeTuningParam {
  readonly kind: "float_range";
  readonly key: string;
  readonly label: string;
  readonly description?: string;
  readonly section?: StyleTuningSection;
  readonly visibleWhen?: StyleTuningVisibleWhen;
  readonly min: number;
  readonly max: number;
  readonly step: number;
  readonly defaultValue: number;
  readonly unit?: string;
}

export interface BooleanTuningParam {
  readonly kind: "boolean";
  readonly key: string;
  readonly label: string;
  readonly description?: string;
  readonly section?: StyleTuningSection;
  readonly visibleWhen?: StyleTuningVisibleWhen;
  readonly defaultValue: boolean;
}

export interface EnumTuningOption {
  readonly value: string;
  readonly label: string;
}

export interface EnumTuningParam {
  readonly kind: "enum";
  readonly key: string;
  readonly label: string;
  readonly description?: string;
  readonly section?: StyleTuningSection;
  readonly visibleWhen?: StyleTuningVisibleWhen;
  readonly options: readonly EnumTuningOption[];
  readonly defaultValue: string;
}

export type StyleTuningParam =
  | FloatRangeTuningParam
  | BooleanTuningParam
  | EnumTuningParam;

export type StyleTuningSchema = readonly StyleTuningParam[];
export type StyleTuningValues = Readonly<Record<string, StyleTuningValue>>;

function decimalPlaces(n: number): number {
  if (!Number.isFinite(n)) return 0;
  const str = n.toString().toLowerCase();
  if (str.includes("e-")) {
    const [mantissa, exp] = str.split("e-");
    const fracLen = mantissa.includes(".") ? mantissa.split(".")[1].length : 0;
    return fracLen + Number.parseInt(exp, 10);
  }
  const dotIdx = str.indexOf(".");
  return dotIdx === -1 ? 0 : str.length - dotIdx - 1;
}

function snapFloatToRange(param: FloatRangeTuningParam, value: number): number {
  const min = Number.isFinite(param.min) ? param.min : 0;
  const max = Number.isFinite(param.max) ? Math.max(min, param.max) : min;
  const clamped = Math.min(max, Math.max(min, value));
  const step = param.step;
  let snapped = clamped;
  if (Number.isFinite(step) && step > 0) {
    const steps = Math.round((clamped - min) / step);
    snapped = Math.min(max, Math.max(min, min + steps * step));
  }

  const precision = Math.min(
    8,
    Math.max(decimalPlaces(step), decimalPlaces(min), decimalPlaces(max)),
  );
  const rounded = Number(snapped.toFixed(precision));
  return rounded === 0 ? 0 : rounded;
}

function sanitizeFloatRange(param: FloatRangeTuningParam, raw: unknown): number {
  const min = Number.isFinite(param.min) ? param.min : 0;
  const fallbackSource = Number.isFinite(param.defaultValue) ? param.defaultValue : min;
  const alignedFallback = snapFloatToRange(param, fallbackSource);

  if (typeof raw !== "number" || !Number.isFinite(raw)) {
    return alignedFallback;
  }

  return snapFloatToRange(param, raw);
}

/** 提取指定 `StyleTuningSchema` 的出厂默认参数值快照。 */
export function defaultTuningValues(
  schema: StyleTuningSchema,
): Record<string, StyleTuningValue> {
  const out: Record<string, StyleTuningValue> = {};
  for (const param of schema) {
    if (param.kind === "float_range") {
      out[param.key] = sanitizeFloatRange(param, param.defaultValue);
    } else if (param.kind === "boolean") {
      out[param.key] = Boolean(param.defaultValue);
    } else {
      const validDefault = param.options.some((opt) => opt.value === param.defaultValue)
        ? param.defaultValue
        : (param.options[0]?.value ?? "");
      out[param.key] = validDefault;
    }
  }
  return out;
}

/**
 * 唯一权威白名单清洗入口：
 * - 仅保留 `schema` 中明确声明的 key，所有未声明 key（含 `baseKind` 等）一律丢弃；
 * - `float_range`：非有限数回落 `defaultValue`，否则钳位 `[min, max]` 并按 `step` 规整去浮点尾差；
 * - `boolean`：非 boolean 回落 `defaultValue`；
 * - `enum`：不在 `options` 列表内回落 `defaultValue`。
 */
export function sanitizeTuningValues(
  schema: StyleTuningSchema,
  raw: Record<string, unknown> | null | undefined,
): Record<string, StyleTuningValue> {
  const defaults = defaultTuningValues(schema);
  if (!raw || typeof raw !== "object") {
    return defaults;
  }
  const out: Record<string, StyleTuningValue> = {};
  for (const param of schema) {
    const hasOwn = Object.prototype.hasOwnProperty.call(raw, param.key);
    const val = hasOwn ? raw[param.key] : undefined;
    if (param.kind === "float_range") {
      out[param.key] = sanitizeFloatRange(param, val);
    } else if (param.kind === "boolean") {
      out[param.key] = typeof val === "boolean" ? val : (defaults[param.key] as boolean);
    } else {
      out[param.key] =
        typeof val === "string" && param.options.some((opt) => opt.value === val)
          ? val
          : (defaults[param.key] as string);
    }
  }
  return out;
}

/** 判断经清洗后的当前微调值是否偏离该风格的出厂默认值。 */
export function isTuningCustomized(
  schema: StyleTuningSchema,
  values: StyleTuningValues | Record<string, unknown> | null | undefined,
): boolean {
  const defaults = defaultTuningValues(schema);
  const sanitized = sanitizeTuningValues(schema, values);
  for (const param of schema) {
    if (param.kind === "float_range") {
      if (Math.abs((sanitized[param.key] as number) - (defaults[param.key] as number)) > 1e-6) {
        return true;
      }
    } else if (sanitized[param.key] !== defaults[param.key]) {
      return true;
    }
  }
  return false;
}

/** 内部类型安全读取 float_range 参数。 */
export function readNumberTuning(
  values: StyleTuningValues,
  key: string,
  fallback: number,
): number {
  const v = values[key];
  return typeof v === "number" && Number.isFinite(v) ? v : fallback;
}

/** 内部类型安全读取 boolean 参数。 */
export function readBooleanTuning(
  values: StyleTuningValues,
  key: string,
  fallback: boolean,
): boolean {
  const v = values[key];
  return typeof v === "boolean" ? v : fallback;
}

/** 内部类型安全读取 enum 参数。 */
export function readStringTuning(
  values: StyleTuningValues,
  key: string,
  fallback: string,
): string {
  const v = values[key];
  return typeof v === "string" ? v : fallback;
}
