import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import {
  KIT_PURE_ROOT_SELECTOR_RE,
  extractStaticModuleSpec,
  findDesktopStyleSocketLeaks,
  findForbiddenLegacyFilesOnDisk,
  isForbiddenLegacyPath,
  isPackOrKitCss,
  isStylePinTableCss,
  iterCssRuleDeclarations,
  normalizeRelPath,
  parseSourceFile,
  stripComments,
  stripCssBlockComments,
  ts,
} from "./stylePackGates.mjs";
import { findDevPackIsolationLeaks } from "./devPackIsolationGate.mjs";
import { isStylePurityExcludedPath, scanStylePurityForFile } from "./stylePurityScanner.mjs";
import {
  B_CLASS_TEMPLATE_FILES,
  findBClassTemplateStyleLeaks,
  findControlAndCompositeSlotLeaks,
  scanBClassTemplateFile,
} from "./wave3SlotAndTemplateGates.mjs";
import {
  findAllPacksSelfSupplyLeaks,
  findM3eSelfSupplyLeaks,
} from "./wave4M3eSelfSupplyGate.mjs";
import { findWave6L2aPurgeAndLockLeaks } from "./wave6L2aPurgeGate.mjs";

export {
  B_CLASS_TEMPLATE_FILES,
  KIT_PURE_ROOT_SELECTOR_RE,
  findAllPacksSelfSupplyLeaks,
  findBClassTemplateStyleLeaks,
  findControlAndCompositeSlotLeaks,
  findDesktopStyleSocketLeaks,
  findDevPackIsolationLeaks,
  findForbiddenLegacyFilesOnDisk,
  findM3eSelfSupplyLeaks,
  findWave6L2aPurgeAndLockLeaks,
  isForbiddenLegacyPath,
  isPackOrKitCss,
  isStylePinTableCss,
  isStylePurityExcludedPath,
  scanBClassTemplateFile,
  scanStylePurityForFile,
};

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const srcRoot = path.resolve(__dirname, "..", "src");
const stylePackBaselinePath = path.resolve(__dirname, "style-pack-baseline.json");

const AD_HOC_CARD_RE =
  /rounded-\[(?:16|18|20|22|24)px\][^\n"']*bg-\[var\(--mio-surface\)\]|bg-\[var\(--mio-surface\)\]\/92/;
const DS_FORBIDDEN_RE =
  /from\s+["']@\/(?:shell|store|features|api|shared)(?:\/|["'])|from\s+["']@tauri-apps\/|import\(\s*["']@tauri-apps\//;
const SHARED_FORBIDDEN_RE = /from\s+["']@\/(?:shell|features)(?:\/|["'])/;
const FEATURE_IMPORT_RE = /from\s+["']@\/features\/([^/"']+)/g;
const HARDCODED_COLOR_RE =
  /(?<![&A-Za-z0-9_$-])#(?:[0-9a-fA-F]{3,4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})\b|\b(?:rgba?|hsla?|oklch|oklab|lch|hwb)\s*\(|\b(?:bg|text|border(?:-[trblxyse])?|ring|fill|stroke|from|via|to|divide|outline|accent|caret|decoration|placeholder)-(?:white|black|(?:slate|gray|zinc|neutral|stone|red|orange|amber|yellow|lime|green|emerald|teal|cyan|sky|blue|indigo|violet|purple|fuchsia|pink|rose)-(?:50|[1-9]00|950))(?:\/[0-9]+)?\b/i;
const NAMED_COLOR_WORDS =
  "white|black|red|green|blue|yellow|cyan|magenta|gray|grey|orange|purple|pink|silver|maroon|navy|teal|olive|lime|aqua|fuchsia";
const HARDCODED_NAMED_COLOR_TSX_RE = new RegExp(
  `\\b(?:fill|stroke|stopColor|floodColor|lightingColor)\\s*=\\s*(?:\\{\\s*)?["'\`](?:${NAMED_COLOR_WORDS})["'\`]|\\b(?:color|backgroundColor|background|borderColor|outlineColor|fill|stroke)\\s*:\\s*["'\`](?:${NAMED_COLOR_WORDS})["'\`]`,
  "i",
);
const CSS_COLOR_BEARING_PROP_RE =
  /^(?:color|background(?:-color|-image)?|border(?:-(?:top|right|bottom|left|block|inline)(?:-(?:start|end))?)?(?:-color)?|outline(?:-color)?|box-shadow|text-shadow|text-decoration(?:-color)?|caret-color|accent-color|column-rule(?:-color)?|fill|stroke|stop-color|flood-color|lighting-color)$/i;
const HARDCODED_NAMED_COLOR_CSS_RE = new RegExp(
  `(?<![\\w-])(?:${NAMED_COLOR_WORDS})(?![\\w-])`,
  "i",
);
const OPTICAL_COLOR_LINE_RE = /(?:\boptical-color:\s*\S)/i;
const OPTICAL_COLOR_OWNER_ALLOWLIST = new Set(["features/settings/SecurityTotpCard.tsx"]);

function hasHardcodedNamedColorInCss(cleanCss) {
  let found = false;
  iterCssRuleDeclarations(
    cleanCss,
    (prop, val) => {
      if (found) return;
      if (
        (CSS_COLOR_BEARING_PROP_RE.test(prop) || prop.startsWith("--")) &&
        HARDCODED_NAMED_COLOR_CSS_RE.test(val)
      ) {
        found = true;
      }
    },
    { includeKeyframes: true },
  );
  return found;
}

function stripOpticalColorAnnotatedLines(rel, rawText, strippedCode) {
  if (!OPTICAL_COLOR_OWNER_ALLOWLIST.has(normalizeRelPath(rel))) {
    return strippedCode;
  }
  const rawLines = rawText.split(/\r?\n/);
  const codeLines = strippedCode.split(/\r?\n/);
  return codeLines
    .map((ln, idx) => (OPTICAL_COLOR_LINE_RE.test(rawLines[idx] ?? "") ? "" : ln))
    .join("\n");
}
const DS_SUBPATH_SPEC_RE =
  /(?:from\s+|import\s+|import\s*\(\s*)["'](@\/designsystem\/[^"']+)["']/g;
const MAIN_ALLOWED_DS_CSS_SPEC = "@/designsystem/core/styles/index.css";

// ─── Gate #28：三层色彩与风格包物理隔离（28a 导入方向 · 28b ColorCatalogFacade 白名单 · 28c tokens.css 零静默兜底） ───

const COLOR_CATALOG_FACADE_ALLOWED_FILES = new Set([
  "designsystem/index.ts",
  "bootstrapStyleSystem.ts",
  "store/themeStore.ts",
  "features/settings/PreferenceColorCard.tsx",
  "features/settings/PreferenceUiStyleCard.tsx",
]);

const TOKENS_CSS_ALLOWED_VARS = new Set([
  "--mio-z-canvas",
  "--mio-z-content",
  "--mio-z-floating",
  "--mio-z-frame",
  "--mio-z-drawer",
  "--mio-z-header",
  "--mio-z-pet",
  "--mio-z-popover",
  "--mio-z-modal",
  "--mio-z-modal-popover",
  "--mio-z-toast",
  "--mio-safe-top",
  "--mio-safe-bottom",
  "--mio-safe-left",
  "--mio-safe-right",
  "--mio-dialog-w-sm",
  "--mio-dialog-w-md",
  "--mio-dialog-w-lg",
  "--mio-dialog-max-h",
  "--mio-popover-w-sm",
  "--mio-popover-w-md",
  "--mio-popover-w-lg",
  "--mio-popover-max-h",
  "--mio-chat-column",
  "--mio-page-column",
  "--mio-chat-font-family",
  "--mio-chat-font-size",
  "--mio-chat-font-weight",
]);
const TOKENS_CSS_COLOR_LITERAL_RE =
  /(?:#[0-9a-f]{3,8}\b|\b(?:rgba?|hsla?|oklch|color-mix)\s*\()/i;

const INSTANT_MOTION_ZERO_VARS = new Set([
  "--mio-motion-fast",
  "--mio-motion-normal",
  "--mio-motion-slow",
  "--mio-press-duration",
  "--mio-view-fade-duration",
  "--mio-color-transition-duration",
]);

const ALLOWED_LOCAL_CSS_FALLBACK_VARS = new Set([
  "--mio-top-fade-color",
  "--mio-ink-card-accent",
  "--mio-swatch-fan-y",
  "--mio-settings-sticky-top",
]);
const ANY_MIO_VAR_FALLBACK_RE = /var\(\s*(--mio-[a-z0-9-]+)\s*,/gi;
const L1_ONLY_EXTERNAL_COLOR_JSON_RE =
  /\b(?:parseExternalColorPresetJson|validateExternalStylePackPayload|externalStylePackValidator|colorPresetJsonCodec)\b/g;
const L1_ONLY_COLOR_PRESET_SCHEMA_RE = /["'`]mio\.color\.preset\.v1["'`]/g;
const L2_FORBIDDEN_JSON_PARSE_RE = /\bJSON\s*\.\s*parse\s*\(/g;

const RESTRICTED_COLOR_SYMBOLS = new Map([
  [
    "getColorCatalogFacade",
    (normRel) =>
      normRel.startsWith("designsystem/core/") || COLOR_CATALOG_FACADE_ALLOWED_FILES.has(normRel),
  ],
  ["getColorSource", (normRel) => normRel.startsWith("designsystem/core/")],
  [
    "setRegisteredColorSystem",
    (normRel) =>
      normRel.startsWith("designsystem/core/") || normRel === "bootstrapStyleSystem.ts",
  ],
]);

function isInstantMotionSelector(selector) {
  const parts = String(selector ?? "")
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean);
  return parts.length > 0 && parts.every((p) => /\[data-motion-mode=["']instant["']\]/.test(p));
}

function resolveSpecToSrcRel(fromRel, rawSpecifier) {
  if (typeof rawSpecifier !== "string" || !rawSpecifier.trim()) return null;
  const cleanSpec = rawSpecifier.trim().split(/[?#]/, 1)[0].replace(/\\/g, "/");
  if (cleanSpec.startsWith("@/")) {
    return path.posix.normalize(cleanSpec.slice(2)).replace(/^\.\//, "");
  }
  if (cleanSpec.startsWith(".")) {
    return path.posix.normalize(path.posix.join(path.posix.dirname(fromRel), cleanSpec));
  }
  return null;
}

function classifyDesignSystemTier(normRel) {
  if (!normRel) return "external";
  if (normRel === "designsystem/color" || normRel.startsWith("designsystem/color/")) return "color";
  if (normRel === "designsystem/core" || normRel.startsWith("designsystem/core/")) return "core";
  if (normRel === "designsystem/packs" || normRel.startsWith("designsystem/packs/")) return "packs";
  if (normRel === "designsystem/components" || normRel.startsWith("designsystem/components/")) {
    return "components";
  }
  if (normRel === "designsystem/icons" || normRel.startsWith("designsystem/icons/")) return "icons";
  if (normRel === "designsystem/assets" || normRel.startsWith("designsystem/assets/")) return "assets";
  if (normRel === "designsystem/index.ts" || normRel === "designsystem/index") return "barrel";
  return "external";
}

function isTypeOnlyImportDecl(node) {
  const clause = node.importClause;
  if (!clause) return false;
  if (clause.isTypeOnly) return true;
  if (clause.name) return false;
  const nb = clause.namedBindings;
  if (!nb || ts.isNamespaceImport(nb)) return false;
  return nb.elements.length > 0 && nb.elements.every((el) => el.isTypeOnly);
}

function isTypeOnlyExportDecl(node) {
  if (node.isTypeOnly) return true;
  const ec = node.exportClause;
  if (!ec || ts.isNamespaceExport(ec)) return false;
  return ec.elements.length > 0 && ec.elements.every((el) => el.isTypeOnly);
}

/**
 * Gate #28 独立校验器：
 * - 28a：三层导入方向 + 外部模块禁穿透 `designsystem/{color,core,packs,components,icons}`（含相对路径与 `import()` 类型节点）；
 * - 28b：`getColorCatalogFacade` / `getColorSource` / `setRegisteredColorSystem` 严格白名单；
 * - 28c：全仓非 `packs/` CSS 禁静默 `--mio-*` 声明兜底（仅 `tokens.css` 30 条不变量与 `base.css` instant 0ms 覆写）及禁 `var(--mio-*, fallback)` 静态回退。
 */
export function findColorAndStyleTierLeaks(rel, rawText, existingSf = null) {
  const normRel = normalizeRelPath(rel);
  const hits = [];

  // 28c：全仓非 packs/ CSS 守门
  if (normRel.endsWith(".css")) {
    if (isPackOrKitCss(normRel)) return hits;
    const cleanCss = stripCssBlockComments(rawText);

    if (normRel === "designsystem/core/styles/tokens.css") {
      if (/\[data-mode\s*=/.test(cleanCss)) {
        hits.push(`${normRel} (28c: tokens.css forbids [data-mode=...] fallback blocks)`);
      }
      if (/\[data-style-kit\s*=/.test(cleanCss)) {
        hits.push(`${normRel} (28c: tokens.css forbids [data-style-kit=...] selectors)`);
      }
      iterCssRuleDeclarations(cleanCss, (prop, val) => {
        if (prop.startsWith("--")) {
          if (!TOKENS_CSS_ALLOWED_VARS.has(prop)) {
            hits.push(`${normRel} (28c: tokens.css forbids non-invariant variable "${prop}")`);
          } else if (TOKENS_CSS_COLOR_LITERAL_RE.test(val)) {
            hits.push(`${normRel} (28c: tokens.css forbids color literal in "${prop}: ${val}")`);
          }
        } else if (prop !== "color-scheme") {
          hits.push(`${normRel} (28c: tokens.css forbids non-invariant property "${prop}")`);
        }
      });
    } else if (normRel === "designsystem/core/styles/base.css") {
      iterCssRuleDeclarations(cleanCss, (prop, val, selector) => {
        if (!prop.startsWith("--mio-")) return;
        const okInstant =
          INSTANT_MOTION_ZERO_VARS.has(prop) &&
          val.trim().toLowerCase() === "0ms" &&
          isInstantMotionSelector(selector);
        if (!okInstant) {
          hits.push(
            `${normRel} (28c: base.css only allows instant-mode 0ms motion override, got "${prop}: ${val}" under "${selector}")`,
          );
        }
      });
    } else {
      iterCssRuleDeclarations(cleanCss, (prop, val) => {
        if (prop.startsWith("--mio-")) {
          hits.push(
            `${normRel} (28c: non-pack CSS forbids static --mio-* declaration "${prop}: ${val}")`,
          );
        }
      });
    }

    for (const m of cleanCss.matchAll(ANY_MIO_VAR_FALLBACK_RE)) {
      if (ALLOWED_LOCAL_CSS_FALLBACK_VARS.has(m[1].toLowerCase())) continue;
      hits.push(`${normRel} (28c: non-pack CSS forbids static fallback in var(${m[1]}, ...))`);
    }
    return hits;
  }

  if (!/\.(?:ts|tsx)$/.test(normRel)) return hits;

  const sf = existingSf ?? parseSourceFile(normRel, rawText);
  const lineOf = (pos) => sf.getLineAndCharacterOfPosition(pos).line + 1;
  const fromTier = classifyDesignSystemTier(normRel);

  // 28a/Wave1：外部配色 JSON 解析仅归属 L1 designsystem/color/，严禁在 core/、packs/ 或外部模块复辟/定义/直调/解析
  if (fromTier !== "color") {
    if (/(?:^|\/)externalStylePackValidator(?:\.[a-z]+)?$/i.test(normRel)) {
      hits.push(`${normRel} (28a: retired externalStylePackValidator is forbidden outside L1 color/)`);
    }
    const noCommentsForJsonGuard = stripComments(rawText, sf);
    for (const m of noCommentsForJsonGuard.matchAll(L1_ONLY_EXTERNAL_COLOR_JSON_RE)) {
      const ln = noCommentsForJsonGuard.slice(0, m.index).split("\n").length;
      hits.push(
        `${normRel}:${ln} (28a: external color JSON parser "${m[0]}" belongs exclusively to L1 designsystem/color/)`,
      );
    }
    for (const m of noCommentsForJsonGuard.matchAll(L1_ONLY_COLOR_PRESET_SCHEMA_RE)) {
      const ln = noCommentsForJsonGuard.slice(0, m.index).split("\n").length;
      hits.push(
        `${normRel}:${ln} (28a: external color preset schema literal ${m[0]} belongs exclusively to L1 designsystem/color/)`,
      );
    }
    if (fromTier === "core" || fromTier === "packs") {
      for (const m of noCommentsForJsonGuard.matchAll(L2_FORBIDDEN_JSON_PARSE_RE)) {
        const ln = noCommentsForJsonGuard.slice(0, m.index).split("\n").length;
        hits.push(
          `${normRel}:${ln} (28a: JSON.parse is forbidden in designsystem/${fromTier}/ — external JSON parsing belongs exclusively to L1 color/)`,
        );
      }
    }
  }

  // 28c（TS/TSX 同步封口）：非 packs/ 源码中的内联 CSS 字符串同样禁止 var(--mio-*, fallback) 静态回退
  if (fromTier !== "packs") {
    const noComments = stripComments(rawText, sf);
    for (const m of noComments.matchAll(ANY_MIO_VAR_FALLBACK_RE)) {
      if (ALLOWED_LOCAL_CSS_FALLBACK_VARS.has(m[1].toLowerCase())) continue;
      const ln = noComments.slice(0, m.index).split("\n").length;
      hits.push(`${normRel}:${ln} (28c: non-pack TS/TSX forbids inline CSS fallback in var(${m[1]}, ...))`);
    }
  }

  const checkEdge = (specExpr, pos, { isTypeOnly }) => {
    const rawSpec = extractStaticModuleSpec(specExpr);
    if (!rawSpec) return;
    const targetNorm = resolveSpecToSrcRel(normRel, rawSpec);
    if (!targetNorm) return;
    const targetTier = classifyDesignSystemTier(targetNorm);
    const line = lineOf(pos);

    if (fromTier === "color") {
      if (targetTier === "packs") {
        hits.push(`${normRel}:${line} (28a: color/ must not import packs/ "${rawSpec}")`);
      } else if (
        !isTypeOnly &&
        (targetTier === "core" ||
          targetTier === "components" ||
          targetTier === "icons" ||
          targetTier === "barrel")
      ) {
        hits.push(
          `${normRel}:${line} (28a: color/ forbids runtime import from ${targetTier}/ "${rawSpec}" — use import type only)`,
        );
      }
      return;
    }

    if (fromTier === "core") {
      if (targetTier === "color" || targetTier === "packs") {
        hits.push(`${normRel}:${line} (28a: core/ must not import ${targetTier}/ "${rawSpec}")`);
      }
      return;
    }

    if (fromTier === "components" || fromTier === "icons" || fromTier === "barrel") {
      if (targetTier === "color" || targetTier === "packs") {
        hits.push(`${normRel}:${line} (28a: ${fromTier} must not import ${targetTier}/ "${rawSpec}")`);
      }
      return;
    }

function classifyDesktopPackIdentity(normRel) {
  const parts = normRel.split("/");
  if (parts[0] !== "designsystem" || parts[1] !== "packs") return null;
  const dir = parts[2];
  if (!dir) return null;
  if (dir !== "dev") return dir;
  const file = (parts[3] ?? "").toLowerCase();
  if (!file || file === "index.ts" || file === "index.tsx") return null;
  if (file.includes("brutalist")) return "dev/brutalist";
  if (file.includes("eink")) return "dev/eink";
  return `dev/${file}`;
}

    if (fromTier === "packs") {
      if (targetTier === "color") {
        hits.push(`${normRel}:${line} (28a: packs/ must not import color/ "${rawSpec}")`);
      } else if (targetTier === "packs") {
        const fromPack = classifyDesktopPackIdentity(normRel);
        const targetPack = classifyDesktopPackIdentity(targetNorm);
        if (fromPack && targetPack && fromPack !== targetPack) {
          hits.push(
            `${normRel}:${line} (28a: packs/${fromPack}/ must not cross-import packs/${targetPack}/ "${rawSpec}")`,
          );
        }
      }
      return;
    }

    // 外部业务模块：严禁穿透 designsystem/{color,core,packs,components,icons,assets} 任一子路径（含相对路径与规范化别名），
    // 唯一例外为 bootstrapStyleSystem.ts 装配入口与 main.tsx 副作用导入 core/styles/index.css
    const isPenetratingSubpath =
      targetTier === "color" ||
      targetTier === "core" ||
      targetTier === "packs" ||
      targetTier === "components" ||
      targetTier === "icons" ||
      targetTier === "assets";
    if (!isPenetratingSubpath) return;
    if (normRel === "bootstrapStyleSystem.ts") return;
    if (normRel === "main.tsx" && targetNorm === "designsystem/core/styles/index.css") return;
    hits.push(
      `${normRel}:${line} (28a: external module must not penetrate designsystem/${targetTier}/ "${rawSpec}")`,
    );
  };

  const reportedSymbolPositions = new Set();
  const checkRestrictedSymbol = (symName, pos, detail) => {
    const allowCheck = RESTRICTED_COLOR_SYMBOLS.get(symName);
    if (!allowCheck || allowCheck(normRel)) return;
    const line = lineOf(pos);
    const key = `${symName}:${line}:${detail}`;
    if (reportedSymbolPositions.has(key)) return;
    reportedSymbolPositions.add(key);
    hits.push(`${normRel}:${line} (28b: ${symName} is forbidden in ${normRel} — ${detail})`);
  };

  const visit = (node) => {
    if (ts.isImportDeclaration(node) && node.moduleSpecifier) {
      checkEdge(node.moduleSpecifier, node.getStart(sf), {
        isTypeOnly: isTypeOnlyImportDecl(node),
      });
    } else if (ts.isExportDeclaration(node) && node.moduleSpecifier) {
      checkEdge(node.moduleSpecifier, node.getStart(sf), {
        isTypeOnly: isTypeOnlyExportDecl(node),
      });
    } else if (
      ts.isImportEqualsDeclaration(node) &&
      ts.isExternalModuleReference(node.moduleReference)
    ) {
      checkEdge(node.moduleReference.expression, node.getStart(sf), {
        isTypeOnly: false,
      });
    } else if (
      ts.isImportTypeNode(node) &&
      ts.isLiteralTypeNode(node.argument) &&
      ts.isStringLiteral(node.argument.literal)
    ) {
      checkEdge(node.argument.literal, node.getStart(sf), {
        isTypeOnly: true,
      });
    } else if (ts.isCallExpression(node)) {
      if (node.expression.kind === ts.SyntaxKind.ImportKeyword && node.arguments.length > 0) {
        checkEdge(node.arguments[0], node.getStart(sf), { isTypeOnly: false });
      } else if (
        ts.isIdentifier(node.expression) &&
        node.expression.text === "require" &&
        node.arguments.length > 0
      ) {
        checkEdge(node.arguments[0], node.getStart(sf), { isTypeOnly: false });
      }
    }

    if (ts.isImportSpecifier(node)) {
      checkRestrictedSymbol((node.propertyName ?? node.name).text, node.getStart(sf), "import specifier");
      return;
    } else if (ts.isExportSpecifier(node)) {
      checkRestrictedSymbol((node.propertyName ?? node.name).text, node.getStart(sf), "export specifier");
      return;
    } else if (ts.isPropertyAccessExpression(node)) {
      checkRestrictedSymbol(node.name.text, node.name.getStart(sf), "property access");
    } else if (ts.isElementAccessExpression(node)) {
      const key = extractStaticModuleSpec(node.argumentExpression);
      if (key) checkRestrictedSymbol(key, node.getStart(sf), "computed property access");
    } else if (ts.isBindingElement(node)) {
      const propName = node.propertyName
        ? ts.isIdentifier(node.propertyName)
          ? node.propertyName.text
          : extractStaticModuleSpec(
              ts.isComputedPropertyName(node.propertyName)
                ? node.propertyName.expression
                : node.propertyName,
            )
        : ts.isIdentifier(node.name)
          ? node.name.text
          : null;
      if (propName) checkRestrictedSymbol(propName, node.getStart(sf), "destructuring binding");
    } else if (ts.isIdentifier(node) && RESTRICTED_COLOR_SYMBOLS.has(node.text)) {
      const p = node.parent;
      const alreadyReported =
        (ts.isPropertyAccessExpression(p) && p.name === node) ||
        (ts.isImportSpecifier(p) && (p.name === node || p.propertyName === node)) ||
        (ts.isExportSpecifier(p) && (p.name === node || p.propertyName === node)) ||
        (ts.isBindingElement(p) && (p.name === node || p.propertyName === node));
      if (!alreadyReported) {
        checkRestrictedSymbol(node.text, node.getStart(sf), "identifier reference");
      }
    }

    ts.forEachChild(node, visit);
  };

  visit(sf);
  return hits;
}
const SHARED_SUBPATH_RE = /from\s+["']@\/shared\/[^"']+["']/;
const LEGACY_CLS_RE =
  /\b(?:PRIMARY_BTN_CLS|GHOST_BTN_CLS|DANGER_BTN_CLS|DANGER_SOLID_BTN_CLS|FIELD_CLS)\b/;
const RAW_NATIVE_SELECT_RE = /<select(?:\s|>)/;
export const BARE_VAR_FONT_SIZE_RE =
  /\btext-\[var\(--mio-(?:text-(?:2xs|xs|sm|base|md|lg|xl|2xl)|chat-font-size)\)\]/;
const RAW_SLOT_CLASS_RE =
  /(?<!var\(--)\bmio-slot-(?:panel|float|inset|assistant-bubble|user-bubble|composer|thinking|summary|code-block|details|image-block|snackbar-success|snackbar-error|bottom-bar|folded-box|folded-box-dialog|pill|card|card-selected|control-raised|control-inset|dialog-surface|dialog-inset|badge)\b/;

const BASELINE_CSS_VARS = [
  "--mio-touch-min",
  "--mio-dialog-min-w",
  "--mio-page-side-inset",
  "--mio-anchor-gap",
  "--mio-viewport-edge-gap",
  "--mio-avatar-size",
  "--mio-chat-avatar-size",
];

function camelToKebab(name) {
  return name.replace(/([A-Z])/g, (ch) => `-${ch.toLowerCase()}`);
}

function isValidPackRendererConsumer(rel) {
  if (!rel.startsWith("designsystem/packs/")) return false;
  if (rel.startsWith("designsystem/packs/dev/")) return false;
  if (/(?:Surface|Palette|Pins)\.ts$/.test(rel)) return false;
  if (/(?:^|\/)index\.tsx?$/.test(rel)) return false;
  return (
    /^designsystem\/packs\/.+\/(?:controls|composites|chrome|chatStage)\//.test(rel) ||
    /DesktopShell\.tsx$/.test(rel)
  );
}

export function findDesktopSurfaceAndBaselineZeroWriteOnlyLeaks(srcDir) {
  const leaks = [];
  const surfaceEnginePath = path.join(srcDir, "designsystem/core/surfaceEngine.ts");
  if (!fs.existsSync(surfaceEnginePath)) {
    leaks.push("designsystem/core/surfaceEngine.ts (missing surfaceEngine.ts fail-closed)");
    return leaks;
  }
  const engineSrc = fs.readFileSync(surfaceEnginePath, "utf8");
  const mSlots = engineSrc.match(/export\s+const\s+SURFACE_SLOTS\s*=\s*\[([\s\S]*?)\]\s*as\s+const/);
  if (!mSlots) {
    leaks.push("designsystem/core/surfaceEngine.ts (cannot parse SURFACE_SLOTS fail-closed)");
    return leaks;
  }
  const slots = [...mSlots[1].matchAll(/["']([a-zA-Z0-9_]+)["']/g)].map((m) => m[1]);
  if (slots.length !== 21) {
    leaks.push(`designsystem/core/surfaceEngine.ts (SURFACE_SLOTS must be strictly 21 slots, got ${slots.length})`);
  }

  const slotExcluded = new Set([
    "designsystem/core/surfaceEngine.ts",
    "designsystem/components/Surface.tsx",
    "designsystem/core/styles/surfaces.css",
    "designsystem/core/stylePackValidation.ts",
    "designsystem/core/stylePackApplier.ts",
    "designsystem/core/stylePack.ts",
  ]);
  const baselineExcluded = new Set([
    "designsystem/core/styleKitCssCompiler.ts",
    "designsystem/core/styles/index.css",
  ]);

  const prodEntries = [];
  const collect = (dir) => {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const full = path.join(dir, entry.name);
      if (entry.isDirectory()) {
        if (entry.name === "__tests__") continue;
        collect(full);
      } else if (/\.(?:ts|tsx|css)$/.test(entry.name) && !entry.name.includes(".test.")) {
        const rel = normalizeRelPath(path.relative(srcDir, full));
        if (rel.startsWith("api/generated/")) continue;
        if (rel.startsWith("designsystem/packs/") && !isValidPackRendererConsumer(rel)) continue;
        prodEntries.push({ rel, full, raw: null, cleanText: null });
      }
    }
  };
  collect(srcDir);

  const getRaw = (entry) => {
    if (entry.raw === null) entry.raw = fs.readFileSync(entry.full, "utf8");
    return entry.raw;
  };
  const getCleanText = (entry) => {
    if (entry.cleanText === null) {
      const raw = getRaw(entry);
      entry.cleanText = entry.rel.endsWith(".css") ? stripCssBlockComments(raw) : stripComments(raw);
    }
    return entry.cleanText;
  };

  for (const slot of slots) {
    const kebab = camelToKebab(slot);
    const consumerRe = new RegExp(
      `(?:\\bslot\\s*=\\s*(?:["']${slot}["']|\\{[^\\n}]*["']${slot}["'][^\\n}]*\\})|\\bsurfaceSlot\\s*=\\s*(?:["']${slot}["']|\\{[^\\n}]*["']${slot}["'][^\\n}]*\\})|\\bsurfaceSlotClass\\s*\\(\\s*["']${slot}["']|\\bmio-slot-${kebab}\\b|--mio-slot-${kebab}-)`,
    );
    const consumed = prodEntries.some((entry) => {
      if (slotExcluded.has(entry.rel)) return false;
      const raw = getRaw(entry);
      if (!raw.includes(slot) && !raw.includes(kebab)) return false;
      return consumerRe.test(getCleanText(entry));
    });
    if (!consumed) {
      leaks.push(`surfaceSlot:${slot} (28c: Write-Only surface slot has 0 production consumers outside definitions)`);
    }
  }

  for (const cssVar of BASELINE_CSS_VARS) {
    const varRe = new RegExp(`var\\(\\s*${cssVar}\\b`);
    const consumed = prodEntries.some((entry) => {
      if (baselineExcluded.has(entry.rel)) return false;
      const raw = getRaw(entry);
      if (!raw.includes(cssVar)) return false;
      return varRe.test(getCleanText(entry));
    });
    if (!consumed) {
      leaks.push(`baseline:${cssVar} (28c: Write-Only baseline CSS var has 0 production var() consumers)`);
    }
  }

  return leaks;
}
const WHOLE_STORE_RE = /\buse[A-Z][A-Za-z]+Store\s*\(\s*\)/;
const HARDCODED_ASSET_PATH_RE = /["'`]\/(?:icons|pet_packs)\//;
const SILENT_CATCH_RE =
  /\bcatch\s*(?:\([^)]*\))?\s*\{\s*\}|\.catch\s*\(\s*(?:\([^)]*\)|[A-Za-z_$][\w$]*)\s*=>\s*(?:\{\s*\}|undefined)\s*\)/;
const RAW_STORAGE_RE = /\b(?:localStorage|sessionStorage)\./;
const NUMBER_SNAPBACK_RE = /\b(?:Number|parseInt|parseFloat)\s*\([^)]*\.value[^)]*\)\s*\|\|/;
const RAW_MODEL_OPTION_MAP_RE =
  /\b(?:chatModels|imageModels|embeddingModels|rerankModels|modelList)\.map\s*\([^)]*\)\s*=>[\s\S]{0,120}<option\b/;
const SELECTED_CSS_ACCENT_BG_RE =
  /\.mio-(?:select-option-selected|option-row-selected|choice-chip-selected|select-inline-open)\s*\{[^}]*background(?:-color)?\s*:[^;]*--mio-accent-soft/i;
// 23. 禁止在 TSX 中裸写全局风格槽位对应的字面量像素/rem 或 Tailwind 内置固定字号/圆角刻度（G1 字号、G2 圆角、G3 间距含负边距与逻辑方向、G4/G5 标准控件高与 size、G6 固定弹层宽 360~999px、裸 safe-area 像素）
export const HARDCODED_TSX_SIZE_RE =
  /(?<![\w-])(?:(?:sm|md|lg|xl|2xl|hover|focus|focus-visible|active|disabled|dark|group-hover|peer-hover|before|after):)*(?:text-\[(?:length:)?(?:\d+(?:\.\d+)?|\.\d+)(?:px|rem)\]|text-(?:xs|sm|base|lg|xl|2xl|3xl|4xl)(?![\w-])|rounded(?:-[trblse]{1,2})?-\[(?:\d+(?:\.\d+)?|\.\d+)(?:px|rem)\]|rounded(?:-[trblse]{1,2})?-(?:xs|sm|md|lg|xl|2xl|3xl)(?![\w-])|-?(?:p|px|py|pt|pr|pb|pl|ps|pe|m|mx|my|mt|mr|mb|ml|ms|me|gap|gap-x|gap-y|space-x|space-y)-\[(?:\d+(?:\.\d+)?|\.\d+)(?:px|rem)\]|size-\[(?:\d+(?:\.\d+)?|\.\d+)(?:px|rem)\]|(?:h|min-h)-\[(?:28|32|36|40|44)px\]|(?:w|max-w)-\[(?:3[6-9]\d|[4-9]\d\d)px\])|max\(\s*(?:\d+(?:\.\d+)?|\.\d+)px\s*,\s*env\(safe-area-inset-/;
// 23b. 禁止在非 Token/非风格包 CSS 规则属性中直接裸写非零尺寸 px/rem（仅允许写在 `--mio-*:` 全局槽位或 `--_*:` 组件私有变量声明内，且禁止 var() 回退值夹带像素）
const CSS_LAYOUT_SIZE_PROP_NAME_RE =
  /^(?:width|min-width|max-width|inline-size|min-inline-size|max-inline-size|height|min-height|max-height|block-size|min-block-size|max-block-size|padding(?:-(?:top|right|bottom|left|inline|block|inline-start|inline-end|block-start|block-end))?|margin(?:-(?:top|right|bottom|left|inline|block|inline-start|inline-end|block-start|block-end))?|(?:row-|column-)?gap|font-size|border(?:-(?:top|bottom)-(?:left|right))?-radius|border(?:-(?:top|right|bottom|left))?(?:-width)?|outline(?:-width|-offset)?|top|right|bottom|left|inset(?:-(?:inline|block)(?:-(?:start|end))?)?)$/i;
const CSS_NONZERO_LENGTH_RE =
  /(?<![\w.])(?!0+(?:\.0+)?(?:px|rem)\b)(?:\d+(?:\.\d+)?|\.(?!0+(?:px|rem)\b)\d+)(?:px|rem)\b/i;

export function findTsxHardcodedSizes(tsxCode) {
  const code = stripComments(tsxCode);
  const re = new RegExp(HARDCODED_TSX_SIZE_RE.source, "g");
  return Array.from(code.matchAll(re), (m) => m[0]);
}

export function findCssHardcodedSizes(cssText, { allowPrivateVars = true } = {}) {
  const clean = stripCssBlockComments(cssText);
  const hits = [];
  const blockStack = [];
  let token = "";
  let parenDepth = 0;
  let quote = "";

  const inCheckableRule = () => blockStack.includes("rule") && !blockStack.includes("keyframes");

  const inspectDecl = (rawDecl) => {
    const decl = rawDecl.trim();
    if (!decl || decl.startsWith("@")) return;
    const colonIdx = decl.indexOf(":");
    if (colonIdx <= 0) return;
    const prop = decl.slice(0, colonIdx).trim();
    const val = decl.slice(colonIdx + 1).trim();
    if (!prop || !val) return;
    if (prop.startsWith("--")) {
      const allowed = prop.startsWith("--mio-") || (allowPrivateVars && prop.startsWith("--_"));
      if (!allowed && CSS_NONZERO_LENGTH_RE.test(val)) {
        hits.push(`${prop}: ${val}`);
      }
      return;
    }
    if (CSS_LAYOUT_SIZE_PROP_NAME_RE.test(prop) && CSS_NONZERO_LENGTH_RE.test(val)) {
      hits.push(`${prop}: ${val}`);
    }
  };

  for (let i = 0; i < clean.length; i++) {
    const ch = clean[i];
    if (quote) {
      token += ch;
      if (ch === "\\" && i + 1 < clean.length) {
        token += clean[++i];
      } else if (ch === quote) {
        quote = "";
      }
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
      const inKeyframes = blockStack.includes("keyframes");
      if (inKeyframes || /^@(?:-\w+-)?keyframes\b/i.test(header)) {
        blockStack.push("keyframes");
      } else if (/^@(?:media|container|supports|layer|scope|document)\b/i.test(header)) {
        blockStack.push("at");
      } else {
        blockStack.push("rule");
      }
      token = "";
      continue;
    }
    if (parenDepth === 0 && ch === ";") {
      if (inCheckableRule()) inspectDecl(token);
      token = "";
      continue;
    }
    if (parenDepth === 0 && ch === "}") {
      if (inCheckableRule()) inspectDecl(token);
      blockStack.pop();
      token = "";
      continue;
    }
    token += ch;
  }
  return hits;
}

const UNIFIED_SELECTION_FILES = new Set([
  "designsystem/components/OptionRow.tsx",
  "designsystem/components/ChoiceChip.tsx",
  "designsystem/components/ListRow.tsx",
  "designsystem/components/IconButton.tsx",
  "designsystem/components/EntityCard.tsx",
  "features/chat/composer/ComposerModelPopover.tsx",
  "features/chat/composer/ConfigBoxPopover.tsx",
  "features/chat/composer/SessionViewPopover.tsx",
  "features/chat/composer/ComposerAttachMenu.tsx",
  "features/chat/composer/InAppFilesModal.tsx",
  "features/chat/composer/sessionConfig/SessionConfigModal.tsx",
  "features/chat/composer/sessionConfig/SessionBindingTab.tsx",
  "features/automation/AutomationEditorPanel.tsx",
  "features/automation/AutomationTriggerFields.tsx",
  "features/pets/PetCanvasStage.tsx",
  "features/provider/ModelEditorPanel.tsx",
  "features/provider/ModelThinkingEditor.tsx",
  "features/provider/ProviderModelsTab.tsx",
  "features/provider/VoiceGeminiPanel.tsx",
  "features/prompts/RegexEditorPanel.tsx",
  "features/prompts/RegexGroupsCard.tsx",
  "features/settings/PreferenceColorCard.tsx",
  "features/settings/PreferenceFontPanel.tsx",
  "features/skill/SkillFilesPanel.tsx",
  "features/tools/WebSearchPanel.tsx",
  "shared/hostfs/HostDirectoryBrowserPanel.tsx",
]);

const SETTINGS_MODAL_MODULES = new Set([
  "settings",
  "assistant",
  "provider",
  "prompts",
  "tools",
  "knowledge",
  "skill",
  "memory",
  "automation",
  "container",
  "data",
  "debug",
]);
// 唯一白名单：媒体管理只读大图灯箱
const SETTINGS_MODAL_WHITELIST = new Set(["features/data/MediaSection.tsx"]);

function createEmptyGateResults() {
  return {
    fetchLeaks: [],
    iconLeaks: [],
    hoverLeaks: [],
    over600: [],
    cssOver600: [],
    surfaceLeaks: [],
    designsystemPurity: [],
    sharedPurity: [],
    crossFeatureLeaks: [],
    hardcodedColorLeaks: [],
    settingsTreeDepthLeaks: [],
    settingsModalLeaks: [],
    dsBarrelLeaks: [],
    sharedBarrelLeaks: [],
    legacyDispatchLeaks: [],
    wholeStoreLeaks: [],
    assetPathLeaks: [],
    silentCatchLeaks: [],
    scrollJankLeaks: [],
    rawStorageLeaks: [],
    numberSnapbackLeaks: [],
    selectionMenuLeaks: [],
    hardcodedSizeLeaks: [],
    styleSocketLeaks: [],
    rawImgLeaks: [],
    stylePurityLeaks: [],
    devPackIsolationLeaks: [],
    colorAndStyleTierLeaks: [],
  };
}

/** Fail-Closed 守门：禁止已清退的 `desktop/scripts/style-pack-baseline.json` 残留或复辟。 */
export function checkNoLegacyStylePackBaseline(baselineFilePath = stylePackBaselinePath) {
  if (baselineFilePath && fs.existsSync(baselineFilePath)) {
    return [
      `desktop/scripts/style-pack-baseline.json must not exist (baseline retired; full codebase requires strict 0 violations)`,
    ];
  }
  return [];
}

/**
 * 机械检查 `SETTINGS_ROUTE_TREE` 嵌套深度（1 级分组 -> 2 级业务页，严禁出现 3 级 `children:`）。
 */
function checkSettingsRouteTreeDepth(rel, text, results) {
  const start = text.indexOf("export const SETTINGS_ROUTE_TREE");
  if (start === -1) {
    results.settingsTreeDepthLeaks.push(`${rel} (missing SETTINGS_ROUTE_TREE)`);
    return;
  }
  const openIdx = text.indexOf("[", start);
  if (openIdx === -1) return;

  let depth = 0;
  let inStr = null;
  let inLineComment = false;
  let inBlockComment = false;
  let endIdx = -1;
  let cleaned = "";
  for (let i = openIdx; i < text.length; i++) {
    const ch = text[i];
    const next = text[i + 1];
    if (inLineComment) {
      if (ch === "\n") {
        inLineComment = false;
        cleaned += "\n";
      }
      continue;
    }
    if (inBlockComment) {
      if (ch === "*" && next === "/") {
        inBlockComment = false;
        i++;
      }
      continue;
    }
    if (inStr) {
      if (ch === "\\") {
        i++;
        continue;
      }
      if (ch === inStr) inStr = null;
      continue;
    }
    if (ch === "/" && next === "/") {
      inLineComment = true;
      i++;
      continue;
    }
    if (ch === "/" && next === "*") {
      inBlockComment = true;
      i++;
      continue;
    }
    if (ch === '"' || ch === "'" || ch === "`") {
      inStr = ch;
      continue;
    }
    cleaned += ch;
    if (ch === "[") depth++;
    else if (ch === "]") {
      depth--;
      if (depth === 0) {
        endIdx = i;
        break;
      }
    }
  }
  if (endIdx === -1) return;

  let bracketDepth = 0;
  for (let i = 0; i < cleaned.length; i++) {
    const ch = cleaned[i];
    if (ch === "[") bracketDepth++;
    else if (ch === "]") bracketDepth--;
    else if (cleaned.startsWith("children", i)) {
      const prev = cleaned[i - 1] ?? "";
      const after = cleaned.slice(i + 8);
      if (!/[A-Za-z0-9_$]/.test(prev) && /^\s*:\s*\[/.test(after) && bracketDepth >= 2) {
        results.settingsTreeDepthLeaks.push(
          `${rel} (nested children at array depth ${bracketDepth + 1})`,
        );
      }
    }
  }
}

/** Fail-Closed 守门：禁止 `package.json` 复辟已退场的 `lucide-react` 依赖。 */
export function checkNoForbiddenPackageDeps(packageJsonPath) {
  if (!packageJsonPath || !fs.existsSync(packageJsonPath)) {
    return [`package.json missing fail-closed (${packageJsonPath})`];
  }
  let parsed;
  try {
    parsed = JSON.parse(fs.readFileSync(packageJsonPath, "utf8"));
  } catch (err) {
    return [`package.json unparseable fail-closed (${String(err)})`];
  }
  const leaks = [];
  for (const field of [
    "dependencies",
    "devDependencies",
    "peerDependencies",
    "optionalDependencies",
  ]) {
    const deps = parsed?.[field];
    if (
      deps &&
      typeof deps === "object" &&
      Object.prototype.hasOwnProperty.call(deps, "lucide-react")
    ) {
      leaks.push(`package.json (${field} forbids retired dependency "lucide-react")`);
    }
  }
  return leaks;
}

/** 运行全量 28+31 条 Desktop 架构门禁（支持注入临时目录、基线与 package.json 路径供真入口端到端自测）。 */
export function runDesktopGates({
  srcDir = srcRoot,
  baselineFilePath = stylePackBaselinePath,
  packageJsonPath,
} = {}) {
  const results = createEmptyGateResults();
  const isLiveSrc = path.resolve(srcDir) === path.resolve(srcRoot);

  // Fail-Closed：磁盘上严禁残留退役目录/文件与旧 Ratchet 基线文件
  results.styleSocketLeaks.push(...findForbiddenLegacyFilesOnDisk(srcDir));
  results.stylePurityLeaks.push(...checkNoLegacyStylePackBaseline(baselineFilePath));

  // Gate #3 (Wave 6): 校核 desktop/package.json 零 lucide-react 依赖
  const resolvedPkgPath =
    packageJsonPath ??
    (isLiveSrc
      ? path.resolve(srcRoot, "..", "package.json")
      : fs.existsSync(path.resolve(srcDir, "..", "package.json"))
        ? path.resolve(srcDir, "..", "package.json")
        : null);
  if (resolvedPkgPath) {
    results.iconLeaks.push(...checkNoForbiddenPackageDeps(resolvedPkgPath));
  }

  function walk(dir) {
    if (!fs.existsSync(dir)) return;
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const full = path.join(dir, entry.name);
      const rel = path.relative(srcDir, full).replace(/\\/g, "/");
      if (entry.isDirectory()) {
        if (rel === "api/generated" || entry.name === "__tests__") continue;
        walk(full);
        continue;
      }
      if (isStylePurityExcludedPath(rel)) continue;

      if (entry.name.endsWith(".css")) {
        const cssRaw = fs.readFileSync(full, "utf8");
        const cssLines = cssRaw.split(/\r?\n/);
        // 9. 非 packs/ CSS 禁止散落硬编码色值（含命名色 white/black/... 与简写/渐变色）
        const cleanCssForColor = stripCssBlockComments(cssRaw);
        if (
          !isPackOrKitCss(rel) &&
          (HARDCODED_COLOR_RE.test(cleanCssForColor) ||
            hasHardcodedNamedColorInCss(cleanCssForColor))
        ) {
          results.hardcodedColorLeaks.push(rel);
        }
        // 15. CSS 单文件 ≤ 600 行硬门
        if (cssLines.length > 600) {
          results.cssOver600.push(`${rel} (${cssLines.length})`);
        }
        // 19. 列表/卡片 CSS 禁止静态常驻 will-change 导致冷启动合成层爆炸
        if (
          rel !== "designsystem/core/styles/controls.css" &&
          rel !== "designsystem/core/styles/lockscreen.css" &&
          /\bwill-change\s*:/.test(stripCssBlockComments(cssRaw))
        ) {
          results.scrollJankLeaks.push(`${rel} (static will-change)`);
        }
        // 22a. 禁止在 controls.css 为全局选项选中态套回 --mio-accent-soft 外层背景框
        if (
          rel === "designsystem/core/styles/controls.css" &&
          SELECTED_CSS_ACCENT_BG_RE.test(stripCssBlockComments(cssRaw))
        ) {
          results.selectionMenuLeaks.push(`${rel} (selected option accent-soft background)`);
        }
        // 23b. 禁止 CSS 规则属性裸写非零尺寸像素（tokens.css / packs/**/*.css 仅豁免 --mio-* 变量声明表，组件 CSS 仅豁免 --mio-* / --_*）
        if (rel !== "designsystem/core/styles/index.css") {
          const cssHits = findCssHardcodedSizes(cssRaw, {
            allowPrivateVars: !isStylePinTableCss(rel),
          });
          if (cssHits.length > 0) {
            results.hardcodedSizeLeaks.push(`${rel} (${cssHits.slice(0, 3).join("; ")})`);
          }
        }
        // 24b. CSS 风格插槽纯度、防复辟与零魔法 z-index 守门
        results.styleSocketLeaks.push(...findDesktopStyleSocketLeaks(rel, cssRaw));
        // 26. 全仓生产源码视觉纯度严格 0 容忍（零基线豁免）
        results.stylePurityLeaks.push(...scanStylePurityForFile(rel, cssRaw));
        // 27. Dev 试金石风格包隔离守门
        results.devPackIsolationLeaks.push(...findDevPackIsolationLeaks(rel, cssRaw));
        // 28c. tokens.css 零静态色彩/流色/风格默认兜底守门
        results.colorAndStyleTierLeaks.push(...findColorAndStyleTierLeaks(rel, cssRaw));
        continue;
      }
      if (!/\.(?:ts|tsx)$/.test(entry.name)) continue;

      const text = fs.readFileSync(full, "utf8");
      const sf = parseSourceFile(rel, text);
      const code = stripComments(text, sf);
      const lines = text.split(/\r?\n/);

      // 1. 生产 TS/TSX 单文件 ≤ 600 行硬门
      if (lines.length > 600) {
        results.over600.push(`${rel} (${lines.length})`);
      }
      // 2. api/ 外禁止裸 fetch(
      if (!rel.startsWith("api/") && /\bfetch\s*\(/.test(code)) {
        results.fetchLeaks.push(rel);
      }
      // 3. 全仓 100% 禁止直引 lucide-react（Wave 6 彻底退场，零目录豁免）
      if (code.includes("lucide-react")) {
        results.iconLeaks.push(rel);
      }
      // 4. 全仓禁止 hover:bg-
      if (/\bhover:bg-/.test(code)) {
        results.hoverLeaks.push(rel);
      }
      // 5. 全仓禁止内联 backdrop-blur-、旧表面别名与手写大圆角表面
      if (
        /\bbackdrop-blur-/.test(code) ||
        /\bmio-(?:glass|card|pill-surface)\b/.test(code) ||
        (!rel.startsWith("designsystem/") && AD_HOC_CARD_RE.test(code))
      ) {
        results.surfaceLeaks.push(rel);
      }
      // 6. designsystem/ 零业务/壳体/状态/Tauri 反向依赖
      if (rel.startsWith("designsystem/") && DS_FORBIDDEN_RE.test(code)) {
        results.designsystemPurity.push(rel);
      }
      // 7. shared/ 零 shell/ 或 features/ 反向依赖
      if (rel.startsWith("shared/") && SHARED_FORBIDDEN_RE.test(code)) {
        results.sharedPurity.push(rel);
      }
      // 8. features/<A> 严禁跨模块 import features/<B>
      if (rel.startsWith("features/")) {
        const ownFeat = rel.split("/")[1];
        for (const m of code.matchAll(FEATURE_IMPORT_RE)) {
          const targetFeat = m[1];
          if (targetFeat !== ownFeat) {
            results.crossFeatureLeaks.push(`${rel} -> features/${targetFeat}`);
          }
        }
        // 11. 设置及各业务模块严禁使用编辑弹窗 ModalDialog（仅白名单只读图片灯箱）
        if (
          SETTINGS_MODAL_MODULES.has(ownFeat) &&
          !SETTINGS_MODAL_WHITELIST.has(rel) &&
          /\bModalDialog\b/.test(code)
        ) {
          results.settingsModalLeaks.push(rel);
        }
      }
      // 9. 禁止散落硬编码黑白、色板类、函数色、十六进制与裸命名色（仅允许 designsystem/color/、designsystem/packs/、渐变/光学原语、桌宠预设表与行级 optical-color 光学标注；Wave 6 已移除 styleKitCssCompiler.ts 豁免）
      if (
        !rel.startsWith("designsystem/color/") &&
        !rel.startsWith("designsystem/packs/") &&
        rel !== "designsystem/core/gradients.ts" &&
        rel !== "designsystem/core/surfaceLighting.ts" &&
        rel !== "features/pets/core/builtInMioPack.ts" &&
        (HARDCODED_COLOR_RE.test(code) ||
          HARDCODED_NAMED_COLOR_TSX_RE.test(stripOpticalColorAnnotatedLines(rel, text, code)))
      ) {
        results.hardcodedColorLeaks.push(rel);
      }
      // 10. 设置导航树严格最多 2 级（1 级分组 + 2 级业务页，禁止 3 级 children）
      if (rel === "shell/routeRegistry.ts") {
        checkSettingsRouteTreeDepth(rel, text, results);
      }
      // 12. 外部模块一律从 `@/designsystem` 总出口导入（仅放行唯一装配点 bootstrapStyleSystem.ts 与 main.tsx 样式表入口）
      if (!rel.startsWith("designsystem/") && rel !== "bootstrapStyleSystem.ts") {
        for (const m of code.matchAll(DS_SUBPATH_SPEC_RE)) {
          if (rel === "main.tsx" && m[1] === MAIN_ALLOWED_DS_CSS_SPEC) continue;
          results.dsBarrelLeaks.push(`${rel} (${m[1]})`);
        }
      }
      // 13. 外部模块一律从 `@/shared` 总出口导入（禁止穿透子路径）
      if (!rel.startsWith("shared/") && SHARED_SUBPATH_RE.test(code)) {
        results.sharedBarrelLeaks.push(rel);
      }
      // 14. 外部模块禁止手写旧 *_CLS 常量、裸 mio-slot-* 类名；全仓禁止原生 <select> 与不带 length: 的字号变量
      if (
        RAW_NATIVE_SELECT_RE.test(code) ||
        BARE_VAR_FONT_SIZE_RE.test(code) ||
        (!rel.startsWith("designsystem/") &&
          (LEGACY_CLS_RE.test(code) || RAW_SLOT_CLASS_RE.test(code)))
      ) {
        results.legacyDispatchLeaks.push(rel);
      }
      // 16. 禁止无 selector 裸调 useXxxStore() 全量订阅引发流式整壳重渲染
      if (WHOLE_STORE_RE.test(code)) {
        results.wholeStoreLeaks.push(rel);
      }
      // 17. 禁止在 assetRegistry 外硬编码 `/icons/` 或 `/pet_packs/` 静态路径
      if (!rel.startsWith("designsystem/assets/") && HARDCODED_ASSET_PATH_RE.test(code)) {
        results.assetPathLeaks.push(rel);
      }
      // 18. 全仓禁止无原因注释且无处理的裸空 catch {} 或 .catch(() => {}) / .catch(() => undefined) 静默吞错
      if (SILENT_CATCH_RE.test(text)) {
        results.silentCatchLeaks.push(rel);
      }
      // 20. 全仓统一走 store/safeStorage.ts，禁止裸调 localStorage/sessionStorage
      if (rel !== "store/safeStorage.ts" && RAW_STORAGE_RE.test(code)) {
        results.rawStorageLeaks.push(rel);
      }
      // 21. 禁止受控数值输入框写 `Number(e.target.value) || N`
      if (NUMBER_SNAPBACK_RE.test(code)) {
        results.numberSnapbackLeaks.push(rel);
      }
      // 22. 全局选择态与模型选择器收口防回归
      if (
        (UNIFIED_SELECTION_FILES.has(rel) && code.includes("var(--mio-accent-soft)")) ||
        (rel.startsWith("features/") && RAW_MODEL_OPTION_MAP_RE.test(code))
      ) {
        results.selectionMenuLeaks.push(rel);
      }
      // 23. 全局尺寸槽位铁律
      if (HARDCODED_TSX_SIZE_RE.test(code)) {
        const m = code.match(HARDCODED_TSX_SIZE_RE);
        results.hardcodedSizeLeaks.push(`${rel} (${m?.[0] ?? "size"})`);
      }
      // 24a. CPU 风格插槽、退役导入防复辟与零魔法 z-index 守门
      results.styleSocketLeaks.push(...findDesktopStyleSocketLeaks(rel, text, sf));
      // 25. 全仓动态与图标图像统一走 `<ImageWithFallback>`
      if (
        entry.name.endsWith(".tsx") &&
        rel !== "designsystem/components/ImageWithFallback.tsx" &&
        /<img\b/.test(code)
      ) {
        results.rawImgLeaks.push(rel);
      }
      // 26. 全仓生产源码视觉纯度严格 0 容忍（零基线豁免）
      results.stylePurityLeaks.push(...scanStylePurityForFile(rel, text, sf));
      // 27. Dev 试金石风格包隔离守门
      results.devPackIsolationLeaks.push(...findDevPackIsolationLeaks(rel, text));
      // 28. 三层色彩与风格包物理隔离（28a 导入方向 + 28b ColorCatalogFacade 白名单）
      results.colorAndStyleTierLeaks.push(...findColorAndStyleTierLeaks(rel, text, sf));
    }
  }

  walk(srcDir);

  // 28c (Wave 2): 21 表面槽与 7 项 OS baselines 零 Write-Only 消费守门
  if (
    path.resolve(srcDir) === path.resolve(srcRoot) ||
    fs.existsSync(path.join(srcDir, "designsystem/core/surfaceEngine.ts"))
  ) {
    results.colorAndStyleTierLeaks.push(...findDesktopSurfaceAndBaselineZeroWriteOnlyLeaks(srcDir));
  }

  // 29A & 29B (Wave 3): B 类模板零样式 + A 类 Controls(19)/Composites(15) 零 Write-Only 与外部零 Default* 绕过
  if (
    path.resolve(srcDir) === path.resolve(srcRoot) ||
    fs.existsSync(path.join(srcDir, "designsystem/core/stylePackComposites.ts"))
  ) {
    results.colorAndStyleTierLeaks.push(...findBClassTemplateStyleLeaks(srcDir));
    results.colorAndStyleTierLeaks.push(...findControlAndCompositeSlotLeaks(srcDir));
  }

  // 30 (Wave 4 -> Wave 6 G-W6-7): 全仓 6 套 Desktop StylePack 888/888 TSX + 121/121 明暗 CSS 引脚零默认回落锁
  if (
    isLiveSrc ||
    fs.existsSync(path.join(srcDir, "designsystem/packs/fluid/index.ts"))
  ) {
    results.colorAndStyleTierLeaks.push(...findAllPacksSelfSupplyLeaks(srcDir));
  } else if (fs.existsSync(path.join(srcDir, "designsystem/packs/m3e/index.ts"))) {
    results.colorAndStyleTierLeaks.push(...findM3eSelfSupplyLeaks(srcDir));
  }

  // 31 (Wave 6 G-W6-8): L2A 零默认物理清零与 StylePack 编译期非可选强锁
  if (isLiveSrc || fs.existsSync(path.join(srcDir, "designsystem/core/stylePack.ts"))) {
    results.colorAndStyleTierLeaks.push(...findWave6L2aPurgeAndLockLeaks(srcDir));
  }

  const ok = Object.values(results).every((list) => list.length === 0);
  return { ok, results };
}

const isMain = process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url);
if (isMain) {
  const { ok, results } = runDesktopGates();
  for (const [name, list] of Object.entries(results)) {
    console.log(`${name}=${list.length}${list.length ? ` [${list.join(", ")}]` : ""}`);
  }
  if (!ok) {
    console.error("DESKTOP ARCHITECTURE GATES FAILED");
    process.exit(1);
  }
  console.log("ALL 28 DESKTOP ARCHITECTURE GATES PASSED");
}
