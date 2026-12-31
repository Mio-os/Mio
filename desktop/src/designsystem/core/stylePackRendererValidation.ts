import { APP_ICON_KEYS, type AppIconKey } from "../icons/appIconKeys";
import {
  STYLE_PACK_CONTROL_KEYS,
  type StylePackChatStage,
  type StylePackChrome,
} from "./stylePack";
import { STYLE_PACK_COMPOSITE_KEYS } from "./stylePackComposites";
import type { StylePackValidationIssue } from "./stylePackValidation";

const VALID_CHROME_KEYS = [
  "DesktopShell",
  "MobileShell",
  "LockscreenShell",
  "WindowControls",
] as const satisfies readonly (keyof StylePackChrome)[];

const VALID_CHAT_STAGE_KEYS = [
  "MessageFrame",
  "ComposerChrome",
  "ChatSidebarFrame",
  "TurnProcessChrome",
] as const satisfies readonly (keyof StylePackChatStage)[];

type AssertAllChromeKeys = Exclude<
  keyof StylePackChrome,
  (typeof VALID_CHROME_KEYS)[number]
> extends never
  ? true
  : never;
type AssertAllChatStageKeys = Exclude<
  keyof StylePackChatStage,
  (typeof VALID_CHAT_STAGE_KEYS)[number]
> extends never
  ? true
  : never;
type AssertAllIconKeys = Exclude<AppIconKey, (typeof APP_ICON_KEYS)[number]> extends never
  ? true
  : never;
const _ASSERT_ALL_RENDERER_KEYS: [
  AssertAllChromeKeys,
  AssertAllChatStageKeys,
  AssertAllIconKeys,
] = [true, true, true];
void _ASSERT_ALL_RENDERER_KEYS;

const VALID_CONTROL_KEY_SET = new Set<string>(STYLE_PACK_CONTROL_KEYS);
const VALID_COMPOSITE_KEY_SET = new Set<string>(STYLE_PACK_COMPOSITE_KEYS);
const VALID_CHROME_KEY_SET = new Set<string>(VALID_CHROME_KEYS);
const VALID_CHAT_STAGE_KEY_SET = new Set<string>(VALID_CHAT_STAGE_KEYS);
const VALID_ICON_KEY_SET = new Set<string>(APP_ICON_KEYS);

const REACT_MEMO_TYPE = Symbol.for("react.memo");
const REACT_FORWARD_REF_TYPE = Symbol.for("react.forward_ref");
const MAX_REACT_COMPONENT_DEPTH = 4;

type RendererMapField = "controls" | "composites" | "chrome" | "chatStage" | "iconPack";

function isPlainObject(v: unknown): v is Record<string, unknown> {
  return Boolean(v && typeof v === "object" && !Array.isArray(v));
}

/** 递归校验 React 组件引用（兼容函数、`React.memo` 与 `React.forwardRef`，带最大深度 4 护栏防循环伪造栈溢出）。 */
export function isValidReactComponent(v: unknown, depth = 0): boolean {
  if (depth > MAX_REACT_COMPONENT_DEPTH) return false;
  if (typeof v === "function") return true;
  if (!isPlainObject(v)) return false;
  const tag = v.$$typeof;
  if (tag === REACT_MEMO_TYPE) {
    return isValidReactComponent(v.type, depth + 1);
  }
  if (tag === REACT_FORWARD_REF_TYPE) {
    return typeof v.render === "function";
  }
  return false;
}

function validateRendererMap(
  rawMap: unknown,
  fieldName: RendererMapField,
  requiredKeys: readonly string[],
  allowedKeys: ReadonlySet<string>,
  issues: StylePackValidationIssue[],
): void {
  if (rawMap === undefined) {
    issues.push({
      path: fieldName,
      code: "MISSING_FIELD",
      message: `${fieldName} map is required`,
    });
    return;
  }
  if (!isPlainObject(rawMap)) {
    issues.push({
      path: fieldName,
      code: "INVALID_TYPE",
      message: `${fieldName} must be a plain object`,
    });
    return;
  }

  for (const key of Object.keys(rawMap)) {
    const entryPath = `${fieldName}.${key}`;
    if (!allowedKeys.has(key)) {
      issues.push({
        path: entryPath,
        code: "UNKNOWN_RENDERER_KEY",
        message: `unknown ${fieldName} slot "${key}"`,
      });
    }
  }

  for (const key of requiredKeys) {
    const entryPath = `${fieldName}.${key}`;
    const hasOwn = Object.prototype.hasOwnProperty.call(rawMap, key);
    const renderer = hasOwn ? rawMap[key] : undefined;
    if (renderer === undefined) {
      issues.push({
        path: entryPath,
        code: "MISSING_RENDERER",
        message: `missing required ${fieldName} slot "${key}"`,
      });
    } else if (!isValidReactComponent(renderer)) {
      issues.push({
        path: entryPath,
        code: "INVALID_RENDERER",
        message: `${entryPath} must be a React component`,
      });
    }
  }
}

/**
 * Fail-Closed 校验 `StylePack.{controls, composites, chrome, chatStage, iconPack}` 全部 5 组必填渲染器表：
 * 要求 5 组表全部非空且 100% 键满额（19+15+4+4+106 = 148 槽），拒绝缺失槽位、未知键名与非法非组件值。
 */
export function validateStylePackRenderers(
  raw: Record<string, unknown>,
  issues: StylePackValidationIssue[],
): void {
  validateRendererMap(raw.controls, "controls", STYLE_PACK_CONTROL_KEYS, VALID_CONTROL_KEY_SET, issues);
  validateRendererMap(raw.composites, "composites", STYLE_PACK_COMPOSITE_KEYS, VALID_COMPOSITE_KEY_SET, issues);
  validateRendererMap(raw.chrome, "chrome", VALID_CHROME_KEYS, VALID_CHROME_KEY_SET, issues);
  validateRendererMap(raw.chatStage, "chatStage", VALID_CHAT_STAGE_KEYS, VALID_CHAT_STAGE_KEY_SET, issues);
  validateRendererMap(raw.iconPack, "iconPack", APP_ICON_KEYS, VALID_ICON_KEY_SET, issues);
}
