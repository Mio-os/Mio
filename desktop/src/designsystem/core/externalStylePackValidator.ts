import type {
  ColorPolicy,
  CompiledPackSurface,
  CssPinMap,
  PreferenceSuspensions,
  ResolvedStyleColors,
  StylePackChromeMeta,
  StylePackId,
  StylePackTokens,
} from "./stylePack";
import {
  validateCompiledPackSurface,
  validateResolvedStyleColors,
  validateStylePackTokensAndMeta,
  type StylePackValidationIssue,
} from "./stylePackValidation";

/**
 * v1 序列化外部风格包纯校验器（Fail-Closed 整包拒载，零默认回填、零静默清洗）：
 * 为未来 JSON / W3C DTCG / DESIGN.md 外部格式加载器提供确定性边界守卫。
 */

export type ExternalStylePackValidationErrorItem = StylePackValidationIssue;

export interface ValidatedExternalStylePackPayload {
  readonly schemaVersion: 1;
  readonly id: StylePackId;
  readonly label: string;
  readonly description: string;
  readonly colorPolicy: ColorPolicy;
  readonly suspensions: PreferenceSuspensions;
  readonly chromeMeta: StylePackChromeMeta;
  readonly tokens: StylePackTokens;
  readonly controlPins?: CssPinMap;
  readonly lightPins?: CssPinMap;
  readonly darkPins?: CssPinMap;
  readonly colors: {
    readonly light: ResolvedStyleColors;
    readonly dark: ResolvedStyleColors;
  };
  readonly slots: {
    readonly light: CompiledPackSurface;
    readonly dark: CompiledPackSurface;
  };
}

export type ExternalStylePackValidationResult =
  | { readonly ok: true; readonly payload: ValidatedExternalStylePackPayload }
  | { readonly ok: false; readonly errors: readonly ExternalStylePackValidationErrorItem[] };

function parseRawPayload(
  rawJson: unknown,
): { ok: true; obj: Record<string, unknown> } | { ok: false; error: ExternalStylePackValidationErrorItem } {
  let value: unknown = rawJson;
  if (typeof rawJson === "string") {
    try {
      value = JSON.parse(rawJson);
    } catch (err) {
      return {
        ok: false,
        error: {
          path: "$",
          code: "INVALID_JSON",
          message: err instanceof Error ? err.message : "malformed JSON",
        },
      };
    }
  }
  if (!value || typeof value !== "object" || Array.isArray(value)) {
    return {
      ok: false,
      error: {
        path: "$",
        code: "INVALID_TYPE",
        message: "external style pack payload must be a JSON object",
      },
    };
  }
  return { ok: true, obj: value as Record<string, unknown> };
}

const FORBIDDEN_TREE_KEYS = new Set(["__proto__", "constructor", "prototype"]);

function scanForbiddenOwnKeys(
  value: unknown,
  currentPath: string,
  errors: ExternalStylePackValidationErrorItem[],
  seen: WeakSet<object>,
): void {
  if (!value || typeof value !== "object") return;
  if (seen.has(value)) return;
  seen.add(value);

  if (Array.isArray(value)) {
    for (let i = 0; i < value.length; i++) {
      scanForbiddenOwnKeys(value[i], `${currentPath}[${i}]`, errors, seen);
    }
    return;
  }

  const obj = value as Record<string, unknown>;
  for (const key of Object.getOwnPropertyNames(obj)) {
    const keyPath = currentPath ? `${currentPath}.${key}` : key;
    if (FORBIDDEN_TREE_KEYS.has(key)) {
      errors.push({
        path: keyPath,
        code: "FORBIDDEN_KEY",
        message: `prototype-pollution key "${key}" is forbidden in external payload`,
      });
      continue;
    }
    scanForbiddenOwnKeys(obj[key], keyPath, errors, seen);
  }
}

export function validateExternalStylePackPayload(
  rawJson: unknown,
): ExternalStylePackValidationResult {
  const parsed = parseRawPayload(rawJson);
  if (!parsed.ok) {
    return { ok: false, errors: Object.freeze([parsed.error]) };
  }

  const obj = parsed.obj;
  const errors: ExternalStylePackValidationErrorItem[] = [];

  scanForbiddenOwnKeys(obj, "", errors, new WeakSet<object>());

  if (obj.schemaVersion !== 1) {
    errors.push({
      path: "schemaVersion",
      code: "UNSUPPORTED_SCHEMA_VERSION",
      message: "schemaVersion must be 1",
    });
  }

  validateStylePackTokensAndMeta(obj, errors);

  const colors = obj.colors;
  if (!colors || typeof colors !== "object" || Array.isArray(colors)) {
    errors.push({
      path: "colors",
      code: "MISSING_FIELD",
      message: "colors.{light,dark} object required",
    });
  } else {
    const c = colors as Record<string, unknown>;
    errors.push(...validateResolvedStyleColors(c.light, "colors.light"));
    errors.push(...validateResolvedStyleColors(c.dark, "colors.dark"));
  }

  const slots = obj.slots;
  if (!slots || typeof slots !== "object" || Array.isArray(slots)) {
    errors.push({
      path: "slots",
      code: "MISSING_FIELD",
      message: "slots.{light,dark} object required",
    });
  } else {
    const s = slots as Record<string, unknown>;
    errors.push(...validateCompiledPackSurface(s.light, "slots.light"));
    errors.push(...validateCompiledPackSurface(s.dark, "slots.dark"));
  }

  if (errors.length > 0) {
    return { ok: false, errors: Object.freeze(errors) };
  }

  return {
    ok: true,
    payload: obj as unknown as ValidatedExternalStylePackPayload,
  };
}
