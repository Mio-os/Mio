import {
  APP_TEXT_COLOR_KEYS,
  CODE_HIGHLIGHT_KEYS,
  COLOR_SCHEME_48_KEYS,
  EXTEND_COLOR_KEYS,
  INK_SLOTS,
  type BaseFlowColors,
} from "./colorCatalog";
import type { ResolvedStyleColors } from "./stylePack";

export interface StyleColorValidationIssue {
  readonly path: string;
  readonly code: string;
  readonly message: string;
}

const PURE_HEX_COLOR_RE = /^#[0-9a-fA-F]{6}$/;

type ScalarShellColorKey = Exclude<
  keyof ResolvedStyleColors,
  "colorScheme" | "textColors" | "extendColors" | "codeHighlight" | "flow" | "ink" | "packVars"
>;

const REQUIRED_SCALAR_COLOR_KEY_MAP: Readonly<Record<ScalarShellColorKey, true>> = Object.freeze({
  bg: true, surface: true, surfaceLow: true, surfaceContainer: true, surfaceElevated: true,
  border: true, outline: true, text: true, textMuted: true,
  accent: true, accentFg: true, accentSoft: true, accentSoftFg: true,
  userBubble: true, userBubbleFg: true, assistantBubble: true,
  danger: true, dangerFg: true, dangerSoft: true, success: true,
  scrim: true, ambientGradientScrim: true, ambientImageScrim: true,
  switchThumb: true, swatchRing: true, swatchInkFg: true, previewScrim: true, folderTrough: true,
});

export const REQUIRED_SCALAR_COLOR_KEYS: readonly ScalarShellColorKey[] = Object.freeze(
  Object.keys(REQUIRED_SCALAR_COLOR_KEY_MAP) as ScalarShellColorKey[],
);

const REQUIRED_FLOW_COLOR_KEY_MAP: Readonly<Record<keyof BaseFlowColors, true>> = Object.freeze({
  active: true,
  wait: true,
  thinking: true,
  subagent: true,
  pinGlow: true,
});

export const REQUIRED_FLOW_COLOR_KEYS: readonly (keyof BaseFlowColors)[] = Object.freeze(
  Object.keys(REQUIRED_FLOW_COLOR_KEY_MAP) as (keyof BaseFlowColors)[],
);

function isPlainObject(v: unknown): v is Record<string, unknown> {
  return Boolean(v && typeof v === "object" && !Array.isArray(v));
}

/** 校验 `ResolvedStyleColors` 全部 148 个权威槽位 + 28 项桌面壳语义字段 + `packVars`。 */
export function validateResolvedStyleColors148(
  colors: unknown,
  pathPrefix: string,
  isSafeCss: (v: unknown) => v is string,
  validatePackVars: (
    pins: unknown,
    path: string,
    issues: StyleColorValidationIssue[],
  ) => void,
): readonly StyleColorValidationIssue[] {
  const issues: StyleColorValidationIssue[] = [];
  if (!isPlainObject(colors)) {
    return [{ path: pathPrefix, code: "INVALID_TYPE", message: "must be an object" }];
  }

  const pushSafeCss = (value: unknown, path: string) => {
    if (!isSafeCss(value)) {
      issues.push({ path, code: "UNSAFE_CSS_VALUE", message: "must be a non-empty safe CSS value" });
    }
  };

  const pushPureHex = (value: unknown, path: string) => {
    if (typeof value !== "string" || !PURE_HEX_COLOR_RE.test(value.trim())) {
      issues.push({ path, code: "INVALID_COLOR", message: "must be a pure #RRGGBB hex color" });
    }
  };

  // 1. 48 槽 M3 ColorScheme48
  if (!isPlainObject(colors.colorScheme)) {
    issues.push({ path: `${pathPrefix}.colorScheme`, code: "MISSING_FIELD", message: "48-slot colorScheme required" });
  } else {
    for (const key of COLOR_SCHEME_48_KEYS) {
      pushPureHex(colors.colorScheme[key], `${pathPrefix}.colorScheme.${key}`);
    }
  }

  // 2. 8 槽 AppTextColors
  if (!isPlainObject(colors.textColors)) {
    issues.push({ path: `${pathPrefix}.textColors`, code: "MISSING_FIELD", message: "8-slot textColors required" });
  } else {
    for (const key of APP_TEXT_COLOR_KEYS) {
      pushSafeCss(colors.textColors[key], `${pathPrefix}.textColors.${key}`);
    }
  }

  // 3. 68 槽 ExtendColors
  if (!isPlainObject(colors.extendColors)) {
    issues.push({ path: `${pathPrefix}.extendColors`, code: "MISSING_FIELD", message: "68-slot extendColors required" });
  } else {
    for (const key of EXTEND_COLOR_KEYS) {
      pushPureHex(colors.extendColors[key], `${pathPrefix}.extendColors.${key}`);
    }
  }

  // 4. 15 槽 CodeHighlightColors
  if (!isPlainObject(colors.codeHighlight)) {
    issues.push({ path: `${pathPrefix}.codeHighlight`, code: "MISSING_FIELD", message: "15-slot codeHighlight required" });
  } else {
    for (const key of CODE_HIGHLIGHT_KEYS) {
      pushPureHex(colors.codeHighlight[key], `${pathPrefix}.codeHighlight.${key}`);
    }
  }

  // 5. 5 槽纯色 BaseFlowColors（含纯色 pinGlow，禁止混入 CSS 阴影串）
  if (!isPlainObject(colors.flow)) {
    issues.push({ path: `${pathPrefix}.flow`, code: "MISSING_FIELD", message: "5-slot pure flow color table required" });
  } else {
    for (const key of REQUIRED_FLOW_COLOR_KEYS) {
      pushPureHex(colors.flow[key], `${pathPrefix}.flow.${key}`);
    }
  }

  // 6. 4 槽 Ink
  if (!isPlainObject(colors.ink)) {
    issues.push({ path: `${pathPrefix}.ink`, code: "MISSING_FIELD", message: "4-slot ink map required" });
  } else {
    for (const slot of INK_SLOTS) {
      const fill = colors.ink[slot];
      const slotPath = `${pathPrefix}.ink.${slot}`;
      if (!isPlainObject(fill)) {
        issues.push({ path: slotPath, code: "MISSING_FIELD", message: "ink fill required" });
        continue;
      }
      if (fill.kind === "solid") {
        pushSafeCss(fill.color, `${slotPath}.color`);
      } else if (fill.kind === "gradient") {
        pushSafeCss(fill.css, `${slotPath}.css`);
        pushSafeCss(fill.fallback, `${slotPath}.fallback`);
      } else {
        issues.push({ path: `${slotPath}.kind`, code: "INVALID_ENUM", message: 'must be "solid" or "gradient"' });
      }
    }
  }

  // 桌面壳 28 项语义投影 + packVars
  for (const key of REQUIRED_SCALAR_COLOR_KEYS) {
    pushSafeCss(colors[key], `${pathPrefix}.${key}`);
  }

  if (colors.packVars === undefined) {
    issues.push({ path: `${pathPrefix}.packVars`, code: "MISSING_FIELD", message: "packVars map required" });
  } else {
    validatePackVars(colors.packVars, `${pathPrefix}.packVars`, issues);
  }

  return issues;
}
