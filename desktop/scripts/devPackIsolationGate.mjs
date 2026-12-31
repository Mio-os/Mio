import path from "node:path";
import {
  normalizeRelPath,
  parseSourceFile,
  stripComments,
  stripCssBlockComments,
  ts,
  unwrapParens,
} from "./stylePackGates.mjs";

// ─── Gate #27：Dev 试金石风格包物理隔离守门 ───

const DEV_PACK_BRIDGE_FILE = "bootstrapStyleSystem.ts";
const DEV_PACK_DIR_PREFIX = "designsystem/packs/dev/";
const DEV_PACK_LITERAL_RE =
  /dev_brutalist|dev_eink|dev-brutalist|dev-eink|devBrutalist|devEink|data-brutalist-|--mio-pack-brutalist|--mio-pack-eink/gi;
const DEV_PACK_TAILWIND_ARBITRARY_VAR_RE = /\[[^\]]*--mio-pack-(?:brutalist|eink)[^\]]*\]/gi;
const CSS_IMPORT_SPEC_RE = /@import\s+(?:url\(\s*)?["']([^"']+)["']/gi;

function isDevPackModuleSpecifier(fromRel, rawSpecifier) {
  if (typeof rawSpecifier !== "string" || !rawSpecifier.trim()) return false;
  const cleanSpec = rawSpecifier.trim().split(/[?#]/, 1)[0].replace(/\\/g, "/");
  let normalized = cleanSpec;
  if (cleanSpec.startsWith("@/")) {
    normalized = path.posix.normalize(cleanSpec.slice(2)).replace(/^\.\//, "");
  } else if (cleanSpec.startsWith(".")) {
    normalized = path.posix.normalize(path.posix.join(path.posix.dirname(fromRel), cleanSpec));
  }
  if (
    normalized === "designsystem/packs/dev" ||
    normalized.startsWith("designsystem/packs/dev/") ||
    normalized === "designsystem/theme/packs/dev" ||
    normalized.startsWith("designsystem/theme/packs/dev/")
  ) {
    return true;
  }
  return /(?:^|\/)packs\/dev(?:\/|$)/.test(cleanSpec);
}

function isDevMacroIdentifier(expr) {
  const e = unwrapParens(expr);
  return Boolean(e && ts.isIdentifier(e) && e.text === "__MIO_DEV_STYLE_PACKS__");
}

function isPositiveDevMacroGuard(expr) {
  const e = unwrapParens(expr);
  if (!e) return false;
  if (isDevMacroIdentifier(e)) return true;
  if (
    ts.isCallExpression(e) &&
    ts.isIdentifier(e.expression) &&
    e.expression.text === "Boolean" &&
    e.arguments.length === 1 &&
    isDevMacroIdentifier(e.arguments[0])
  ) {
    return true;
  }
  if (ts.isBinaryExpression(e) && e.operatorToken.kind === ts.SyntaxKind.EqualsEqualsEqualsToken) {
    return (
      (isDevMacroIdentifier(e.left) && e.right.kind === ts.SyntaxKind.TrueKeyword) ||
      (e.left.kind === ts.SyntaxKind.TrueKeyword && isDevMacroIdentifier(e.right))
    );
  }
  return false;
}

function isNegatedDevMacroGuard(expr) {
  const e = unwrapParens(expr);
  if (!e) return false;
  if (
    ts.isPrefixUnaryExpression(e) &&
    e.operator === ts.SyntaxKind.ExclamationToken &&
    isDevMacroIdentifier(e.operand)
  ) {
    return true;
  }
  if (ts.isBinaryExpression(e) && e.operatorToken.kind === ts.SyntaxKind.EqualsEqualsEqualsToken) {
    return (
      (isDevMacroIdentifier(e.left) && e.right.kind === ts.SyntaxKind.FalseKeyword) ||
      (e.left.kind === ts.SyntaxKind.FalseKeyword && isDevMacroIdentifier(e.right))
    );
  }
  return false;
}

function isUnconditionalExitStmt(stmt) {
  if (!stmt) return false;
  if (ts.isReturnStatement(stmt) || ts.isThrowStatement(stmt)) return true;
  if (ts.isBlock(stmt)) {
    return stmt.statements.some((s) => ts.isReturnStatement(s) || ts.isThrowStatement(s));
  }
  return false;
}

function isGuardedByDevStylePacksMacro(callNode) {
  let cur = callNode;
  while (cur && cur.parent) {
    const parent = cur.parent;
    if (ts.isIfStatement(parent)) {
      if (parent.thenStatement === cur && isPositiveDevMacroGuard(parent.expression)) return true;
      if (parent.elseStatement === cur && isNegatedDevMacroGuard(parent.expression)) return true;
    } else if (ts.isConditionalExpression(parent)) {
      if (parent.whenTrue === cur && isPositiveDevMacroGuard(parent.condition)) return true;
      if (parent.whenFalse === cur && isNegatedDevMacroGuard(parent.condition)) return true;
    } else if (ts.isBinaryExpression(parent)) {
      if (
        parent.operatorToken.kind === ts.SyntaxKind.AmpersandAmpersandToken &&
        parent.right === cur &&
        isPositiveDevMacroGuard(parent.left)
      ) {
        return true;
      }
      if (
        parent.operatorToken.kind === ts.SyntaxKind.BarBarToken &&
        parent.right === cur &&
        isNegatedDevMacroGuard(parent.left)
      ) {
        return true;
      }
    } else if (ts.isBlock(parent) && !ts.isFunctionDeclaration(cur)) {
      const idx = parent.statements.indexOf(cur);
      if (idx > 0) {
        for (let i = 0; i < idx; i++) {
          const prev = parent.statements[i];
          if (
            ts.isIfStatement(prev) &&
            isNegatedDevMacroGuard(prev.expression) &&
            isUnconditionalExitStmt(prev.thenStatement)
          ) {
            return true;
          }
        }
      }
    }
    cur = parent;
  }
  return false;
}

/** 递归还原字面量 / 模板表达式 / `+` 字符串拼接（堵死 `` `./packs/${"dev"}` `` 与 `"./packs/" + "dev"` 绕过）。 */
function extractStaticLiteralText(expr) {
  if (!expr) return null;
  const e = unwrapParens(expr);
  if (!e) return null;
  if (ts.isStringLiteral(e) || ts.isNoSubstitutionTemplateLiteral(e)) {
    return e.text;
  }
  if (ts.isTemplateExpression(e)) {
    return (
      e.head.text +
      e.templateSpans
        .map((s) => `${extractStaticLiteralText(s.expression) ?? "*"}${s.literal.text}`)
        .join("")
    );
  }
  if (ts.isBinaryExpression(e) && e.operatorToken.kind === ts.SyntaxKind.PlusToken) {
    const left = extractStaticLiteralText(e.left);
    const right = extractStaticLiteralText(e.right);
    if (left !== null && right !== null) return left + right;
  }
  return null;
}

// Gate #27 校验（含变量间接引用 `const p = ".../packs/dev"; import(p)` 与模板拼接拦截）。
export function findDevPackIsolationLeaks(rel, rawText) {
  const normRel = normalizeRelPath(rel);
  const hits = [];

  if (normRel.startsWith(DEV_PACK_DIR_PREFIX)) {
    if (normRel.endsWith(".css")) {
      hits.push(`${normRel} (packs/dev must remain 100% pure TS/TSX with zero .css files)`);
    } else if (/\.(?:ts|tsx)$/.test(normRel)) {
      const sfDev = parseSourceFile(normRel, rawText);
      const codeDev = stripComments(rawText, sfDev);
      for (const m of codeDev.matchAll(DEV_PACK_TAILWIND_ARBITRARY_VAR_RE)) {
        hits.push(
          `${normRel} (Tailwind arbitrary class "${m[0]}" leaks dev pack CSS vars into production Tailwind bundle; use inline style={{...}} or standard var(--mio-*))`,
        );
      }
    }
    return hits;
  }

  if (normRel.endsWith(".css")) {
    const cleanCss = stripCssBlockComments(rawText);
    for (const m of cleanCss.matchAll(DEV_PACK_LITERAL_RE)) {
      hits.push(`${normRel} (forbidden dev pack literal "${m[0]}")`);
    }
    for (const m of cleanCss.matchAll(CSS_IMPORT_SPEC_RE)) {
      if (isDevPackModuleSpecifier(normRel, m[1])) {
        hits.push(`${normRel} (forbidden CSS @import of packs/dev "${m[1]}")`);
      }
    }
    return hits;
  }

  if (!/\.(?:ts|tsx)$/.test(normRel)) return hits;

  const sf = parseSourceFile(normRel, rawText);
  const code = stripComments(rawText, sf);
  for (const m of code.matchAll(DEV_PACK_LITERAL_RE)) {
    hits.push(`${normRel} (forbidden dev pack literal "${m[0]}")`);
  }

  const lineOf = (pos) => sf.getLineAndCharacterOfPosition(pos).line + 1;
  const handledSpecNodes = new Set();
  const markSubtreeHandled = (node) => {
    if (!node) return;
    handledSpecNodes.add(node);
    ts.forEachChild(node, markSubtreeHandled);
  };

  const visit = (node) => {
    if (ts.isImportDeclaration(node) && node.moduleSpecifier) {
      const spec = extractStaticLiteralText(node.moduleSpecifier);
      if (spec && isDevPackModuleSpecifier(normRel, spec)) {
        hits.push(`${normRel}:${lineOf(node.getStart(sf))} (forbidden static import of packs/dev "${spec}")`);
        markSubtreeHandled(node.moduleSpecifier);
      }
    } else if (ts.isExportDeclaration(node) && node.moduleSpecifier) {
      const spec = extractStaticLiteralText(node.moduleSpecifier);
      if (spec && isDevPackModuleSpecifier(normRel, spec)) {
        hits.push(`${normRel}:${lineOf(node.getStart(sf))} (forbidden re-export of packs/dev "${spec}")`);
        markSubtreeHandled(node.moduleSpecifier);
      }
    } else if (
      ts.isImportEqualsDeclaration(node) &&
      ts.isExternalModuleReference(node.moduleReference)
    ) {
      const spec = extractStaticLiteralText(node.moduleReference.expression);
      if (spec && isDevPackModuleSpecifier(normRel, spec)) {
        hits.push(`${normRel}:${lineOf(node.getStart(sf))} (forbidden require of packs/dev "${spec}")`);
        markSubtreeHandled(node.moduleReference.expression);
      }
    } else if (ts.isCallExpression(node)) {
      if (node.expression.kind === ts.SyntaxKind.ImportKeyword) {
        const arg = node.arguments[0];
        const spec = extractStaticLiteralText(arg);
        if (spec && isDevPackModuleSpecifier(normRel, spec)) {
          markSubtreeHandled(arg);
          if (normRel !== DEV_PACK_BRIDGE_FILE) {
            hits.push(
              `${normRel}:${lineOf(node.getStart(sf))} (dynamic import of packs/dev is only allowed in ${DEV_PACK_BRIDGE_FILE})`,
            );
          } else if (!isGuardedByDevStylePacksMacro(node)) {
            hits.push(
              `${normRel}:${lineOf(node.getStart(sf))} (dynamic import of packs/dev must be guarded by __MIO_DEV_STYLE_PACKS__)`,
            );
          }
        }
      } else if (ts.isIdentifier(node.expression) && node.expression.text === "require") {
        const arg = node.arguments[0];
        const spec = extractStaticLiteralText(arg);
        if (spec && isDevPackModuleSpecifier(normRel, spec)) {
          markSubtreeHandled(arg);
          hits.push(`${normRel}:${lineOf(node.getStart(sf))} (forbidden require of packs/dev "${spec}")`);
        }
      }
    } else if (
      !handledSpecNodes.has(node) &&
      (ts.isStringLiteral(node) ||
        ts.isNoSubstitutionTemplateLiteral(node) ||
        ts.isTemplateExpression(node) ||
        (ts.isBinaryExpression(node) && node.operatorToken.kind === ts.SyntaxKind.PlusToken))
    ) {
      const spec = extractStaticLiteralText(node);
      if (spec && isDevPackModuleSpecifier(normRel, spec)) {
        hits.push(
          `${normRel}:${lineOf(node.getStart(sf))} (forbidden packs/dev specifier literal "${spec}")`,
        );
        markSubtreeHandled(node);
        return;
      }
    }
    ts.forEachChild(node, visit);
  };

  visit(sf);
  return hits;
}
