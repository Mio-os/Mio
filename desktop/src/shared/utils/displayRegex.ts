import type { RegexPlacement, RegexScript } from "@/api/configTypes";
import type { ChatMessage, ChatMessagePart } from "@/api/types";

/** 全局未分组显示正则的统一逻辑分组标识（与 Rust `mio_model::UNGROUPED_REGEX_GROUP_ID` / Kotlin `UNGROUPED_REGEX_GROUP_ID` 1:1 对齐）。 */
export const UNGROUPED_REGEX_GROUP_ID = "__UNGROUPED__";

const VALID_REGEX_FLAGS = new Set(["g", "i", "m", "s", "u"]);
const REPLACEMENT_TOKEN_RE = /\$\$|\$&|\$(\d+)|\$<([^>]+)>|\{\{match\}\}/gi;
const MAX_COMPILED_CACHE = 256;
const MAX_INPUT_CHARS = 256_000;
const MAX_OUTPUT_CHARS = 512_000;
const MAX_QUARANTINED_SCRIPTS = 256;

export const DISPLAY_REGEX_SLOW_THRESHOLD_MS = 50;
const DISPLAY_REGEX_CONSECUTIVE_SLOW_MS = 16;
const DISPLAY_REGEX_CONSECUTIVE_SLOW_LIMIT = 3;

const compiledCache = new Map<string, RegExp | null>();
const quarantinedScripts = new Set<string>();
const slowRunStreaks = new Map<string, number>();
let quarantineVersion = 0;

function makeQuarantineKey(script: Pick<RegexScript, "id" | "findRegex">): string {
  return `${script.id}\0${script.findRegex}`;
}

export function isDisplayRegexQuarantined(script: Pick<RegexScript, "id" | "findRegex">): boolean {
  return quarantinedScripts.has(makeQuarantineKey(script));
}

export function resetDisplayRegexQuarantine(): void {
  if (quarantinedScripts.size > 0) {
    quarantinedScripts.clear();
    quarantineVersion += 1;
  }
  slowRunStreaks.clear();
}

function quarantineScript(
  script: Pick<RegexScript, "id" | "name" | "findRegex">,
  key: string,
  reason: string,
): void {
  if (!quarantinedScripts.has(key)) {
    if (quarantinedScripts.size >= MAX_QUARANTINED_SCRIPTS) {
      const oldest = quarantinedScripts.values().next().value;
      if (oldest !== undefined) quarantinedScripts.delete(oldest);
    }
    quarantinedScripts.add(key);
    quarantineVersion += 1;
  }
  slowRunStreaks.delete(key);
  console.warn(
    `[displayRegex] 规则「${script.name || script.id}」(${script.id})${reason}，已在本会话内熔断隔离`,
  );
}

function recordScriptTimingAndCheckQuarantine(
  script: Pick<RegexScript, "id" | "name" | "findRegex">,
  key: string,
  elapsedMs: number,
): boolean {
  if (elapsedMs > DISPLAY_REGEX_SLOW_THRESHOLD_MS) {
    quarantineScript(
      script,
      key,
      `单次耗时 ${elapsedMs.toFixed(1)}ms 超过 ${DISPLAY_REGEX_SLOW_THRESHOLD_MS}ms 阈值`,
    );
    return true;
  }
  if (elapsedMs > DISPLAY_REGEX_CONSECUTIVE_SLOW_MS) {
    const streak = (slowRunStreaks.get(key) ?? 0) + 1;
    if (streak >= DISPLAY_REGEX_CONSECUTIVE_SLOW_LIMIT) {
      quarantineScript(
        script,
        key,
        `连续 ${streak} 次耗时超过 ${DISPLAY_REGEX_CONSECUTIVE_SLOW_MS}ms（最近 ${elapsedMs.toFixed(1)}ms）`,
      );
      return true;
    }
    slowRunStreaks.set(key, streak);
    return false;
  }
  slowRunStreaks.delete(key);
  return false;
}

function compareIds(a: string, b: string): number {
  return a < b ? -1 : a > b ? 1 : 0;
}

/** 按 `(sortOrder, id)` 确定性升序排列显示正则脚本（不修改原数组）。 */
export function sortDisplayRegexScripts(scripts: readonly RegexScript[]): RegexScript[] {
  return [...scripts].sort((a, b) => {
    const orderDiff = (a.sortOrder ?? 0) - (b.sortOrder ?? 0);
    return orderDiff !== 0 ? orderDiff : compareIds(a.id, b.id);
  });
}

export interface DisplayRegexSelectionContext {
  regexEnabled?: boolean | null;
  regexGroupIds?: readonly string[] | null;
  assistantId?: string | null;
}

/**
 * 1:1 对齐安卓 `ChatDisplayScripts.kt`：
 * - `regexEnabled === false` 时直接返回空列表；
 * - 助手私有脚本（`ownerAssistantId === activeAssistantId`）在挂载该助手时自动生效；
 * - 全局命名分组仅在 `regexGroupIds` 含其 `groupId` 时生效；
 * - 全局未分组脚本（`groupId == null/""`）仅在 `regexGroupIds` 含 `UNGROUPED_REGEX_GROUP_ID` 时生效；
 * - 禁用脚本跳过，去重后按 `(sortOrder, id)` 确定性排序。
 */
export function selectActiveDisplayRegexScripts(
  scripts: readonly RegexScript[],
  ctx: DisplayRegexSelectionContext,
): RegexScript[] {
  if (ctx.regexEnabled === false || scripts.length === 0) {
    return [];
  }
  const selectedGroups = new Set<string>();
  for (const rawId of ctx.regexGroupIds ?? []) {
    const trimmed = rawId.trim();
    if (trimmed) selectedGroups.add(trimmed);
  }
  const includeUngrouped = selectedGroups.has(UNGROUPED_REGEX_GROUP_ID);
  const activeAssistantId = ctx.assistantId?.trim() || null;

  const seen = new Set<string>();
  const matched: RegexScript[] = [];
  for (const script of scripts) {
    if (!script || script.disabled || seen.has(script.id)) continue;
    const owner = script.ownerAssistantId?.trim() || null;
    const gid = script.groupId?.trim() || null;
    const allowed = owner
      ? activeAssistantId !== null && owner === activeAssistantId
      : gid
        ? selectedGroups.has(gid)
        : includeUngrouped;
    if (!allowed) continue;
    seen.add(script.id);
    matched.push(script);
  }
  return sortDisplayRegexScripts(matched);
}

function parseSlashRegexLiteral(raw: string): { body: string; flags: string } | null {
  if (!raw.startsWith("/")) return null;
  const lastSlash = raw.lastIndexOf("/");
  if (lastSlash <= 0) return null;
  const flags = raw.slice(lastSlash + 1);
  if (!/^[a-zA-Z]*$/.test(flags)) return null;
  return { body: raw.slice(1, lastSlash), flags };
}

function areRegexFlagsValid(flags: string): boolean {
  const seen = new Set<string>();
  for (const ch of flags) {
    if (!VALID_REGEX_FLAGS.has(ch) || seen.has(ch)) return false;
    seen.add(ch);
  }
  return true;
}

/**
 * 解析 `/pattern/flags` 或裸正则模式（与 Rust `regex_engine.rs` / Kotlin `RegexEngine.kt` 语义一致）：
 * 非法语法或不支持的标志返回 `null`，永不抛异常中断聊天渲染。
 */
export function parseDisplayRegex(raw: string): RegExp | null {
  if (!raw || !raw.trim()) return null;
  if (compiledCache.has(raw)) {
    return compiledCache.get(raw) ?? null;
  }

  let compiled: RegExp | null = null;
  const literal = parseSlashRegexLiteral(raw);
  if (literal) {
    if (literal.body && areRegexFlagsValid(literal.flags)) {
      try {
        compiled = new RegExp(literal.body, literal.flags);
      } catch {
        compiled = null;
      }
    }
    cacheCompiled(raw, compiled);
    return compiled;
  }

  try {
    compiled = new RegExp(raw);
  } catch {
    compiled = null;
  }
  cacheCompiled(raw, compiled);
  return compiled;
}

function cacheCompiled(raw: string, compiled: RegExp | null) {
  if (compiledCache.size >= MAX_COMPILED_CACHE) {
    const oldest = compiledCache.keys().next().value;
    if (oldest !== undefined) compiledCache.delete(oldest);
  }
  compiledCache.set(raw, compiled);
}

/** 显示语境过滤（1:1 对齐 `DisplayRegexTransformer.displayApplies`，最新消息 `depth = 0`）。 */
export function displayScriptApplies(
  script: RegexScript,
  placement: RegexPlacement,
  depth: number,
): boolean {
  if (script.disabled) return false;
  if (!Array.isArray(script.placement) || !script.placement.includes(placement)) return false;
  if (script.minDepth != null && script.minDepth >= 0 && depth < script.minDepth) return false;
  if (script.maxDepth != null && script.maxDepth >= 0 && depth > script.maxDepth) return false;
  return true;
}

function applyTrimStrings(raw: string, trimStrings: readonly string[] | undefined): string {
  if (!raw || !trimStrings || trimStrings.length === 0) return raw;
  let out = raw;
  for (const needle of trimStrings) {
    if (needle) {
      out = out.split(needle).join("");
    }
  }
  return out;
}

function buildReplacement(
  template: string,
  matchArgs: unknown[],
  trimStrings: readonly string[] | undefined,
): string {
  const lastArg = matchArgs[matchArgs.length - 1];
  const hasNamed =
    typeof lastArg === "object" && lastArg !== null && !Array.isArray(lastArg);
  const namedGroups = hasNamed ? (lastArg as Record<string, string | undefined>) : undefined;
  const captureLimit = hasNamed ? matchArgs.length - 3 : matchArgs.length - 2;

  return template.replace(
    REPLACEMENT_TOKEN_RE,
    (token: string, numStr?: string, groupName?: string) => {
      if (token === "$$") return "$";
      let captured: unknown;
      if (token === "$&" || token.toLowerCase() === "{{match}}") {
        captured = matchArgs[0];
      } else if (numStr !== undefined) {
        const idx = Number(numStr);
        captured =
          Number.isInteger(idx) && idx >= 0 && idx < captureLimit ? matchArgs[idx] : undefined;
      } else if (groupName !== undefined) {
        captured = namedGroups?.[groupName];
      }
      if (typeof captured !== "string" || captured.length === 0) {
        return "";
      }
      return applyTrimStrings(captured, trimStrings);
    },
  );
}

const sortedScriptsCache = new WeakMap<readonly RegexScript[], readonly RegexScript[]>();
interface CachedPartTransform {
  scripts: readonly RegexScript[];
  depth: number;
  placement: RegexPlacement;
  quarantineVersion: number;
  result: ChatMessagePart;
}
const partTransformCache = new WeakMap<ChatMessagePart, CachedPartTransform>();

function getOrderedDisplayRegexScripts(scripts: readonly RegexScript[]): readonly RegexScript[] {
  let ordered = sortedScriptsCache.get(scripts);
  if (!ordered) {
    ordered = sortDisplayRegexScripts(scripts);
    sortedScriptsCache.set(scripts, ordered);
  }
  return ordered;
}

function applyOrderedDisplayRegex(
  text: string,
  ordered: readonly RegexScript[],
  placement: RegexPlacement,
  depth: number,
): string {
  if (!text || ordered.length === 0) return text;
  let current = text;

  for (const script of ordered) {
    if (!displayScriptApplies(script, placement, depth)) continue;
    if (current.length > MAX_INPUT_CHARS) break;

    const quarantineKey = makeQuarantineKey(script);
    if (quarantinedScripts.has(quarantineKey)) continue;

    const rx = parseDisplayRegex(script.findRegex);
    if (!rx) continue;

    const startedAt = performance.now();
    let after: string;
    let outputOverflowed = false;
    try {
      rx.lastIndex = 0;
      const template = script.replaceString ?? "";
      let estimatedLen = 0;
      let lastEnd = 0;
      after = current.replace(rx, (...args: unknown[]) => {
        const lastArg = args[args.length - 1];
        const hasNamed =
          typeof lastArg === "object" && lastArg !== null && !Array.isArray(lastArg);
        const offsetIdx = hasNamed ? args.length - 3 : args.length - 2;
        const matchStr = typeof args[0] === "string" ? args[0] : "";
        const offset = typeof args[offsetIdx] === "number" ? args[offsetIdx] : lastEnd;
        const rep = buildReplacement(template, args, script.trimStrings);
        estimatedLen += Math.max(0, offset - lastEnd) + rep.length;
        lastEnd = offset + matchStr.length;
        if (estimatedLen > MAX_OUTPUT_CHARS) {
          outputOverflowed = true;
          throw new Error("DISPLAY_REGEX_OUTPUT_BUDGET");
        }
        return rep;
      });
    } catch {
      // 单条坏规则或超输出预算规则安全跳过，保留前序合法规则产物
      if (outputOverflowed) continue;
      continue;
    }
    const elapsedMs = performance.now() - startedAt;
    if (recordScriptTimingAndCheckQuarantine(script, quarantineKey, elapsedMs)) {
      continue;
    }
    if (after.length > MAX_OUTPUT_CHARS) continue;
    current = after;
  }
  return current;
}

/**
 * 纯显示端正则串行求值：
 * - 按 `(sortOrder, id)` 确定性串行执行（规则 1 的输出直接作为规则 2 的输入）；
 * - 任何非法或运行期异常规则均安全跳过，超过耗时预算的慢规则自动按会话熔断隔离，绝不卡死主线程；
 * - 仅用于 UI 渲染期换肤，严禁回写持久化消息或发往模型的上下文。
 */
export function applyDisplayRegex(
  text: string,
  scripts: readonly RegexScript[],
  placement: RegexPlacement,
  depth: number,
): string {
  if (!text || scripts.length === 0) return text;
  return applyOrderedDisplayRegex(text, getOrderedDisplayRegexScripts(scripts), placement, depth);
}

/**
 * 渲染前临时变换一条消息的 parts（`Text` 按角色走 `USER_INPUT`/`AI_OUTPUT`，`Thinking` 走 `REASONING`，其余原样）：
 * 绝不修改入参对象，无脚本或无变化时直接返回原数组引用；已定稿不变的 part 通过 WeakMap O(1) 复用。
 */
export function transformDisplayMessageParts(
  role: ChatMessage["role"],
  parts: readonly ChatMessagePart[],
  depth: number,
  scripts: readonly RegexScript[],
): ChatMessagePart[] {
  if (scripts.length === 0 || parts.length === 0) {
    return parts as ChatMessagePart[];
  }
  const ordered = getOrderedDisplayRegexScripts(scripts);
  const textPlacement: RegexPlacement = role === "User" ? "USER_INPUT" : "AI_OUTPUT";
  let changed = false;
  const nextParts = parts.map((part) => {
    if (part.type !== "text" && part.type !== "thinking") return part;
    const placement: RegexPlacement = part.type === "text" ? textPlacement : "REASONING";
    const cached = partTransformCache.get(part);
    if (
      cached &&
      cached.scripts === scripts &&
      cached.depth === depth &&
      cached.placement === placement &&
      cached.quarantineVersion === quarantineVersion
    ) {
      if (cached.result !== part) changed = true;
      return cached.result;
    }
    const nextContent = applyOrderedDisplayRegex(part.content, ordered, placement, depth);
    const result = nextContent !== part.content ? { ...part, content: nextContent } : part;
    if (result !== part) changed = true;
    partTransformCache.set(part, {
      scripts,
      depth,
      placement,
      quarantineVersion,
      result,
    });
    return result;
  });
  return changed ? nextParts : (parts as ChatMessagePart[]);
}

/**
 * 在筛选视图内上移/下移某条正则脚本并重新归一化全局 `sortOrder`，返回需要落库的变更脚本列表。
 */
export function computeReorderedRegexScripts(
  allScripts: readonly RegexScript[],
  visibleIds: readonly string[],
  scriptId: string,
  delta: -1 | 1,
): { nextAll: RegexScript[]; changed: RegexScript[] } | null {
  const visIdx = visibleIds.indexOf(scriptId);
  const visTarget = visIdx + delta;
  if (visIdx < 0 || visTarget < 0 || visTarget >= visibleIds.length) {
    return null;
  }
  const neighborId = visibleIds[visTarget];
  const sorted = sortDisplayRegexScripts(allScripts);
  const idxA = sorted.findIndex((s) => s.id === scriptId);
  const idxB = sorted.findIndex((s) => s.id === neighborId);
  if (idxA < 0 || idxB < 0) return null;

  const swapped = [...sorted];
  const temp = swapped[idxA];
  swapped[idxA] = swapped[idxB];
  swapped[idxB] = temp;

  const changed: RegexScript[] = [];
  const nextAll = swapped.map((script, index) => {
    if (script.sortOrder === index) return script;
    const updated = { ...script, sortOrder: index };
    changed.push(updated);
    return updated;
  });
  return { nextAll, changed };
}
