import fs from "node:fs";
import path from "node:path";
import { createRequire } from "node:module";

const require = createRequire(import.meta.url);
export const ts = require("typescript");

/** 统一规范化相对路径（兼容 Windows 反斜杠输入）。 */
export function normalizeRelPath(rel) {
  return String(rel ?? "").replace(/\\/g, "/");
}

/** 构造 TypeScript AST（JSX 感知，供 Gate #24 / #26 / #27 共用）。 */
export function parseSourceFile(rel, source) {
  const normRel = normalizeRelPath(rel);
  return ts.createSourceFile(
    normRel,
    source,
    ts.ScriptTarget.Latest,
    true,
    normRel.endsWith(".ts") ? ts.ScriptKind.TS : ts.ScriptKind.TSX,
  );
}

// 基于 TypeScript AST 叶子节点间隙 + `ts.createScanner` 的词法级去注释：
// 仅扫描真实空白/注释 trivia 区间，彻底杜绝 `"a/*b" ... "c*/d"`、正则字面量、模板尾段与 JSX 撇号误吞。
export function stripComments(source, existingSf = null) {
  const text = String(source ?? "");
  const sf =
    existingSf ?? ts.createSourceFile("inline.tsx", text, ts.ScriptTarget.Latest, true, ts.ScriptKind.TSX);
  const ranges = [];
  const seenPos = new Set();

  const scanTrivia = (fullStart, start) => {
    if (fullStart >= start || seenPos.has(fullStart)) return;
    seenPos.add(fullStart);
    const scanner = ts.createScanner(
      ts.ScriptTarget.Latest,
      false,
      ts.LanguageVariant.JSX,
      text.slice(fullStart, start),
    );
    while (true) {
      const tok = scanner.scan();
      if (tok === ts.SyntaxKind.EndOfFileToken) break;
      if (
        tok === ts.SyntaxKind.SingleLineCommentTrivia ||
        tok === ts.SyntaxKind.MultiLineCommentTrivia
      ) {
        ranges.push([fullStart + scanner.getTokenPos(), fullStart + scanner.getTextPos()]);
      }
    }
  };

  const visit = (node) => {
    const children = node.getChildren(sf);
    if (children.length === 0) {
      scanTrivia(node.getFullStart(), node.getStart(sf, false));
      return;
    }
    for (const child of children) visit(child);
  };
  visit(sf);

  if (ranges.length === 0) return text;
  ranges.sort((a, b) => a[0] - b[0]);
  let out = "";
  let cursor = 0;
  for (const [s, e] of ranges) {
    if (s < cursor) continue;
    out += text.slice(cursor, s);
    out += text.slice(s, e).replace(/[^\r\n]/g, " ");
    cursor = e;
  }
  out += text.slice(cursor);
  return out;
}

/** 剥离 CSS 块注释（保留字符串字面量与换行数）。 */
export function stripCssBlockComments(cssText) {
  let out = "";
  let quote = "";
  for (let i = 0; i < cssText.length; i++) {
    const ch = cssText[i];
    if (quote) {
      out += ch;
      if (ch === "\\" && i + 1 < cssText.length) out += cssText[++i];
      else if (ch === quote) quote = "";
      continue;
    }
    if (ch === '"' || ch === "'") {
      quote = ch;
      out += ch;
      continue;
    }
    if (ch === "/" && cssText[i + 1] === "*") {
      i += 2;
      while (i < cssText.length && !(cssText[i] === "*" && cssText[i + 1] === "/")) {
        if (cssText[i] === "\n") out += "\n";
        i++;
      }
      i++;
      out += " ";
      continue;
    }
    out += ch;
  }
  return out;
}

/**
 * 遍历已去注释的 CSS 规则声明（兼容 `}` 结尾省略分号、字符串与括号嵌套）。
 * 默认跳过 `@keyframes`；传 `{ includeKeyframes: true }` 时同时扫描关键帧帧块内部声明。
 */
export function iterCssRuleDeclarations(cleanCss, onDecl, { includeKeyframes = false } = {}) {
  const blockStack = [];
  let token = "";
  let parenDepth = 0;
  let quote = "";

  const inCheckableBlock = () => {
    const keyframeDepth = blockStack.filter((b) => b.kind === "keyframes").length;
    if (keyframeDepth > 0) return includeKeyframes && keyframeDepth >= 2;
    return blockStack.some((b) => b.kind === "rule");
  };

  const currentRuleSelector = () => {
    for (let i = blockStack.length - 1; i >= 0; i--) {
      if (blockStack[i].kind === "rule") return blockStack[i].selector;
    }
    return "";
  };

  const emit = (rawDecl) => {
    const decl = rawDecl.trim();
    if (!decl || decl.startsWith("@")) return;
    const colonIdx = decl.indexOf(":");
    if (colonIdx <= 0) return;
    const prop = decl.slice(0, colonIdx).trim().toLowerCase();
    const val = decl.slice(colonIdx + 1).trim();
    if (prop && val) onDecl(prop, val, currentRuleSelector());
  };

  for (let i = 0; i < cleanCss.length; i++) {
    const ch = cleanCss[i];
    if (quote) {
      token += ch;
      if (ch === "\\" && i + 1 < cleanCss.length) token += cleanCss[++i];
      else if (ch === quote) quote = "";
      continue;
    }
    if (ch === '"' || ch === "'") {
      quote = ch;
      token += ch;
      continue;
    }
    if (ch === "(") {
      parenDepth++;
      token += ch;
      continue;
    }
    if (ch === ")") {
      parenDepth = Math.max(0, parenDepth - 1);
      token += ch;
      continue;
    }
    if (parenDepth === 0 && ch === "{") {
      const header = token.trim();
      if (blockStack.some((b) => b.kind === "keyframes") || /^@(?:-\w+-)?keyframes\b/i.test(header)) {
        blockStack.push({ kind: "keyframes", selector: header });
      } else if (/^@(?:media|container|supports|layer|scope|document)\b/i.test(header)) {
        blockStack.push({ kind: "at", selector: header });
      } else {
        blockStack.push({ kind: "rule", selector: header });
      }
      token = "";
      continue;
    }
    if (parenDepth === 0 && ch === ";") {
      if (inCheckableBlock()) emit(token);
      token = "";
      continue;
    }
    if (parenDepth === 0 && ch === "}") {
      if (inCheckableBlock()) emit(token);
      blockStack.pop();
      token = "";
      continue;
    }
    token += ch;
  }
}

/**
 * 剥离任意 Tailwind 变体前缀（方括号深度感知，覆盖 `data-[state="open"]:...`、`[&>svg]:...`）
 * 及首尾 `!` 重要修饰符（`!rounded-full`、`rounded-full!`、`!z-20`、`z-30!`）。
 */
export function stripTwVariantsAndBang(rawTok) {
  let depth = 0;
  let lastColon = -1;
  for (let i = 0; i < rawTok.length; i++) {
    const ch = rawTok[i];
    if (ch === "[") depth++;
    else if (ch === "]") depth = Math.max(0, depth - 1);
    else if (ch === ":" && depth === 0) lastColon = i;
  }
  let base = lastColon >= 0 ? rawTok.slice(lastColon + 1) : rawTok;
  if (base.startsWith("!")) base = base.slice(1);
  if (base.endsWith("!")) base = base.slice(0, -1);
  return base;
}

// 风格包 CSS 引脚表判定（仅 designsystem/packs/**/*.css；退役目录 theme/ 与 kits/ 已禁止复辟）。
export function isPackOrKitCss(rel) {
  const normRel = normalizeRelPath(rel);
  return normRel.endsWith(".css") && normRel.startsWith("designsystem/packs/");
}

/** Gate #23b 仅允许声明 `--mio-*` 引脚变量的 CSS 文件清单。 */
export function isStylePinTableCss(rel) {
  const normRel = normalizeRelPath(rel);
  return normRel === "designsystem/core/styles/tokens.css" || isPackOrKitCss(normRel);
}

// ─── Gate #24：CPU 风格插槽、退役路径防复辟、核心主题层纯度、基础组件零正则与零魔法 z-index ───

export const KIT_PURE_ROOT_SELECTOR_RE =
  /^:root(?:\[data-style-kit=["'][^"']+["']\](?:\[data-mode=["'](?:light|dark)["']\])?|\[data-mode=["'](?:light|dark)["']\]\[data-style-kit=["'][^"']+["']\])?$/;

const PACK_PRIVATE_TOKEN_RE = /--mio-(?:neu|lg|m3e|fluid)-[a-z0-9-]+|\bmio-(?:neu|lg|m3e|fluid)-[a-z0-9-]+/g;
const STYLE_ID_LITERAL_RE = /["'`](?:mio_neumorphism|mio_liquid_glass|mio_fluid|mio_m3e)["'`]/g;
const LEGACY_CAP_CHECK_RE =
  /\bbaseKind\s*(?:===|!==|==|!=)\s*["'`](?:solid|grain|glass|monolith|liquid_glass)["'`]|["'`](?:solid|grain|glass|monolith|liquid_glass)["'`]\s*(?:===|!==|==|!=)\s*(?:[\w$.]+\.)?baseKind\b|\b(?:ControlSkin|SurfaceBaseKind|CanvasThemeMode)\b/g;
const NON_PACK_CSS_KIT_ATTR_RE = /\[data-style-kit\s*=/;
const NON_PACK_CSS_STYLE_LEAK_RE =
  /\b(?:mio_neumorphism|mio_liquid_glass|mio_fluid|mio_m3e|monolith_base|liquid_glass_oled)\b/g;
const COMPONENT_CLASS_REGEX_RE =
  /\bHAS_[A-Z0-9_]*_CLS_RE\b|\.test\s*\(\s*className\b|\bclassName\??\.(?:match|replace)\s*\(/g;
const MAGIC_Z_INDEX_BASE_RE = /^-?z-(?:[1-9]\d*|\[[^\]]+\])$/;
const ALLOWED_CSS_Z_INDEX_RE = /^(?:0|1|auto|inherit|initial|var\(\s*--mio-z-[a-z0-9-]+\s*\))$/i;
const CSS_IMPORT_SPEC_RE = /@import\s+(?:url\(\s*)?["']([^"']+)["']/gi;
const FORBIDDEN_LEGACY_BASENAME_RE =
  /(?:^|\/)(?:styleKits|surfaceBaseProfiles|DesktopFolderFrame|MobileShellFrame|externalStylePackValidator|iconButtonBase|Mio(?:Action|Settings|Tool)?Vectors)\.(?:ts|tsx|js|mjs|mts|cts)$/;
const FORBIDDEN_LEGACY_IMPORT_BASENAME_RE =
  /(?:^|\/)(?:styleKits|surfaceBaseProfiles|DesktopFolderFrame|MobileShellFrame|externalStylePackValidator|iconButtonBase|Mio(?:Action|Settings|Tool)?Vectors)(?:\.(?:ts|tsx|js|mjs|mts|cts))?$/;
const RETIRED_W6_EXACT_DISK_PATHS = [
  "designsystem/core/defaults",
  "designsystem/components/iconButtonBase.tsx",
  "designsystem/icons/MioVectors.tsx",
  "designsystem/icons/MioActionVectors.tsx",
  "designsystem/icons/MioSettingsVectors.tsx",
  "designsystem/icons/MioToolVectors.tsx",
];
const RETIRED_LEGACY_SYMBOLS_RE =
  /\b(?:StylePackLegacyV3Migration|legacyV3Migration|migrateLegacySurfaceV3Entry|validateExternalStylePackPayload|PreferenceSuspensions|DEFAULT_PREFERENCE_SUSPENSIONS|createPreferenceSuspensions|useStyleSuspensions|suspendWallpaper|suspendInkPack|suspendAvatarSurge|suspendMessageBubble|suspendColorTransition|suspendsWallpaper|applyMessageVisualSuspensions|resolveEffectiveMessageVisualPrefs|NEUTRAL_COMMON_CONTROL_PINS|NEUTRAL_LIGHT_MODE_PINS|NEUTRAL_DARK_MODE_PINS|getNeutralPreviewShadowPins|DEFAULT_APP_ICONS|WindowControlsCluster|DefaultDesktopShell|DefaultMobileShell|DefaultLockscreenShell|DefaultChatMessageFrame|DefaultChatComposerChrome|DefaultChatSidebarFrame|DefaultChatTurnProcessChrome|buildButtonClass)\b|\bmio-slot-(?:panel|float|inset)\b|--mio-slot-(?:panel|float|inset)-|surfaceByStyle\.v3|data-suspends-wallpaper|data-wallpaper-suspended/g;

/** Fail-Closed 判定已清退旧主题/壳体/L2A 默认路径是否复辟（涵盖 `designsystem/theme/` 与 `designsystem/core/defaults/`）。 */
export function isForbiddenLegacyPath(rel) {
  const normRel = normalizeRelPath(rel).replace(/\/+$/, "");
  if (
    normRel === "designsystem/theme" ||
    normRel.startsWith("designsystem/theme/") ||
    normRel === "designsystem/core/defaults" ||
    normRel.startsWith("designsystem/core/defaults/") ||
    normRel === "designsystem/components/iconButtonBase" ||
    /^designsystem\/icons\/Mio(?:Action|Settings|Tool)?Vectors$/.test(normRel)
  ) {
    return true;
  }
  return FORBIDDEN_LEGACY_BASENAME_RE.test(normRel);
}

function isForbiddenLegacyImportSpecifier(fromRel, rawSpecifier) {
  if (typeof rawSpecifier !== "string" || !rawSpecifier.trim()) return false;
  const cleanSpec = rawSpecifier.trim().split(/[?#]/, 1)[0].replace(/\\/g, "/");
  let normalized = cleanSpec;
  if (cleanSpec.startsWith("@/")) {
    normalized = path.posix.normalize(cleanSpec.slice(2)).replace(/^\.\//, "");
  } else if (cleanSpec.startsWith(".")) {
    normalized = path.posix.normalize(path.posix.join(path.posix.dirname(fromRel), cleanSpec));
  }
  if (
    normalized === "designsystem/theme" ||
    normalized.startsWith("designsystem/theme/") ||
    /(?:^|\/)designsystem\/theme(?:\/|$)/.test(cleanSpec) ||
    normalized === "designsystem/core/defaults" ||
    normalized.startsWith("designsystem/core/defaults/") ||
    /(?:^|\/)core\/defaults(?:\/|$)/.test(cleanSpec)
  ) {
    return true;
  }
  return FORBIDDEN_LEGACY_IMPORT_BASENAME_RE.test(normalized);
}

/** 扫描磁盘目录树（含空目录）并显式 `fs.existsSync` 核验 Wave 6 退役目录/文件，防止借尸还魂。 */
export function findForbiddenLegacyFilesOnDisk(srcDir) {
  if (!srcDir || !fs.existsSync(srcDir)) return [];
  const hits = [];
  const seen = new Set();
  const walkDir = (dir) => {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const full = path.join(dir, entry.name);
      const rel = normalizeRelPath(path.relative(srcDir, full));
      if (rel === "api/generated" || rel.startsWith("api/generated/")) continue;
      if (isForbiddenLegacyPath(rel)) {
        if (!seen.has(rel)) {
          seen.add(rel);
          hits.push(`${rel} (forbidden resurrected legacy theme/shell/default path)`);
        }
        continue;
      }
      if (entry.isDirectory()) walkDir(full);
    }
  };
  walkDir(srcDir);
  for (const exactRel of RETIRED_W6_EXACT_DISK_PATHS) {
    if (!seen.has(exactRel) && fs.existsSync(path.join(srcDir, exactRel))) {
      seen.add(exactRel);
      hits.push(`${exactRel} (forbidden resurrected Wave 6 L2A default path)`);
    }
  }
  return hits;
}

// 检查 packs/**/*.css：仅允许纯 :root 引脚表，严禁非 :root 选择器、顶层 @import 与非 --mio-*: 声明。
function inspectKitOrPackCss(rel, cleanCss) {
  const hits = [];
  let token = "";
  let parenDepth = 0;
  let braceDepth = 0;
  let validRootBlock = false;
  let quote = "";

  const inspectDecl = (rawDecl) => {
    const decl = rawDecl.trim();
    if (!decl) return;
    const colonIdx = decl.indexOf(":");
    if (colonIdx <= 0) {
      hits.push(`${rel} (pack CSS contains malformed statement "${decl}")`);
      return;
    }
    const prop = decl.slice(0, colonIdx).trim();
    if (!prop.startsWith("--mio-")) {
      hits.push(`${rel} (pack CSS contains non-pin declaration "${prop}" — only --mio-* allowed)`);
    }
  };

  for (let i = 0; i < cleanCss.length; i++) {
    const ch = cleanCss[i];
    if (quote) {
      token += ch;
      if (ch === "\\" && i + 1 < cleanCss.length) token += cleanCss[++i];
      else if (ch === quote) quote = "";
      continue;
    }
    if (ch === '"' || ch === "'") {
      quote = ch;
      token += ch;
      continue;
    }
    if (ch === "(") {
      parenDepth++;
      token += ch;
      continue;
    }
    if (ch === ")") {
      parenDepth = Math.max(0, parenDepth - 1);
      token += ch;
      continue;
    }
    if (parenDepth === 0 && ch === "{") {
      const header = token.trim();
      if (braceDepth === 0) {
        const parts = header.split(",").map((s) => s.trim()).filter(Boolean);
        validRootBlock = parts.length > 0 && parts.every((p) => KIT_PURE_ROOT_SELECTOR_RE.test(p));
        if (!validRootBlock) {
          hits.push(`${rel} (pack CSS contains non-root selector "${header}" instead of pure --mio-* pin table)`);
        }
      } else {
        hits.push(`${rel} (pack CSS contains nested rule "${header || "<nested>"}")`);
      }
      braceDepth++;
      token = "";
      continue;
    }
    if (parenDepth === 0 && ch === ";") {
      const stmt = token.trim();
      if (braceDepth === 0) {
        if (/^@import\b/i.test(stmt)) {
          hits.push(`${rel} (pack CSS forbids @import statement "${stmt}")`);
        } else if (stmt.startsWith("@")) {
          hits.push(`${rel} (pack CSS forbids top-level at-rule "${stmt}")`);
        }
      } else if (braceDepth === 1 && validRootBlock) {
        inspectDecl(stmt);
      }
      token = "";
      continue;
    }
    if (parenDepth === 0 && ch === "}") {
      if (braceDepth === 1 && validRootBlock && token.trim()) {
        inspectDecl(token);
      }
      braceDepth = Math.max(0, braceDepth - 1);
      if (braceDepth === 0) validRootBlock = false;
      token = "";
      continue;
    }
    token += ch;
  }
  return hits;
}

function findCssMagicZIndex(normRel, cleanCss) {
  const hits = [];
  iterCssRuleDeclarations(
    cleanCss,
    (prop, val) => {
      if (prop !== "z-index") return;
      const cleaned = val.replace(/\s*!important\s*$/i, "").trim();
      if (!ALLOWED_CSS_Z_INDEX_RE.test(cleaned)) {
        hits.push(`${normRel} (magic CSS z-index: ${val} — use var(--mio-z-*) from tokens.css)`);
      }
    },
    { includeKeyframes: true },
  );
  return hits;
}

export function unwrapParens(expr) {
  let cur = expr;
  while (
    cur &&
    (ts.isParenthesizedExpression(cur) ||
      ts.isAsExpression(cur) ||
      ts.isTypeAssertionExpression(cur) ||
      ts.isSatisfiesExpression(cur) ||
      ts.isNonNullExpression(cur))
  ) {
    cur = cur.expression;
  }
  return cur;
}

export function extractStaticModuleSpec(expr) {
  const e = unwrapParens(expr);
  if (!e) return null;
  if (ts.isStringLiteral(e) || ts.isNoSubstitutionTemplateLiteral(e)) return e.text;
  if (ts.isTemplateExpression(e)) {
    return (
      e.head.text +
      e.templateSpans
        .map((span) => `${extractStaticModuleSpec(span.expression) ?? "*"}${span.literal.text}`)
        .join("")
    );
  }
  if (ts.isBinaryExpression(e) && e.operatorToken.kind === ts.SyntaxKind.PlusToken) {
    const left = extractStaticModuleSpec(e.left);
    const right = extractStaticModuleSpec(e.right);
    if (left !== null && right !== null) return left + right;
  }
  return null;
}

function findForbiddenLegacyImportsInAst(normRel, sf) {
  const hits = [];
  const lineOf = (pos) => sf.getLineAndCharacterOfPosition(pos).line + 1;
  const checkSpec = (expr, pos) => {
    const spec = extractStaticModuleSpec(expr);
    if (spec && isForbiddenLegacyImportSpecifier(normRel, spec)) {
      hits.push(`${normRel}:${lineOf(pos)} (forbidden import of deleted legacy module "${spec}")`);
    }
  };
  const visit = (node) => {
    if (ts.isImportDeclaration(node) && node.moduleSpecifier) {
      checkSpec(node.moduleSpecifier, node.getStart(sf));
    } else if (ts.isExportDeclaration(node) && node.moduleSpecifier) {
      checkSpec(node.moduleSpecifier, node.getStart(sf));
    } else if (
      ts.isImportEqualsDeclaration(node) &&
      ts.isExternalModuleReference(node.moduleReference)
    ) {
      checkSpec(node.moduleReference.expression, node.getStart(sf));
    } else if (ts.isCallExpression(node)) {
      if (
        node.expression.kind === ts.SyntaxKind.ImportKeyword ||
        (ts.isIdentifier(node.expression) && node.expression.text === "require")
      ) {
        if (node.arguments.length > 0) checkSpec(node.arguments[0], node.getStart(sf));
      }
    }
    ts.forEachChild(node, visit);
  };
  visit(sf);
  return hits;
}

function isNonZeroZIndexLiteral(expr) {
  const e = unwrapParens(expr);
  if (!e) return null;
  if (ts.isNumericLiteral(e)) {
    const n = Number(e.text);
    return Number.isFinite(n) && n !== 0 ? e.text : null;
  }
  if (
    ts.isPrefixUnaryExpression(e) &&
    (e.operator === ts.SyntaxKind.MinusToken || e.operator === ts.SyntaxKind.PlusToken) &&
    ts.isNumericLiteral(e.operand)
  ) {
    const sign = e.operator === ts.SyntaxKind.MinusToken ? "-" : "+";
    const n = Number(`${sign}${e.operand.text}`);
    return Number.isFinite(n) && n !== 0 ? `${sign}${e.operand.text}` : null;
  }
  if (ts.isStringLiteral(e) || ts.isNoSubstitutionTemplateLiteral(e)) {
    const trimmed = e.text.trim();
    if (/^[+-]?(?:[1-9]\d*)$/.test(trimmed)) return trimmed;
  }
  return null;
}

function findMagicZIndexInAst(rel, sf) {
  const hits = [];
  const lineOf = (pos) => sf.getLineAndCharacterOfPosition(pos).line + 1;
  const inspectClasses = (text, pos) => {
    for (const rawTok of text.split(/\s+/)) {
      if (!rawTok) continue;
      const base = stripTwVariantsAndBang(rawTok);
      if (MAGIC_Z_INDEX_BASE_RE.test(base)) {
        hits.push(`${rel}:${lineOf(pos)} (magic z-index "${rawTok}" — use Z_CLASS from layers.ts)`);
      }
    }
  };
  const visit = (node) => {
    if (ts.isImportDeclaration(node) || ts.isExportDeclaration(node) || ts.isTypeNode(node)) return;
    if (ts.isPropertyAssignment(node)) {
      const propName = node.name.getText(sf).replace(/^["']|["']$/g, "");
      if (propName === "zIndex") {
        const lit = isNonZeroZIndexLiteral(node.initializer);
        if (lit !== null) {
          hits.push(`${rel}:${lineOf(node.getStart(sf))} (inline magic zIndex: ${lit} — use Z_LAYER from layers.ts)`);
        }
      }
    }
    if (ts.isBinaryExpression(node) && node.operatorToken.kind === ts.SyntaxKind.EqualsToken) {
      if (/\.style\.zIndex$/.test(node.left.getText(sf))) {
        const lit = isNonZeroZIndexLiteral(node.right);
        if (lit !== null) {
          hits.push(`${rel}:${lineOf(node.getStart(sf))} (inline magic style.zIndex = ${lit} — use Z_LAYER from layers.ts)`);
        }
      }
    }
    if (
      ts.isStringLiteral(node) ||
      ts.isNoSubstitutionTemplateLiteral(node) ||
      ts.isTemplateHead(node) ||
      ts.isTemplateMiddle(node) ||
      ts.isTemplateTail(node)
    ) {
      const parent = node.parent;
      const isKey =
        (ts.isPropertyAssignment(parent) && parent.name === node) || ts.isPropertySignature(parent);
      if (!isKey) inspectClasses(node.text, node.getStart(sf));
    }
    ts.forEachChild(node, visit);
  };
  visit(sf);
  return hits;
}

// Gate #24 综合校验（支持 Windows 路径归一化、退役路径防复辟、词法级去注释与 CSS/TSX 零魔法 z-index）。
export function findDesktopStyleSocketLeaks(rel, rawText, existingSf = null) {
  const normRel = normalizeRelPath(rel);
  if (isForbiddenLegacyPath(normRel)) {
    return [`${normRel} (forbidden resurrected legacy theme/shell path)`];
  }

  const hits = [];

  if (normRel.endsWith(".css")) {
    const cleanCss = stripCssBlockComments(rawText);
    for (const m of cleanCss.matchAll(CSS_IMPORT_SPEC_RE)) {
      if (isForbiddenLegacyImportSpecifier(normRel, m[1])) {
        hits.push(`${normRel} (forbidden CSS @import of deleted legacy path "${m[1]}")`);
      }
    }
    if (isPackOrKitCss(normRel)) {
      hits.push(...inspectKitOrPackCss(normRel, cleanCss));
      return hits;
    }
    if (NON_PACK_CSS_KIT_ATTR_RE.test(cleanCss)) {
      hits.push(`${normRel} (uses [data-style-kit=...] outside packs/)`);
    }
    for (const m of cleanCss.matchAll(RETIRED_LEGACY_SYMBOLS_RE)) {
      hits.push(`${normRel} (retired Wave 1/2 symbol/attr "${m[0]}" must not be resurrected in CSS)`);
    }
    for (const m of cleanCss.matchAll(PACK_PRIVATE_TOKEN_RE)) {
      hits.push(`${normRel} (${m[0]})`);
    }
    const withoutKitAttr = cleanCss.replace(/\[data-style-kit\s*=\s*["'][^"']*["']\]/g, "");
    for (const m of withoutKitAttr.matchAll(NON_PACK_CSS_STYLE_LEAK_RE)) {
      hits.push(`${normRel} (${m[0]})`);
    }
    hits.push(...findCssMagicZIndex(normRel, cleanCss));
    return hits;
  }

  const sf = existingSf ?? parseSourceFile(normRel, rawText);
  const code = stripComments(rawText, sf);

  hits.push(...findForbiddenLegacyImportsInAst(normRel, sf));

  for (const m of code.matchAll(RETIRED_LEGACY_SYMBOLS_RE)) {
    hits.push(`${normRel} (retired Wave 1/2 symbol/key "${m[0]}" must not be resurrected)`);
  }

  if (!normRel.startsWith("designsystem/packs/") && !normRel.startsWith("designsystem/core/")) {
    for (const m of code.matchAll(STYLE_ID_LITERAL_RE)) hits.push(`${normRel} (${m[0]})`);
    for (const m of code.matchAll(PACK_PRIVATE_TOKEN_RE)) hits.push(`${normRel} (${m[0]})`);
    for (const m of code.matchAll(LEGACY_CAP_CHECK_RE)) hits.push(`${normRel} (${m[0]})`);
  }

  if (normRel.startsWith("designsystem/core/")) {
    for (const m of code.matchAll(PACK_PRIVATE_TOKEN_RE)) {
      hits.push(`${normRel} (core leaks pack-private token "${m[0]}")`);
    }
    for (const m of code.matchAll(STYLE_ID_LITERAL_RE)) {
      hits.push(`${normRel} (core leaks specific style id ${m[0]})`);
    }
    for (const m of code.matchAll(LEGACY_CAP_CHECK_RE)) {
      hits.push(`${normRel} (core leaks obsolete capability check "${m[0]}")`);
    }
  }

  if (normRel.startsWith("designsystem/components/")) {
    for (const m of code.matchAll(COMPONENT_CLASS_REGEX_RE)) {
      hits.push(`${normRel} (base component className-stripping regex "${m[0]}")`);
    }
  }

  if (normRel !== "designsystem/core/layers.ts") {
    hits.push(...findMagicZIndexInAst(normRel, sf));
  }

  return hits;
}
