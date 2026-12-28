import { createRequire } from "node:module";
import path from "node:path";

const require = createRequire(import.meta.url);
const ts = require("typescript");

/** 剥离 TS/JS 注释，避免注释里的示例文本触发源码门禁误报。 */
export function stripComments(source) {
  return source.replace(/\/\*[\s\S]*?\*\/|(?<![:\\])\/\/.*$/gm, "");
}

/** 剥离 CSS 块注释（保留字符串字面量与换行数）。 */
export function stripCssBlockComments(cssText) {
  let out = "";
  let quote = "";
  for (let i = 0; i < cssText.length; i++) {
    const ch = cssText[i];
    if (quote) {
      out += ch;
      if (ch === "\\" && i + 1 < cssText.length) {
        out += cssText[++i];
      } else if (ch === quote) {
        quote = "";
      }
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

// 判断是否为风格套件/风格包 CSS 引脚表（`kits/*.css` 或 `packs/**/*.css`）。
export function isPackOrKitCss(rel) {
  return (
    rel.endsWith(".css") &&
    (rel.startsWith("designsystem/theme/kits/") || rel.startsWith("designsystem/theme/packs/"))
  );
}

/** Gate #23b 允许声明 `--mio-*` 引脚变量的 CSS 文件清单。 */
export function isStylePinTableCss(rel) {
  return rel === "designsystem/theme/tokens.css" || isPackOrKitCss(rel);
}

// ─── Gate #24：CPU 风格插槽、核心主题层纯度、基础组件零正则与零魔法 z-index ───

export const KIT_PURE_ROOT_SELECTOR_RE =
  /^:root(?:\[data-style-kit=["'][^"']+["']\](?:\[data-mode=["'](?:light|dark)["']\])?|\[data-mode=["'](?:light|dark)["']\]\[data-style-kit=["'][^"']+["']\])?$/;

const PACK_PRIVATE_TOKEN_RE = /--mio-(?:neu|lg)-[a-z0-9-]+|\bmio-(?:neu|lg)-[a-z0-9-]+/g;
const SPECIFIC_STYLE_ID_RE = /["'](?:mio_neumorphism|mio_liquid_glass|mio_fluid)["']/g;
const EXTERNAL_STYLE_ID_RE = SPECIFIC_STYLE_ID_RE;
const LEGACY_CAP_CHECK_RE =
  /\bbaseKind\s*(?:===|!==|==|!=)\s*["'](?:solid|grain|glass|monolith|liquid_glass)["']|\b(?:ControlSkin|SurfaceBaseKind|CanvasThemeMode)\b/g;
const NON_PACK_CSS_KIT_ATTR_RE = /\[data-style-kit\s*=/;
const NON_PACK_CSS_STYLE_LEAK_RE =
  /\b(?:mio_neumorphism|mio_liquid_glass|monolith_base|liquid_glass_oled)\b/g;
const COMPONENT_CLASS_REGEX_RE = /\bHAS_[A-Z0-9_]*_CLS_RE\b|\.test\s*\(\s*className\b/g;
const TW_VARIANT_PREFIX_RE = /^(?:[a-z0-9_\-[\]=/&*]+:)+/i;
const MAGIC_Z_INDEX_BASE_RE = /^z-(?:[1-9]\d*|\[[^\]]+\])$/;

const LEGACY_THEME_COMPAT_FILES = new Set([
  "designsystem/theme/styleKits.ts",
  "designsystem/theme/surfaceBaseProfiles.ts",
  "designsystem/theme/surfaceEngine.ts",
]);
const STYLE_PACK_REGISTRY_FILE = "designsystem/theme/stylePackRegistry.ts";
const STYLE_PACK_CONTRACT_FILE = "designsystem/theme/stylePack.ts";

function parseSourceFile(rel, source) {
  return ts.createSourceFile(
    rel,
    source,
    ts.ScriptTarget.Latest,
    true,
    rel.endsWith(".tsx") ? ts.ScriptKind.TSX : ts.ScriptKind.TS,
  );
}

function findNonRootKitCssSelectors(cleanCss) {
  const bad = [];
  let token = "";
  let parenDepth = 0;
  let braceDepth = 0;
  let quote = "";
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
        const parts = header
          .split(",")
          .map((s) => s.trim())
          .filter(Boolean);
        if (parts.length === 0 || !parts.every((p) => KIT_PURE_ROOT_SELECTOR_RE.test(p))) {
          bad.push(header);
        }
      } else {
        bad.push(header || "<nested rule>");
      }
      braceDepth++;
      token = "";
      continue;
    }
    if (parenDepth === 0 && ch === "}") {
      braceDepth = Math.max(0, braceDepth - 1);
      token = "";
      continue;
    }
    if (ch === ";" && parenDepth === 0) {
      token = "";
      continue;
    }
    token += ch;
  }
  return bad;
}

/** 从 TS 源码中移除 `stylePack.ts` 合法的编译期 `BuiltinStylePackId` 类型别名与 `DEFAULT_STYLE_PACK_ID` 常量定义后再做纯度扫描。 */
function stripAllowedStylePackTypeAlias(sf, rawText) {
  const ranges = [];
  const visit = (node) => {
    if (ts.isTypeAliasDeclaration(node) && node.name.text === "BuiltinStylePackId") {
      ranges.push([node.getStart(sf), node.getEnd()]);
      return;
    }
    if (
      ts.isVariableDeclaration(node) &&
      ts.isIdentifier(node.name) &&
      node.name.text === "DEFAULT_STYLE_PACK_ID" &&
      node.initializer &&
      ts.isStringLiteral(node.initializer) &&
      node.initializer.text === "mio_fluid"
    ) {
      ranges.push([node.getStart(sf), node.getEnd()]);
      return;
    }
    ts.forEachChild(node, visit);
  };
  visit(sf);
  if (ranges.length === 0) return rawText;
  let out = "";
  let cursor = 0;
  for (const [start, end] of ranges.sort((a, b) => a[0] - b[0])) {
    out += rawText.slice(cursor, start);
    out += " ".repeat(end - start);
    cursor = end;
  }
  out += rawText.slice(cursor);
  return out;
}

function findMagicZIndexInAst(rel, sf) {
  const hits = [];
  const lineOf = (pos) => sf.getLineAndCharacterOfPosition(pos).line + 1;
  const inspect = (text, pos) => {
    for (const rawTok of text.split(/\s+/)) {
      if (!rawTok) continue;
      const base = rawTok.replace(TW_VARIANT_PREFIX_RE, "");
      if (MAGIC_Z_INDEX_BASE_RE.test(base)) {
        hits.push(`${rel}:${lineOf(pos)} (magic z-index "${rawTok}" — use Z_CLASS from layers.ts)`);
      }
    }
  };
  const visit = (node) => {
    if (ts.isImportDeclaration(node) || ts.isExportDeclaration(node) || ts.isTypeNode(node)) return;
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
      if (!isKey) inspect(node.text, node.getStart(sf));
    }
    ts.forEachChild(node, visit);
  };
  visit(sf);
  return hits;
}

// Gate #24 综合校验：
// - `kits/*.css` 与 `packs/**/*.css` 仅允许纯 `:root` / `:root[data-style-kit][data-mode]` 引脚表；
// - 非 `packs/`/`kits/` CSS 与核心主题层严禁具体风格私有变量/类名/ID/伪能力枚举泄漏；
// - 外部模块严禁硬编码具体风格 ID、基底判断或私有光学变量/类名；
// - `designsystem/components/` 严禁类名剥离正则回流（`HAS_*_CLS_RE` / `.test(className)`）；
// - `designsystem/`（排除 `layers.ts`）严禁裸写魔法 `z-10`..`z-50` / `z-[...]`。
export function findDesktopStyleSocketLeaks(rel, rawText) {
  const hits = [];

  if (rel.endsWith(".css")) {
    const cleanCss = stripCssBlockComments(rawText);
    if (isPackOrKitCss(rel)) {
      for (const sel of findNonRootKitCssSelectors(cleanCss)) {
        hits.push(`${rel} (kit/pack CSS contains non-root selector "${sel}" instead of pure --mio-* pin table)`);
      }
      return hits;
    }
    if (NON_PACK_CSS_KIT_ATTR_RE.test(cleanCss)) {
      hits.push(`${rel} (uses [data-style-kit=...] outside kits/ or packs/)`);
    }
    for (const m of cleanCss.matchAll(PACK_PRIVATE_TOKEN_RE)) {
      hits.push(`${rel} (${m[0]})`);
    }
    const withoutKitAttr = cleanCss.replace(/\[data-style-kit\s*=\s*["'][^"']*["']\]/g, "");
    for (const m of withoutKitAttr.matchAll(NON_PACK_CSS_STYLE_LEAK_RE)) {
      hits.push(`${rel} (${m[0]})`);
    }
    return hits;
  }

  const code = stripComments(rawText);
  const sf = parseSourceFile(rel, rawText);

  // 24a. 外部模块严禁具体风格 ID、基底判断、伪能力枚举与私有变量/类名
  if (!rel.startsWith("designsystem/theme/") && rel !== "designsystem/index.ts") {
    for (const m of code.matchAll(EXTERNAL_STYLE_ID_RE)) hits.push(`${rel} (${m[0]})`);
    for (const m of code.matchAll(PACK_PRIVATE_TOKEN_RE)) hits.push(`${rel} (${m[0]})`);
    for (const m of code.matchAll(LEGACY_CAP_CHECK_RE)) hits.push(`${rel} (${m[0]})`);
  }

  // 24b. 核心主题层纯度校验（排除 packs/ 与 kits/）
  if (
    rel.startsWith("designsystem/theme/") &&
    !rel.startsWith("designsystem/theme/packs/") &&
    !rel.startsWith("designsystem/theme/kits/")
  ) {
    // 除过渡兼容 surfaceBaseProfiles.ts 外，核心主题层全量严禁 --mio-neu-* / --mio-lg-* / mio-neu-* / mio-lg-*
    if (rel !== "designsystem/theme/surfaceBaseProfiles.ts") {
      for (const m of code.matchAll(PACK_PRIVATE_TOKEN_RE)) {
        hits.push(`${rel} (core theme leaks pack-private token "${m[0]}")`);
      }
    }
    // 除既有过渡兼容层与注册表外，核心主题层严禁具体风格 ID 与已淘汰伪能力枚举判断
    if (!LEGACY_THEME_COMPAT_FILES.has(rel)) {
      const targetCode =
        rel === STYLE_PACK_CONTRACT_FILE
          ? stripComments(stripAllowedStylePackTypeAlias(sf, rawText))
          : code;
      if (rel !== STYLE_PACK_REGISTRY_FILE) {
        for (const m of targetCode.matchAll(SPECIFIC_STYLE_ID_RE)) {
          hits.push(`${rel} (core theme leaks specific style id ${m[0]})`);
        }
      }
      for (const m of targetCode.matchAll(LEGACY_CAP_CHECK_RE)) {
        hits.push(`${rel} (core theme leaks obsolete capability check "${m[0]}")`);
      }
    }
  }

  // 24c. 基础组件零类名剥离正则回流（含 buttonBase.tsx）
  if (rel.startsWith("designsystem/components/")) {
    for (const m of code.matchAll(COMPONENT_CLASS_REGEX_RE)) {
      hits.push(`${rel} (base component className-stripping regex "${m[0]}")`);
    }
  }

  // 24d. designsystem/ 零魔法 z-10..z-50 / z-[...]（排除 layers.ts）
  if (rel.startsWith("designsystem/") && rel !== "designsystem/theme/layers.ts") {
    hits.push(...findMagicZIndexInAst(rel, sf));
  }

  return hits;
}

// ─── Gate #26：主路径 6 维视觉纯度（TSX AST + CSS）与非主路径 Ratchet 基线 ───

export const MAIN_PATH_PREFIXES = Object.freeze([
  "designsystem/",
  "shell/",
  "features/chat/",
  "features/home/",
  "features/settings/",
]);
export const MAIN_PATH_EXTRA_FILES = new Set(["shared/render/markdown.css"]);

const RAW_BUTTON_ALLOWED_FILES = new Set([
  // 底层设计系统交互原语自身（派发底座）
  "designsystem/components/buttonBase.tsx",
  "designsystem/components/IconButton.tsx",
  "designsystem/components/ChoiceChip.tsx",
  "designsystem/components/SegmentedPill.tsx",
  "designsystem/components/TactileSwitch.tsx",
  "designsystem/components/ListRow.tsx",
  "designsystem/components/OptionRow.tsx",
  "designsystem/components/Select.tsx",
  "designsystem/components/SettingsSubTabs.tsx",
  // 风格包私有原生控件/壳体实现（0 环 DAG）
  "designsystem/theme/packs/neumorphism/NeumorphismControls.tsx",
  "designsystem/theme/packs/fluid/FluidDesktopShell.tsx",
  "designsystem/theme/packs/liquid_glass/FloatingIslandsDesktopShell.tsx",
  "designsystem/theme/packs/neumorphism/MonolithDesktopShell.tsx",
  "designsystem/theme/packs/shared/DefaultChatStage.tsx",
  "designsystem/theme/packs/shared/DefaultLockscreenShell.tsx",
  "designsystem/theme/packs/shared/DefaultMobileShell.tsx",
  "designsystem/theme/packs/shared/WindowControlsCluster.tsx",
]);

const FONT_STACK_OWNER_FILES = new Set([
  "designsystem/theme/tokens.css",
  "designsystem/theme/stylePackApplier.ts",
  "designsystem/theme/styleKitCssCompiler.ts",
  "designsystem/theme/styleKits.ts",
  "designsystem/theme/gpuWarmup.ts",
]);

const AMBIENT_LOOP_KEYFRAMES = new Set([
  "mio-turn-pill-pulse",
  "mio-prose-anchor-flash",
  "mio-avatar-surge",
  "mio-shimmer-pulse",
  "mio-flow-dash",
  "mio-flow-wait-pulse",
]);

const BUTTON_COMPONENT_TAGS = new Set([
  "Button",
  "IconButton",
  "ButtonLabel",
  "DefaultButton",
  "DefaultIconButton",
]);

const ROUNDED_FULL_BASE_RE = /^rounded(?:-[trblse]{1,2})?-full$/;
const RAW_BORDER_BASE_RE = /^border(?:-[trblxyse])?(?:-[1-9]\d*|-\[[1-9]\d*px\])?$/;
const RAW_DIVIDE_BASE_RE = /^divide-[xy](?:-[1-9]\d*|-\[[1-9]\d*px\])?$/;
const RAW_MOTION_BASE_RE =
  /^(?:duration-(?:\d+|\[(?!var\(--mio-)[^\]]+\])|ease-(?:in|out|in-out|linear|\[(?!var\(--mio-)[^\]]+\])|delay-(?:\d+|\[(?!var\(--mio-)[^\]]+\]))$/;
const RAW_FONT_TW_RE =
  /^font-\[(?!var\(--mio-font-)(?!\d+\]$)(?!var\(--mio-chat-font-weight\)\]$)[^\]]+\]$/;
const NONZERO_DURATION_RE = /\b(?:[1-9]\d*(?:\.\d+)?|0?\.[1-9]\d*)(?:ms|s)\b/;

/** 分类文件归属 Gate #26 的主路径（严格 0 违规）或非主路径业务模块（Ratchet 基线）。 */
export function classifyStylePurityScope(rel) {
  if (MAIN_PATH_EXTRA_FILES.has(rel) || MAIN_PATH_PREFIXES.some((p) => rel.startsWith(p))) {
    return { kind: "main" };
  }
  if (rel.startsWith("features/")) {
    const mod = rel.split("/")[1];
    if (mod) return { kind: "feature", module: mod };
  }
  return { kind: "other" };
}

function isFontStackOwnerFile(rel) {
  return FONT_STACK_OWNER_FILES.has(rel) || rel.startsWith("designsystem/theme/packs/");
}

function scanCssStylePurity(rel, rawCss) {
  if (isStylePinTableCss(rel)) return [];
  const clean = stripCssBlockComments(rawCss);
  const hits = [];

  for (const m of clean.matchAll(
    /(?<![a-z0-9-])(transition(?:-[a-z-]+)?|animation(?:-[a-z-]+)?)\s*:([^;]+);/gi,
  )) {
    const prop = m[1].toLowerCase();
    const val = m[2].trim();
    if (/cubic-bezier\s*\(/i.test(val)) {
      hits.push(`${rel} [css-motion] (${prop}: ${val})`);
      continue;
    }
    const strippedZero = val.replace(/\b0\.01ms\b/gi, "0ms");
    if (!NONZERO_DURATION_RE.test(strippedZero)) continue;
    if (prop.startsWith("transition")) {
      hits.push(`${rel} [css-motion] (${prop}: ${val})`);
    } else if (prop.startsWith("animation")) {
      const keyframeName = val.split(/\s+/)[0];
      if (!AMBIENT_LOOP_KEYFRAMES.has(keyframeName)) {
        hits.push(`${rel} [css-motion] (${prop}: ${val})`);
      }
    }
  }

  for (const m of clean.matchAll(/var\(\s*--mio-[a-z0-9-]+\s*,\s*\d+(?:\.\d+)?m?s\s*\)/gi)) {
    hits.push(`${rel} [css-motion-fallback] (${m[0]})`);
  }

  const fontCheckable =
    rel === "designsystem/theme/swatchDeck.css"
      ? clean.replace(/\.mio-(?:swatch|ink)-wordmark\s*\{[^}]*\}/g, "")
      : clean;
  for (const m of fontCheckable.matchAll(/font-family\s*:([^;]+);/gi)) {
    const val = m[1].trim();
    if (!/^var\(--mio-(?:font-ui|font-mono|chat-font-family)\)$/.test(val)) {
      hits.push(`${rel} [css-font] (font-family: ${val})`);
    }
  }

  if (rel === "shared/render/markdown.css") {
    for (const m of clean.matchAll(
      /(?<![a-z0-9-])(border(?:-(?:top|right|bottom|left))?(?:-width)?)\s*:([^;]*\b[1-9]\d*(?:\.\d+)?px\b[^;]*);/gi,
    )) {
      hits.push(`${rel} [css-border] (${m[1]}: ${m[2].trim()})`);
    }
  }

  return hits;
}

/**
 * 基于真实 TypeScript TSX AST + CSS 的单文件 6 维视觉纯度扫描器（Gate #26）：
 * - 形状：`rounded-full`（全变体前缀）
 * - 控件：裸 `<button>`（`designsystem/` 仅豁免叶子原语）+ `<Button>`/`<IconButton>` 混挂 `mio-pressable`
 * - 边框：固定 1px/2px `border*` 与 `divide-[xy]*`（全变体前缀）
 * - 动效：硬编码 `duration-*`/`delay-*`/`ease-*`、内联 `style.transition` 与非令牌 CSS 动效
 * - 字体：硬编码 `font-[...]`、内联 `fontFamily` 与非令牌 CSS `font-family`
 */
export function scanStylePurityForFile(rel, content) {
  if (rel.endsWith(".css")) {
    return scanCssStylePurity(rel, content);
  }
  if (!/\.(?:ts|tsx)$/.test(rel)) return [];

  const hits = [];
  const sf = parseSourceFile(rel, content);
  const lineOf = (pos) => sf.getLineAndCharacterOfPosition(pos).line + 1;

  const inspectClassText = (text, pos) => {
    const line = lineOf(pos);
    for (const rawTok of text.split(/\s+/)) {
      if (!rawTok) continue;
      const base = rawTok.replace(TW_VARIANT_PREFIX_RE, "");
      if (ROUNDED_FULL_BASE_RE.test(base)) hits.push(`${rel}:${line} [rounded-full] (${rawTok})`);
      if (RAW_BORDER_BASE_RE.test(base)) hits.push(`${rel}:${line} [border] (${rawTok})`);
      if (RAW_DIVIDE_BASE_RE.test(base)) hits.push(`${rel}:${line} [divide] (${rawTok})`);
      if (RAW_MOTION_BASE_RE.test(base)) hits.push(`${rel}:${line} [motion] (${rawTok})`);
      if (RAW_FONT_TW_RE.test(base)) hits.push(`${rel}:${line} [font] (${rawTok})`);
    }
  };

  const visit = (node) => {
    if (ts.isImportDeclaration(node) || ts.isExportDeclaration(node) || ts.isTypeNode(node)) return;

    if (ts.isJsxOpeningElement(node) || ts.isJsxSelfClosingElement(node)) {
      const tag = node.tagName.getText(sf);
      if (tag === "button" && !RAW_BUTTON_ALLOWED_FILES.has(rel)) {
        hits.push(`${rel}:${lineOf(node.getStart(sf))} [raw-button] (<button>)`);
      }
      if (BUTTON_COMPONENT_TAGS.has(tag)) {
        for (const prop of node.attributes.properties) {
          if (ts.isJsxAttribute(prop) && prop.name.getText(sf) === "className" && prop.initializer) {
            if (/\bmio-pressable\b/.test(prop.initializer.getText(sf))) {
              hits.push(
                `${rel}:${lineOf(prop.getStart(sf))} [pressable-on-button] (<${tag}> className 混挂 mio-pressable)`,
              );
            }
          }
        }
      }
    }

    if (ts.isBinaryExpression(node) && node.operatorToken.kind === ts.SyntaxKind.EqualsToken) {
      if (/\.style\.transition$/.test(node.left.getText(sf))) {
        const rhs = node.right.getText(sf);
        if (NONZERO_DURATION_RE.test(rhs) || /cubic-bezier\s*\(/.test(rhs)) {
          hits.push(`${rel}:${lineOf(node.getStart(sf))} [inline-transition] (${rhs})`);
        }
      }
    }

    if (ts.isPropertyAssignment(node)) {
      const propName = node.name.getText(sf).replace(/^["']|["']$/g, "");
      if (propName === "transition") {
        const rhs = node.initializer.getText(sf);
        if (NONZERO_DURATION_RE.test(rhs) || /cubic-bezier\s*\(/.test(rhs)) {
          hits.push(`${rel}:${lineOf(node.getStart(sf))} [inline-transition] (transition: ${rhs})`);
        }
      } else if (
        propName === "fontFamily" &&
        !isFontStackOwnerFile(rel) &&
        (ts.isStringLiteral(node.initializer) || ts.isNoSubstitutionTemplateLiteral(node.initializer))
      ) {
        const val = node.initializer.text.trim();
        if (!/^var\(--mio-(?:font-ui|font-mono|chat-font-family)\)$/.test(val)) {
          hits.push(`${rel}:${lineOf(node.getStart(sf))} [font] (fontFamily: ${val})`);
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
      if (!isKey) inspectClassText(node.text, node.getStart(sf));
    }

    ts.forEachChild(node, visit);
  };

  visit(sf);
  return hits;
}

/**
 * 评估非主路径业务模块存量基线（Ratchet 铁律，fail-closed）：
 * - 任一模块实测违规数 `> baseline` 立即报红；
 * - 未知新模块默认基线 `0`，出现任何违规立即报红；
 * - `<= baseline` 放行，低于基线时记录可下调改进项。
 */
export function evaluateStylePackBaseline(observedCounts, baseline) {
  if (!baseline || typeof baseline !== "object" || Array.isArray(baseline)) {
    return {
      ok: false,
      violations: ["style-pack-baseline.json is missing or invalid"],
      improved: [],
    };
  }
  const modulesMap =
    baseline.modules && typeof baseline.modules === "object" && !Array.isArray(baseline.modules)
      ? baseline.modules
      : !("modules" in baseline)
        ? baseline
        : null;
  if (!modulesMap) {
    return {
      ok: false,
      violations: ["style-pack-baseline.json missing valid `modules` object"],
      improved: [],
    };
  }

  const violations = [];
  const improved = [];

  for (const [mod, limit] of Object.entries(modulesMap)) {
    if (typeof limit !== "number" || !Number.isInteger(limit) || limit < 0) {
      violations.push(`invalid baseline count for features/${mod}: ${String(limit)}`);
    }
  }
  if (violations.length > 0) {
    return { ok: false, violations, improved };
  }

  for (const [mod, count] of Object.entries(observedCounts).sort(([a], [b]) => a.localeCompare(b))) {
    const hasEntry = Object.prototype.hasOwnProperty.call(modulesMap, mod);
    const limit = hasEntry ? modulesMap[mod] : 0;
    if (count > limit) {
      violations.push(
        `features/${mod}: observed ${count} > baseline ${limit} (+${count - limit}${hasEntry ? "" : ", new module defaults to 0"})`,
      );
    } else if (hasEntry && count < limit) {
      improved.push(`features/${mod}: ${count} < ${limit} (ratchet can tighten by -${limit - count})`);
    }
  }

  return { ok: violations.length === 0, violations, improved };
}

// ─── Gate #27：Dev 试金石风格包物理隔离守门 ───

const DEV_PACK_BRIDGE_FILE = "designsystem/theme/devStylePackBridge.ts";
const DEV_PACK_DIR_PREFIX = "designsystem/theme/packs/dev/";
const DEV_PACK_LITERAL_RE =
  /dev_brutalist|dev_eink|dev-brutalist|dev-eink|--mio-pack-brutalist|--mio-pack-eink/gi;
const CSS_IMPORT_SPEC_RE = /@import\s+(?:url\(\s*)?["']([^"']+)["']/gi;

function isDevPackModuleSpecifier(fromRel, rawSpecifier) {
  if (typeof rawSpecifier !== "string" || !rawSpecifier.trim()) return false;
  const cleanSpec = rawSpecifier.trim().split(/[?#]/, 1)[0].replace(/\\/g, "/");
  let normalized = cleanSpec;
  if (cleanSpec.startsWith("@/")) {
    normalized = cleanSpec.slice(2);
  } else if (cleanSpec.startsWith(".")) {
    normalized = path.posix.normalize(path.posix.join(path.posix.dirname(fromRel), cleanSpec));
  }
  if (
    normalized === "designsystem/theme/packs/dev" ||
    normalized.startsWith("designsystem/theme/packs/dev/")
  ) {
    return true;
  }
  return /(?:^|\/)packs\/dev(?:\/|$)/.test(cleanSpec);
}

function unwrapParens(expr) {
  let cur = expr;
  while (cur && ts.isParenthesizedExpression(cur)) cur = cur.expression;
  return cur;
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

function extractStaticLiteralText(expr) {
  if (!expr) return null;
  const e = unwrapParens(expr);
  if (!e) return null;
  if (ts.isStringLiteral(e) || ts.isNoSubstitutionTemplateLiteral(e)) {
    return e.text;
  }
  if (ts.isTemplateExpression(e)) {
    return e.head.text + e.templateSpans.map((s) => `*${s.literal.text}`).join("");
  }
  if (ts.isBinaryExpression(e) && e.operatorToken.kind === ts.SyntaxKind.PlusToken) {
    const left = extractStaticLiteralText(e.left);
    const right = extractStaticLiteralText(e.right);
    if (left !== null && right !== null) return left + right;
  }
  return null;
}

// Gate #27 校验：
// - `designsystem/theme/packs/dev/` 下严禁出现任何 `.css` 文件（必须 100% 纯 TS/TSX）；
// - `packs/dev/` 之外禁止任何静态导入/重导出/require `packs/dev`（含 `@/`、相对路径、子文件、`?query`/`#hash`）；
// - 动态 `import("./packs/dev")` 仅允许出现在 `devStylePackBridge.ts` 且必须位于 `__MIO_DEV_STYLE_PACKS__` 守卫内；
// - `src/` 除 `packs/dev/` 外严禁出现 `dev_brutalist` / `dev_eink` / `dev-brutalist` / `dev-eink` / `--mio-pack-brutalist` / `--mio-pack-eink`。
export function findDevPackIsolationLeaks(rel, rawText) {
  const hits = [];

  if (rel.startsWith(DEV_PACK_DIR_PREFIX)) {
    if (rel.endsWith(".css")) {
      hits.push(`${rel} (packs/dev must remain 100% pure TS/TSX with zero .css files)`);
    }
    return hits;
  }

  if (rel.endsWith(".css")) {
    const cleanCss = stripCssBlockComments(rawText);
    for (const m of cleanCss.matchAll(DEV_PACK_LITERAL_RE)) {
      hits.push(`${rel} (forbidden dev pack literal "${m[0]}")`);
    }
    for (const m of cleanCss.matchAll(CSS_IMPORT_SPEC_RE)) {
      if (isDevPackModuleSpecifier(rel, m[1])) {
        hits.push(`${rel} (forbidden CSS @import of packs/dev "${m[1]}")`);
      }
    }
    return hits;
  }

  if (!/\.(?:ts|tsx)$/.test(rel)) return hits;

  const code = stripComments(rawText);
  for (const m of code.matchAll(DEV_PACK_LITERAL_RE)) {
    hits.push(`${rel} (forbidden dev pack literal "${m[0]}")`);
  }

  const sf = parseSourceFile(rel, rawText);
  const lineOf = (pos) => sf.getLineAndCharacterOfPosition(pos).line + 1;

  const visit = (node) => {
    if (ts.isImportDeclaration(node) && node.moduleSpecifier) {
      const spec = extractStaticLiteralText(node.moduleSpecifier);
      if (spec && isDevPackModuleSpecifier(rel, spec)) {
        hits.push(`${rel}:${lineOf(node.getStart(sf))} (forbidden static import of packs/dev "${spec}")`);
      }
    } else if (ts.isExportDeclaration(node) && node.moduleSpecifier) {
      const spec = extractStaticLiteralText(node.moduleSpecifier);
      if (spec && isDevPackModuleSpecifier(rel, spec)) {
        hits.push(`${rel}:${lineOf(node.getStart(sf))} (forbidden re-export of packs/dev "${spec}")`);
      }
    } else if (
      ts.isImportEqualsDeclaration(node) &&
      ts.isExternalModuleReference(node.moduleReference)
    ) {
      const spec = extractStaticLiteralText(node.moduleReference.expression);
      if (spec && isDevPackModuleSpecifier(rel, spec)) {
        hits.push(`${rel}:${lineOf(node.getStart(sf))} (forbidden require of packs/dev "${spec}")`);
      }
    } else if (ts.isCallExpression(node)) {
      if (node.expression.kind === ts.SyntaxKind.ImportKeyword) {
        const spec = extractStaticLiteralText(node.arguments[0]);
        if (spec && isDevPackModuleSpecifier(rel, spec)) {
          if (rel !== DEV_PACK_BRIDGE_FILE) {
            hits.push(
              `${rel}:${lineOf(node.getStart(sf))} (dynamic import of packs/dev is only allowed in ${DEV_PACK_BRIDGE_FILE})`,
            );
          } else if (!isGuardedByDevStylePacksMacro(node)) {
            hits.push(
              `${rel}:${lineOf(node.getStart(sf))} (dynamic import of packs/dev must be guarded by __MIO_DEV_STYLE_PACKS__)`,
            );
          }
        }
      } else if (ts.isIdentifier(node.expression) && node.expression.text === "require") {
        const spec = extractStaticLiteralText(node.arguments[0]);
        if (spec && isDevPackModuleSpecifier(rel, spec)) {
          hits.push(`${rel}:${lineOf(node.getStart(sf))} (forbidden require of packs/dev "${spec}")`);
        }
      }
    }
    ts.forEachChild(node, visit);
  };

  visit(sf);
  return hits;
}
