import { REQUIRED_STYLE_PACK_CSS_PIN_KEYS } from "./stylePack";
import type { StylePackValidationIssue } from "./stylePackValidation";

type PinMapValidator = (
  pins: unknown,
  path: string,
  keyPattern: RegExp,
  issues: StylePackValidationIssue[],
) => void;

function isPlainObject(v: unknown): v is Record<string, unknown> {
  return Boolean(v && typeof v === "object" && !Array.isArray(v));
}

function hasOwnPin(map: Record<string, unknown>, key: string): boolean {
  return Object.prototype.hasOwnProperty.call(map, key) && typeof map[key] === "string";
}

/**
 * Fail-Closed 校验 `StylePack.{controlPins, lightPins, darkPins}` 必填性与 121 项 CSS 引脚明暗双态满额覆盖：
 * - 3 张引脚表均必须为非 `undefined` 普通对象，且所有键名与 CSS 值通过安全校验；
 * - `controlPins ∪ lightPins` 与 `controlPins ∪ darkPins` 必须各自 100% 覆盖 `REQUIRED_STYLE_PACK_CSS_PIN_KEYS` 全部 121 键。
 */
export function validateRequiredStylePackPinMaps(
  raw: Record<string, unknown>,
  keyPattern: RegExp,
  validatePinMapFn: PinMapValidator,
  issues: StylePackValidationIssue[],
): void {
  const fields = ["controlPins", "lightPins", "darkPins"] as const;
  let allPlain = true;

  for (const field of fields) {
    const map = raw[field];
    if (map === undefined) {
      issues.push({
        path: field,
        code: "MISSING_FIELD",
        message: `${field} map is required`,
      });
      allPlain = false;
      continue;
    }
    if (!isPlainObject(map)) {
      allPlain = false;
    }
    validatePinMapFn(map, field, keyPattern, issues);
  }

  if (!allPlain) return;

  const controlPins = raw.controlPins as Record<string, unknown>;
  const lightPins = raw.lightPins as Record<string, unknown>;
  const darkPins = raw.darkPins as Record<string, unknown>;

  for (const key of REQUIRED_STYLE_PACK_CSS_PIN_KEYS) {
    const inControl = hasOwnPin(controlPins, key);
    if (!inControl && !hasOwnPin(lightPins, key)) {
      issues.push({
        path: `lightPins.${key}`,
        code: "MISSING_PIN",
        message: `missing required CSS pin "${key}" in light mode (controlPins ∪ lightPins)`,
      });
    }
    if (!inControl && !hasOwnPin(darkPins, key)) {
      issues.push({
        path: `darkPins.${key}`,
        code: "MISSING_PIN",
        message: `missing required CSS pin "${key}" in dark mode (controlPins ∪ darkPins)`,
      });
    }
  }
}
