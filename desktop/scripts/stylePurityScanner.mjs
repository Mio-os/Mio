import {
  isStylePinTableCss,
  normalizeRelPath,
  parseSourceFile,
  stripCssBlockComments,
  stripTwVariantsAndBang,
  ts,
  unwrapParens,
} from "./stylePackGates.mjs";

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

const ANIMATION_SHORTHAND_KEYWORDS = new Set([
  "none",
  "normal",
  "reverse",
  "alternate",
  "alternate-reverse",
  "forwards",
  "backwards",
  "both",
  "running",
  "paused",
  "infinite",
  "linear",
  "ease",
  "ease-in",
  "ease-out",
  "ease-in-out",
  "step-start",
  "step-end",
  "inherit",
  "initial",
  "unset",
  "revert",
]);

const BUTTON_COMPONENT_TAGS = new Set([
  "Button",
  "IconButton",
  "ButtonLabel",
  "DefaultButton",
  "DefaultIconButton",
]);

const ROUNDED_FULL_BASE_RE = /^rounded(?:-[trblse]{1,2})?-full$/;
const RAW_BORDER_BASE_RE =
  /^border(?:-[trblxyse])?(?:-[1-9]\d*|-\[(?!0+(?:\.0+)?(?:px|rem)\])(?:\d+(?:\.\d+)?|\.\d+)(?:px|rem)\])?$/;
const RAW_DIVIDE_BASE_RE =
  /^divide-[xy](?:-[1-9]\d*|-\[(?!0+(?:\.0+)?(?:px|rem)\])(?:\d+(?:\.\d+)?|\.\d+)(?:px|rem)\])?$/;
const RAW_MOTION_BASE_RE =
  /^(?:duration-(?:\d+|\[(?!var\(--mio-)[^\]]+\])|ease-(?:in|out|in-out|linear|\[(?!var\(--mio-)[^\]]+\])|delay-(?:\d+|\[(?!var\(--mio-)[^\]]+\]))$/;
const RAW_FONT_TW_RE =
  /^font-\[(?!var\(--mio-font-)(?!\d+\]$)(?!var\(--mio-chat-font-weight\)\]$)[^\]]+\]$/;
const NONZERO_DURATION_RE = /(?<![\w.])(?:[1-9]\d*(?:\.\d+)?|0?\.[1-9]\d*)(?:ms|s)\b/i;
const CSS_MOTION_FALLBACK_RE =
  /var\(\s*--mio-[a-z0-9-]+\s*,\s*(?:[1-9]\d*(?:\.\d+)?|0?\.[1-9]\d*)\s*m?s\s*\)/gi;
const CSS_HARDCODED_BORDER_PX_RE =
  /(?<![\w.])(?:[1-9]\d*(?:\.\d+)?|0?\.[1-9]\d*)px\b/i;

const INLINE_MOTION_STYLE_PROPS = new Set([
  "transition",
  "transitionDuration",
  "transitionTimingFunction",
  "transitionDelay",
  "animation",
  "animationDuration",
  "animationTimingFunction",
  "animationDelay",
]);
const INLINE_TIMING_STYLE_PROPS = new Set([
  "transitionTimingFunction",
  "animationTimingFunction",
]);
const INLINE_DOM_STYLE_MOTION_RE =
  /\.style\.(transition(?:Duration|TimingFunction|Delay)?|animation(?:Duration|TimingFunction|Delay)?)$/;
const INLINE_DOM_STYLE_FONT_RE = /\.style\.fontFamily$/;
const BARE_TIMING_FUNC_RE =
  /\b(?:steps\s*\(|ease(?:-in|-out|-in-out)?|linear|step-start|step-end)\b/i;
const SAFE_MIO_VAR_NO_FALLBACK_RE = /var\(\s*--mio-[a-z0-9-]+\s*\)/gi;
const SAFE_BASELINE_MODULE_RE = /^[a-z0-9_-]+$/i;

function extractInlineStringValue(expr) {
  const e = unwrapParens(expr);
  if (!e) return null;
  if (ts.isStringLiteral(e) || ts.isNoSubstitutionTemplateLiteral(e) || ts.isNumericLiteral(e)) {
    return e.text;
  }
  if (ts.isTemplateExpression(e)) {
    return (
      e.head.text +
      e.templateSpans
        .map((span) => `${extractInlineStringValue(span.expression) ?? "${...}"}${span.literal.text}`)
        .join("")
    );
  }
  if (ts.isBinaryExpression(e) && e.operatorToken.kind === ts.SyntaxKind.PlusToken) {
    const left = extractInlineStringValue(e.left);
    const right = extractInlineStringValue(e.right);
    if (left !== null || right !== null) {
      return `${left ?? "${...}"}${right ?? "${...}"}`;
    }
  }
  return null;
}

function isHardcodedInlineMotionExpr(propName, expr, sf) {
  const folded = extractInlineStringValue(expr);
  const target = folded ?? expr.getText(sf);
  const stripped = target.replace(SAFE_MIO_VAR_NO_FALLBACK_RE, "");
  if (NONZERO_DURATION_RE.test(stripped) || /cubic-bezier\s*\(/i.test(stripped)) {
    return true;
  }
  if (INLINE_TIMING_STYLE_PROPS.has(propName) && BARE_TIMING_FUNC_RE.test(stripped)) {
    return true;
  }
  return false;
}

function isStringLikeFontExpr(expr) {
  const e = unwrapParens(expr);
  if (!e) return false;
  return (
    ts.isStringLiteral(e) ||
    ts.isNoSubstitutionTemplateLiteral(e) ||
    ts.isTemplateExpression(e) ||
    (ts.isBinaryExpression(e) && e.operatorToken.kind === ts.SyntaxKind.PlusToken)
  );
}

/** 分类文件归属 Gate #26 的主路径（严格 0 违规）或非主路径业务模块（Ratchet 基线）。 */
export function classifyStylePurityScope(rel) {
  const normRel = normalizeRelPath(rel);
  if (MAIN_PATH_EXTRA_FILES.has(normRel) || MAIN_PATH_PREFIXES.some((p) => normRel.startsWith(p))) {
    return { kind: "main" };
  }
  if (normRel.startsWith("features/")) {
    const mod = normRel.split("/")[1];
    if (mod) return { kind: "feature", module: mod };
  }
  return { kind: "other" };
}

function isFontStackOwnerFile(normRel) {
  return FONT_STACK_OWNER_FILES.has(normRel) || normRel.startsWith("designsystem/theme/packs/");
}

function splitTopLevelCommas(val) {
  const parts = [];
  let cur = "";
  let parenDepth = 0;
  let quote = "";
  for (let i = 0; i < val.length; i++) {
    const ch = val[i];
    if (quote) {
      cur += ch;
      if (ch === "\\" && i + 1 < val.length) cur += val[++i];
      else if (ch === quote) quote = "";
      continue;
    }
    if (ch === '"' || ch === "'") {
      quote = ch;
      cur += ch;
      continue;
    }
    if (ch === "(") parenDepth++;
    else if (ch === ")") parenDepth = Math.max(0, parenDepth - 1);
    else if (ch === "," && parenDepth === 0) {
      parts.push(cur.trim());
      cur = "";
      continue;
    }
    cur += ch;
  }
  if (cur.trim()) parts.push(cur.trim());
  return parts;
}

function isWhitelistedAnimationItem(item) {
  const cleaned = item.replace(/\b[a-z-]+\([^)]*\)/gi, " ").replace(/!important/gi, " ");
  const tokens = cleaned.split(/\s+/).filter(Boolean);
  const customNames = [];
  for (const tok of tokens) {
    const lower = tok.toLowerCase();
    if (ANIMATION_SHORTHAND_KEYWORDS.has(lower)) continue;
    if (/^(?:\d+(?:\.\d+)?|\.\d+)(?:ms|s)?$/i.test(lower)) continue;
    customNames.push(tok);
  }
  return customNames.length > 0 && customNames.every((name) => AMBIENT_LOOP_KEYFRAMES.has(name));
}

function iterCssRuleDeclarations(cleanCss, onDecl) {
  const blockStack = [];
  let token = "";
  let parenDepth = 0;
  let quote = "";

  const inRule = () => blockStack.includes("rule") && !blockStack.includes("keyframes");
  const emit = (rawDecl) => {
    const decl = rawDecl.trim();
    if (!decl || decl.startsWith("@")) return;
    const colonIdx = decl.indexOf(":");
    if (colonIdx <= 0) return;
    const prop = decl.slice(0, colonIdx).trim().toLowerCase();
    const val = decl.slice(colonIdx + 1).trim();
    if (prop && val) onDecl(prop, val);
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
      if (blockStack.includes("keyframes") || /^@(?:-\w+-)?keyframes\b/i.test(header)) {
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
      if (inRule()) emit(token);
      token = "";
      continue;
    }
    if (parenDepth === 0 && ch === "}") {
      if (inRule()) emit(token);
      blockStack.pop();
      token = "";
      continue;
    }
    token += ch;
  }
}

function scanCssStylePurity(normRel, rawCss) {
  if (isStylePinTableCss(normRel)) return [];
  const clean = stripCssBlockComments(rawCss);
  const hits = [];

  // 扫描所有规则声明（兼容 `}` 结尾省略分号、多动画逗号列表、前导小数回退 `.2s`）
  iterCssRuleDeclarations(clean, (prop, val) => {
    if (/^transition(?:-[a-z-]+)?$/.test(prop)) {
      if (/cubic-bezier\s*\(/i.test(val)) {
        hits.push(`${normRel} [css-motion] (${prop}: ${val})`);
      } else {
        const strippedZero = val.replace(/\b0\.01ms\b/gi, "0ms");
        if (NONZERO_DURATION_RE.test(strippedZero)) {
          hits.push(`${normRel} [css-motion] (${prop}: ${val})`);
        }
      }
    } else if (/^animation(?:-[a-z-]+)?$/.test(prop)) {
      for (const item of splitTopLevelCommas(val)) {
        if (/cubic-bezier\s*\(/i.test(item)) {
          hits.push(`${normRel} [css-motion] (${prop}: ${item})`);
          continue;
        }
        const strippedZero = item.replace(/\b0\.01ms\b/gi, "0ms");
        if (!NONZERO_DURATION_RE.test(strippedZero)) continue;
        if (!isWhitelistedAnimationItem(item)) {
          hits.push(`${normRel} [css-motion] (${prop}: ${item})`);
        }
      }
    } else if (
      normRel === "shared/render/markdown.css" &&
      /^border(?:-(?:top|right|bottom|left))?(?:-width)?$/.test(prop) &&
      CSS_HARDCODED_BORDER_PX_RE.test(val)
    ) {
      hits.push(`${normRel} [css-border] (${prop}: ${val})`);
    }
  });

  for (const m of clean.matchAll(CSS_MOTION_FALLBACK_RE)) {
    hits.push(`${normRel} [css-motion-fallback] (${m[0]})`);
  }

  const fontCheckable =
    normRel === "designsystem/theme/swatchDeck.css"
      ? clean.replace(/\.mio-(?:swatch|ink)-wordmark\s*\{[^}]*\}/g, "")
      : clean;
  iterCssRuleDeclarations(fontCheckable, (prop, val) => {
    if (prop === "font-family") {
      if (!/^var\(--mio-(?:font-ui|font-mono|chat-font-family)\)$/.test(val)) {
        hits.push(`${normRel} [css-font] (font-family: ${val})`);
      }
    }
  });

  return hits;
}

/**
 * 基于真实 TypeScript TSX AST + CSS 的单文件 6 维视觉纯度扫描器（Gate #26）：
 * - 形状：`rounded-full`（方括号深度感知变体 + `!` 重要修饰符）
 * - 控件：裸 `<button>`（`designsystem/` 仅豁免叶子原语）+ `<Button>`/`<IconButton>` 混挂 `mio-pressable`
 * - 边框：固定/小数 `border*` 与 `divide-[xy]*`
 * - 动效：硬编码 `duration-*`/`delay-*`/`ease-*`、内联 `style.transition` 与非令牌 CSS 动效（含省分号/逗号多动画）
 * - 字体：硬编码 `font-[...]`、内联 `fontFamily` 与非令牌 CSS `font-family`
 */
export function scanStylePurityForFile(rel, content) {
  const normRel = normalizeRelPath(rel);
  if (normRel.endsWith(".css")) {
    return scanCssStylePurity(normRel, content);
  }
  if (!/\.(?:ts|tsx)$/.test(normRel)) return [];

  const hits = [];
  const sf = parseSourceFile(normRel, content);
  const lineOf = (pos) => sf.getLineAndCharacterOfPosition(pos).line + 1;

  const inspectClassText = (text, pos) => {
    const line = lineOf(pos);
    for (const rawTok of text.split(/\s+/)) {
      if (!rawTok) continue;
      const base = stripTwVariantsAndBang(rawTok);
      if (ROUNDED_FULL_BASE_RE.test(base)) hits.push(`${normRel}:${line} [rounded-full] (${rawTok})`);
      if (RAW_BORDER_BASE_RE.test(base)) hits.push(`${normRel}:${line} [border] (${rawTok})`);
      if (RAW_DIVIDE_BASE_RE.test(base)) hits.push(`${normRel}:${line} [divide] (${rawTok})`);
      if (RAW_MOTION_BASE_RE.test(base)) hits.push(`${normRel}:${line} [motion] (${rawTok})`);
      if (RAW_FONT_TW_RE.test(base)) hits.push(`${normRel}:${line} [font] (${rawTok})`);
    }
  };

  const visit = (node) => {
    if (ts.isImportDeclaration(node) || ts.isExportDeclaration(node) || ts.isTypeNode(node)) return;

    if (ts.isJsxOpeningElement(node) || ts.isJsxSelfClosingElement(node)) {
      const tag = node.tagName.getText(sf);
      if (tag === "button" && !RAW_BUTTON_ALLOWED_FILES.has(normRel)) {
        hits.push(`${normRel}:${lineOf(node.getStart(sf))} [raw-button] (<button>)`);
      }
      if (BUTTON_COMPONENT_TAGS.has(tag)) {
        for (const prop of node.attributes.properties) {
          if (ts.isJsxAttribute(prop) && prop.name.getText(sf) === "className" && prop.initializer) {
            if (/\bmio-pressable\b/.test(prop.initializer.getText(sf))) {
              hits.push(
                `${normRel}:${lineOf(prop.getStart(sf))} [pressable-on-button] (<${tag}> className 混挂 mio-pressable)`,
              );
            }
          }
        }
      }
    }

    if (ts.isBinaryExpression(node) && node.operatorToken.kind === ts.SyntaxKind.EqualsToken) {
      const lhsText = node.left.getText(sf);
      const motionMatch = lhsText.match(INLINE_DOM_STYLE_MOTION_RE);
      if (motionMatch && isHardcodedInlineMotionExpr(motionMatch[1], node.right, sf)) {
        const rhs = node.right.getText(sf);
        hits.push(
          `${normRel}:${lineOf(node.getStart(sf))} [inline-transition] (${motionMatch[1]} = ${rhs})`,
        );
      } else if (
        INLINE_DOM_STYLE_FONT_RE.test(lhsText) &&
        !isFontStackOwnerFile(normRel) &&
        isStringLikeFontExpr(node.right)
      ) {
        const val = (extractInlineStringValue(node.right) ?? node.right.getText(sf)).trim();
        if (!/^var\(--mio-(?:font-ui|font-mono|chat-font-family)\)$/.test(val)) {
          hits.push(`${normRel}:${lineOf(node.getStart(sf))} [font] (fontFamily = ${val})`);
        }
      }
    }

    if (ts.isPropertyAssignment(node)) {
      const propName = node.name.getText(sf).replace(/^["']|["']$/g, "");
      if (INLINE_MOTION_STYLE_PROPS.has(propName)) {
        if (isHardcodedInlineMotionExpr(propName, node.initializer, sf)) {
          const rhs = node.initializer.getText(sf);
          hits.push(
            `${normRel}:${lineOf(node.getStart(sf))} [inline-transition] (${propName}: ${rhs})`,
          );
        }
      } else if (
        propName === "fontFamily" &&
        !isFontStackOwnerFile(normRel) &&
        isStringLikeFontExpr(node.initializer)
      ) {
        const val = (extractInlineStringValue(node.initializer) ?? node.initializer.getText(sf)).trim();
        if (!/^var\(--mio-(?:font-ui|font-mono|chat-font-family)\)$/.test(val)) {
          hits.push(`${normRel}:${lineOf(node.getStart(sf))} [font] (fontFamily: ${val})`);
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

function isMainPathBaselineModule(mod) {
  const norm = normalizeRelPath(mod).replace(/^\/+|\/+$/g, "");
  return (
    classifyStylePurityScope(`features/${norm}/`).kind === "main" ||
    classifyStylePurityScope(`${norm}/`).kind === "main"
  );
}

/**
 * 评估非主路径业务模块存量基线（Ratchet 铁律，fail-closed）：
 * - 含 `schemaVersion` 字段的文档必须包含非空 `modules` 对象（杜绝 `{ schemaVersion: 1 }` 伪绿）；
 * - 严禁在基线中偷渡主路径模块（如 `chat`/`home`/`settings`/`designsystem`/`shell`）或不存在的幽灵模块；
 * - 任一模块实测违规数 `> baseline` 立即报红；未知新模块默认基线 `0`；`<= baseline` 放行。
 */
export function evaluateStylePackBaseline(observedCounts, baseline, options = {}) {
  if (!baseline || typeof baseline !== "object" || Array.isArray(baseline)) {
    return { ok: false, violations: ["style-pack-baseline.json is missing or invalid"], improved: [] };
  }

  let modulesMap = null;
  if ("schemaVersion" in baseline || "modules" in baseline) {
    if (
      baseline.modules &&
      typeof baseline.modules === "object" &&
      !Array.isArray(baseline.modules) &&
      Object.keys(baseline.modules).length > 0
    ) {
      modulesMap = baseline.modules;
    }
  } else {
    modulesMap = baseline;
  }

  if (!modulesMap) {
    return {
      ok: false,
      violations: ["style-pack-baseline.json missing valid non-empty `modules` object"],
      improved: [],
    };
  }

  const existingModulesSet =
    options && options.existingModules ? new Set(options.existingModules) : null;

  const violations = [];
  const improved = [];

  for (const [mod, limit] of Object.entries(modulesMap)) {
    if (isMainPathBaselineModule(mod)) {
      violations.push(
        `baseline must not include main-path module "${mod}" (main path requires strict 0 violations)`,
      );
      continue;
    }
    if (!SAFE_BASELINE_MODULE_RE.test(mod)) {
      violations.push(`invalid module key in baseline: "${mod}"`);
      continue;
    }
    if (typeof limit !== "number" || !Number.isInteger(limit) || limit < 0) {
      violations.push(`invalid baseline count for features/${mod}: ${String(limit)}`);
      continue;
    }
    if (existingModulesSet && !existingModulesSet.has(mod)) {
      violations.push(`ghost module in baseline: features/${mod} does not exist on disk`);
      continue;
    }
    if (!Object.prototype.hasOwnProperty.call(observedCounts, mod)) {
      violations.push(`ghost module in baseline: features/${mod} was not observed in scanned sources`);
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
