import type {
  ColorPresetImportError,
  ColorPresetImportResult,
  ColorScheme48,
  ColorScheme48Key,
  M3SchemeVariant,
  SavedCustomTheme,
  ThemeColorMode,
  ThemeSpec,
} from "./types";
import { generateM3ColorScheme48 } from "./m3Generator";

const MAX_PAYLOAD_UTF8_BYTES = 65536;
const MAX_JSON_DEPTH = 16;
const SCHEMA_VERSION_V1 = "mio.color.preset.v1";
const ID_RE = /^[a-z0-9][a-z0-9_-]{0,63}$/;
const HEX6_RE = /^#[0-9a-fA-F]{6}$/;
const CSS_OR_CTRL_INJECTION_RE =
  /[\x00-\x1f\x7f]|[;{}\\]|\/\*|\*\/|<|@import\b|(?:url|image-set|expression)\s*\(/i;

const FORBIDDEN_KEYS = new Set(["__proto__", "constructor", "prototype"]);
const VALID_VARIANTS = new Set<string>([
  "tonal_spot",
  "vibrant",
  "expressive",
  "fruit_salad",
  "rainbow",
  "monochrome",
  "neutral",
  "fidelity",
  "content",
]);
const VALID_COLOR_MODES = new Set<string>(["one", "two", "three"]);
const VALID_SPECS = new Set<string>(["spec2021", "spec2025", "fusion", "spec2026"]);
const SEED_ROOT_ALLOWED_KEYS = new Set<string>([
  "schemaVersion",
  "id",
  "name",
  "mode",
  "colorMode",
  "spec",
  "variant",
  "seeds",
  "contrastLevel",
]);
const FROZEN_ROOT_ALLOWED_KEYS = new Set<string>([
  "schemaVersion",
  "id",
  "name",
  "mode",
  "light",
  "dark",
]);

const SCHEME48_SLOTS: readonly ColorScheme48Key[] = Object.freeze([
  "primary", "onPrimary", "primaryContainer", "onPrimaryContainer", "inversePrimary",
  "secondary", "onSecondary", "secondaryContainer", "onSecondaryContainer",
  "tertiary", "onTertiary", "tertiaryContainer", "onTertiaryContainer",
  "background", "onBackground", "surface", "onSurface", "surfaceVariant", "onSurfaceVariant",
  "surfaceTint", "inverseSurface", "inverseOnSurface",
  "error", "onError", "errorContainer", "onErrorContainer",
  "outline", "outlineVariant", "scrim",
  "surfaceBright", "surfaceDim", "surfaceContainer", "surfaceContainerHigh",
  "surfaceContainerHighest", "surfaceContainerLow", "surfaceContainerLowest",
  "primaryFixed", "primaryFixedDim", "onPrimaryFixed", "onPrimaryFixedVariant",
  "secondaryFixed", "secondaryFixedDim", "onSecondaryFixed", "onSecondaryFixedVariant",
  "tertiaryFixed", "tertiaryFixedDim", "onTertiaryFixed", "onTertiaryFixedVariant",
]);
const SCHEME48_SLOT_SET = new Set<string>(SCHEME48_SLOTS);

function isPlainObject(v: unknown): v is Record<string, unknown> {
  return Boolean(v && typeof v === "object" && !Array.isArray(v));
}

function utf8ByteLength(str: string): number {
  return new TextEncoder().encode(str).length;
}

function isValidModeSpecPair(colorMode: ThemeColorMode, spec: ThemeSpec): boolean {
  if (colorMode === "one") return spec === "spec2021" || spec === "spec2025";
  if (colorMode === "two") return spec === "fusion" || spec === "spec2026";
  return spec === "fusion";
}

function expectedSeedCount(colorMode: ThemeColorMode): number {
  if (colorMode === "one") return 1;
  if (colorMode === "two") return 2;
  return 3;
}

function exceedsMaxJsonDepth(rawJson: string, maxDepth: number): boolean {
  let depth = 0;
  let inString = false;
  let escaped = false;
  for (let i = 0; i < rawJson.length; i++) {
    const ch = rawJson.charCodeAt(i);
    if (inString) {
      if (escaped) {
        escaped = false;
      } else if (ch === 92 /* \ */) {
        escaped = true;
      } else if (ch === 34 /* " */) {
        inString = false;
      }
      continue;
    }
    if (ch === 34 /* " */) {
      inString = true;
    } else if (ch === 123 /* { */ || ch === 91 /* [ */) {
      depth++;
      if (depth > maxDepth) return true;
    } else if (ch === 125 /* } */ || ch === 93 /* ] */) {
      if (depth > 0) depth--;
    }
  }
  return false;
}

function scanForbiddenOwnKeys(
  rootValue: unknown,
  errors: ColorPresetImportError[],
): boolean {
  const seen = new WeakSet<object>();
  const stack: Array<{ value: unknown; path: string; depth: number }> = [
    { value: rootValue, path: "", depth: 1 },
  ];

  while (stack.length > 0) {
    const frame = stack.pop()!;
    const { value, path: currentPath, depth } = frame;
    if (!value || typeof value !== "object") continue;
    if (depth > MAX_JSON_DEPTH) {
      errors.push({
        path: currentPath || "$",
        code: "INVALID_JSON",
        message: `JSON nesting depth exceeds maximum allowed depth (${MAX_JSON_DEPTH})`,
      });
      return true;
    }
    if (seen.has(value)) continue;
    seen.add(value);

    if (Array.isArray(value)) {
      for (let i = value.length - 1; i >= 0; i--) {
        stack.push({ value: value[i], path: `${currentPath}[${i}]`, depth: depth + 1 });
      }
      continue;
    }

    const obj = value as Record<string, unknown>;
    const keys = Object.getOwnPropertyNames(obj);
    for (let i = keys.length - 1; i >= 0; i--) {
      const key = keys[i];
      const keyPath = currentPath ? `${currentPath}.${key}` : key;
      if (FORBIDDEN_KEYS.has(key)) {
        errors.push({
          path: keyPath,
          code: "FORBIDDEN_KEY",
          message: `prototype-pollution key "${key}" is forbidden`,
        });
        continue;
      }
      stack.push({ value: obj[key], path: keyPath, depth: depth + 1 });
    }
  }
  return false;
}

function validateHexSlot(
  raw: unknown,
  path: string,
  errors: ColorPresetImportError[],
): string | null {
  if (typeof raw !== "string") {
    errors.push({ path, code: "INVALID_COLOR", message: "expected #RRGGBB string" });
    return null;
  }
  if (CSS_OR_CTRL_INJECTION_RE.test(raw)) {
    errors.push({ path, code: "CSS_INJECTION", message: "disallowed CSS/script/control characters" });
    return null;
  }
  if (!HEX6_RE.test(raw)) {
    errors.push({ path, code: "INVALID_COLOR", message: `invalid #RRGGBB color "${raw}"` });
    return null;
  }
  return raw.toUpperCase();
}

function validateFrozenSchemeObject(
  raw: unknown,
  path: string,
  errors: ColorPresetImportError[],
): ColorScheme48 | null {
  if (!isPlainObject(raw)) {
    errors.push({ path, code: "MISSING_SLOT", message: `${path} must be a 48-slot object` });
    return null;
  }
  for (const key of Object.getOwnPropertyNames(raw)) {
    if (FORBIDDEN_KEYS.has(key)) continue;
    if (!SCHEME48_SLOT_SET.has(key)) {
      errors.push({ path: `${path}.${key}`, code: "UNKNOWN_KEY", message: `unknown color slot "${key}"` });
    }
  }
  const out: Record<string, string> = {};
  let valid = true;
  for (const slot of SCHEME48_SLOTS) {
    if (!Object.prototype.hasOwnProperty.call(raw, slot)) {
      errors.push({ path: `${path}.${slot}`, code: "MISSING_SLOT", message: `missing required slot "${slot}"` });
      valid = false;
      continue;
    }
    const hex = validateHexSlot(raw[slot], `${path}.${slot}`, errors);
    if (hex === null) {
      valid = false;
    } else {
      out[slot] = hex;
    }
  }
  return valid ? Object.freeze(out as unknown as ColorScheme48) : null;
}

/**
 * L1 外部配色预设 JSON 导入唯一权威咽喉（`mio.color.preset.v1`）：
 * Fail-Closed 原子校验 + 同源 48 槽 MCU 烘焙，任何违规立即整包拒载、零部分解析、零静默补色。
 */
export function parseExternalColorPresetJson(rawJson: string): ColorPresetImportResult {
  if (typeof rawJson !== "string") {
    return {
      ok: false,
      errors: Object.freeze([{ path: "$", code: "INVALID_JSON", message: "payload must be a JSON string" }]),
    };
  }
  if (rawJson.length > MAX_PAYLOAD_UTF8_BYTES || utf8ByteLength(rawJson) > MAX_PAYLOAD_UTF8_BYTES) {
    return {
      ok: false,
      errors: Object.freeze([
        { path: "$", code: "PAYLOAD_TOO_LARGE", message: `payload exceeds ${MAX_PAYLOAD_UTF8_BYTES} UTF-8 bytes` },
      ]),
    };
  }

  if (exceedsMaxJsonDepth(rawJson, MAX_JSON_DEPTH)) {
    return {
      ok: false,
      errors: Object.freeze([
        { path: "$", code: "INVALID_JSON", message: `JSON nesting depth exceeds ${MAX_JSON_DEPTH}` },
      ]),
    };
  }

  let parsed: unknown;
  try {
    parsed = JSON.parse(rawJson);
  } catch (err) {
    return {
      ok: false,
      errors: Object.freeze([
        { path: "$", code: "INVALID_JSON", message: err instanceof Error ? err.message : "malformed JSON" },
      ]),
    };
  }

  if (!isPlainObject(parsed)) {
    return {
      ok: false,
      errors: Object.freeze([{ path: "$", code: "INVALID_JSON", message: "root JSON value must be an object" }]),
    };
  }

  const errors: ColorPresetImportError[] = [];
  if (scanForbiddenOwnKeys(parsed, errors)) {
    return { ok: false, errors: Object.freeze(errors) };
  }

  if (parsed.schemaVersion !== SCHEMA_VERSION_V1) {
    errors.push({
      path: "schemaVersion",
      code: "UNSUPPORTED_SCHEMA",
      message: `schemaVersion must be "${SCHEMA_VERSION_V1}"`,
    });
  }

  let cleanId = "";
  if (typeof parsed.id !== "string") {
    errors.push({ path: "id", code: "INVALID_ID", message: "id must be a string" });
  } else if (FORBIDDEN_KEYS.has(parsed.id)) {
    errors.push({ path: "id", code: "FORBIDDEN_KEY", message: `id "${parsed.id}" is a forbidden prototype key` });
  } else if (CSS_OR_CTRL_INJECTION_RE.test(parsed.id)) {
    errors.push({ path: "id", code: "CSS_INJECTION", message: "id contains disallowed characters" });
  } else if (!ID_RE.test(parsed.id)) {
    errors.push({ path: "id", code: "INVALID_ID", message: "id must match ^[a-z0-9][a-z0-9_-]{0,63}$" });
  } else {
    cleanId = parsed.id;
  }

  let cleanName = "";
  if (typeof parsed.name !== "string") {
    errors.push({ path: "name", code: "INVALID_NAME", message: "name must be a string" });
  } else if (CSS_OR_CTRL_INJECTION_RE.test(parsed.name)) {
    errors.push({ path: "name", code: "CSS_INJECTION", message: "name contains disallowed CSS/script/control characters" });
  } else {
    const trimmed = parsed.name.trim();
    if (trimmed.length < 1 || trimmed.length > 64) {
      errors.push({ path: "name", code: "INVALID_NAME", message: "trimmed name length must be 1..64" });
    } else {
      cleanName = trimmed;
    }
  }

  const mode = parsed.mode;
  if (mode !== "seed" && mode !== "frozen") {
    errors.push({ path: "mode", code: "INVALID_MODE", message: 'mode must be "seed" or "frozen"' });
    return { ok: false, errors: Object.freeze(errors) };
  }

  const allowedRootKeys = mode === "seed" ? SEED_ROOT_ALLOWED_KEYS : FROZEN_ROOT_ALLOWED_KEYS;
  for (const key of Object.getOwnPropertyNames(parsed)) {
    if (FORBIDDEN_KEYS.has(key)) continue;
    if (!allowedRootKeys.has(key)) {
      errors.push({ path: key, code: "UNKNOWN_KEY", message: `unknown root key "${key}"` });
    }
  }

  if (mode === "seed") {
    const colorModeRaw = parsed.colorMode;
    const specRaw = parsed.spec;
    const variantRaw = parsed.variant;
    const contrastRaw = parsed.contrastLevel;
    const seedsRaw = parsed.seeds;

    const validColorMode = typeof colorModeRaw === "string" && VALID_COLOR_MODES.has(colorModeRaw);
    const validSpec = typeof specRaw === "string" && VALID_SPECS.has(specRaw);
    if (!validColorMode) {
      errors.push({ path: "colorMode", code: "INVALID_MODE", message: 'colorMode must be "one"|"two"|"three"' });
    }
    if (!validSpec) {
      errors.push({ path: "spec", code: "INVALID_MODE", message: 'spec must be "spec2021"|"spec2025"|"fusion"|"spec2026"' });
    }
    if (validColorMode && validSpec && !isValidModeSpecPair(colorModeRaw as ThemeColorMode, specRaw as ThemeSpec)) {
      errors.push({
        path: "spec",
        code: "INVALID_MODE",
        message: `unsupported (colorMode="${colorModeRaw}", spec="${specRaw}") combination`,
      });
    }

    if (typeof variantRaw !== "string" || !VALID_VARIANTS.has(variantRaw)) {
      errors.push({ path: "variant", code: "INVALID_MODE", message: "invalid MCU variant" });
    }

    if (typeof contrastRaw !== "number" || !Number.isFinite(contrastRaw) || contrastRaw < -1.0 || contrastRaw > 1.0) {
      errors.push({ path: "contrastLevel", code: "OUT_OF_RANGE", message: "contrastLevel must be finite in [-1.0, 1.0]" });
    }

    const cleanSeeds: string[] = [];
    if (!Array.isArray(seedsRaw)) {
      errors.push({ path: "seeds", code: "INVALID_MODE", message: "seeds must be an array of #RRGGBB hex strings" });
    } else {
      if (validColorMode && seedsRaw.length !== expectedSeedCount(colorModeRaw as ThemeColorMode)) {
        errors.push({
          path: "seeds",
          code: "OUT_OF_RANGE",
          message: `colorMode "${colorModeRaw}" requires exactly ${expectedSeedCount(colorModeRaw as ThemeColorMode)} seeds`,
        });
      }
      for (let i = 0; i < seedsRaw.length; i++) {
        const hex = validateHexSlot(seedsRaw[i], `seeds[${i}]`, errors);
        if (hex !== null) cleanSeeds.push(hex);
      }
    }

    if (errors.length > 0) {
      return { ok: false, errors: Object.freeze(errors) };
    }

    const colorMode = colorModeRaw as ThemeColorMode;
    const spec = specRaw as ThemeSpec;
    const variant = variantRaw as M3SchemeVariant;
    const contrastLevel = contrastRaw as number;
    const frozenSeeds = Object.freeze([...cleanSeeds]);

    const lightScheme = generateM3ColorScheme48({
      colorMode, spec, variant, seeds: frozenSeeds, contrastLevel, isDark: false,
    });
    const darkScheme = generateM3ColorScheme48({
      colorMode, spec, variant, seeds: frozenSeeds, contrastLevel, isDark: true,
    });

    return {
      ok: true,
      theme: Object.freeze({
        id: cleanId,
        name: cleanName,
        seedHex: frozenSeeds[0],
        colorMode,
        spec,
        variant,
        seeds: frozenSeeds,
        contrastLevel,
        lightScheme,
        darkScheme,
      }),
    };
  }

  // mode === "frozen"
  const lightScheme = validateFrozenSchemeObject(parsed.light, "light", errors);
  const darkScheme = validateFrozenSchemeObject(parsed.dark, "dark", errors);
  if (errors.length > 0 || !lightScheme || !darkScheme) {
    return { ok: false, errors: Object.freeze(errors) };
  }

  return {
    ok: true,
    theme: Object.freeze({
      id: cleanId,
      name: cleanName,
      seedHex: lightScheme.primary,
      colorMode: "one",
      spec: "spec2025",
      variant: "tonal_spot",
      seeds: Object.freeze([lightScheme.primary]),
      contrastLevel: 0.0,
      lightScheme,
      darkScheme,
    }),
  };
}

/** 烘焙并构造完整 48 槽冻结 `SavedCustomTheme`（新建/编辑自定义配色与旧存档升格共用）。 */
export function bakeCustomTheme(params: {
  readonly id: string;
  readonly name: string;
  readonly seedHex: string;
  readonly variant: M3SchemeVariant;
  readonly colorMode?: ThemeColorMode;
  readonly spec?: ThemeSpec;
  readonly seeds?: readonly string[];
  readonly contrastLevel?: number;
}): SavedCustomTheme {
  const colorMode: ThemeColorMode = params.colorMode ?? "one";
  const spec: ThemeSpec = params.spec ?? "spec2021";
  const variant: M3SchemeVariant = VALID_VARIANTS.has(params.variant) ? params.variant : "tonal_spot";
  const contrastLevel =
    typeof params.contrastLevel === "number" &&
    Number.isFinite(params.contrastLevel) &&
    params.contrastLevel >= -1.0 &&
    params.contrastLevel <= 1.0
      ? params.contrastLevel
      : 0.0;
  const rawSeeds = params.seeds && params.seeds.length > 0 ? params.seeds : [params.seedHex];
  const seeds = Object.freeze(rawSeeds.map((s) => s.trim().toUpperCase()));
  const lightScheme = generateM3ColorScheme48({
    colorMode, spec, variant, seeds, contrastLevel, isDark: false,
  });
  const darkScheme = generateM3ColorScheme48({
    colorMode, spec, variant, seeds, contrastLevel, isDark: true,
  });
  return Object.freeze({
    id: params.id,
    name: params.name.trim() || seeds[0],
    seedHex: seeds[0],
    colorMode,
    spec,
    variant,
    seeds,
    contrastLevel,
    lightScheme,
    darkScheme,
  });
}

function isValidScheme48Record(raw: unknown): raw is ColorScheme48 {
  if (!isPlainObject(raw)) return false;
  for (const slot of SCHEME48_SLOTS) {
    const v = raw[slot];
    if (typeof v !== "string" || !HEX6_RE.test(v)) return false;
  }
  return true;
}

/**
 * 纯函数无损升格旧版 `localStorage` 自定义配色存档：
 * - 新格式（含完整 48+48 `lightScheme`/`darkScheme`）直接清洗校验后返回；
 * - 旧格式 `{ id, name, seedHex, variant }` 幂等烘焙出完整 48 槽明暗方案。
 */
export function upgradeLegacySavedCustomTheme(raw: unknown): SavedCustomTheme | null {
  if (!isPlainObject(raw)) return null;
  if (typeof raw.id !== "string" || raw.id.trim().length === 0) return null;
  if (typeof raw.name !== "string") return null;

  const variant: M3SchemeVariant =
    typeof raw.variant === "string" && VALID_VARIANTS.has(raw.variant)
      ? (raw.variant as M3SchemeVariant)
      : "tonal_spot";
  const colorMode: ThemeColorMode =
    typeof raw.colorMode === "string" && VALID_COLOR_MODES.has(raw.colorMode)
      ? (raw.colorMode as ThemeColorMode)
      : "one";
  const spec: ThemeSpec =
    typeof raw.spec === "string" &&
    VALID_SPECS.has(raw.spec) &&
    isValidModeSpecPair(colorMode, raw.spec as ThemeSpec)
      ? (raw.spec as ThemeSpec)
      : colorMode === "one"
        ? "spec2021"
        : "fusion";
  const contrastLevel =
    typeof raw.contrastLevel === "number" &&
    Number.isFinite(raw.contrastLevel) &&
    raw.contrastLevel >= -1.0 &&
    raw.contrastLevel <= 1.0
      ? raw.contrastLevel
      : 0.0;

  if (isValidScheme48Record(raw.lightScheme) && isValidScheme48Record(raw.darkScheme)) {
    const lightObj: Record<string, string> = {};
    const darkObj: Record<string, string> = {};
    for (const slot of SCHEME48_SLOTS) {
      lightObj[slot] = raw.lightScheme[slot].toUpperCase();
      darkObj[slot] = raw.darkScheme[slot].toUpperCase();
    }
    const cleanLight = Object.freeze(lightObj as unknown as ColorScheme48);
    const cleanDark = Object.freeze(darkObj as unknown as ColorScheme48);
    const seedHex =
      typeof raw.seedHex === "string" && HEX6_RE.test(raw.seedHex.trim())
        ? raw.seedHex.trim().toUpperCase()
        : cleanLight.primary;
    const rawSeeds = Array.isArray(raw.seeds)
      ? raw.seeds
          .filter((s): s is string => typeof s === "string" && HEX6_RE.test(s.trim()))
          .map((s) => s.trim().toUpperCase())
      : [];
    const seeds = Object.freeze(rawSeeds.length > 0 ? rawSeeds : [seedHex]);
    return Object.freeze({
      id: raw.id,
      name: raw.name.trim() || seedHex,
      seedHex,
      colorMode,
      spec,
      variant,
      seeds,
      contrastLevel,
      lightScheme: cleanLight,
      darkScheme: cleanDark,
    });
  }

  // 老格式 { id, name, seedHex, variant }：自动烘焙冻结 48 槽
  if (typeof raw.seedHex !== "string" || !HEX6_RE.test(raw.seedHex.trim())) return null;
  return bakeCustomTheme({
    id: raw.id,
    name: raw.name,
    seedHex: raw.seedHex.trim().toUpperCase(),
    variant,
    colorMode: "one",
    spec: "spec2021",
    contrastLevel: 0.0,
  });
}
