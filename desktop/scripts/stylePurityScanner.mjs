import {
  isStylePinTableCss,
  iterCssRuleDeclarations,
  normalizeRelPath,
  parseSourceFile,
  stripCssBlockComments,
  stripTwVariantsAndBang,
  ts,
  unwrapParens,
} from "./stylePackGates.mjs";

// ─── Gate #26：全仓生产源码 10 维视觉纯度单源扫描器（TSX AST + CSS，全目录严格 0 容忍） ───

const RAW_BUTTON_ALLOWED_FILES = new Set([
  // 底层设计系统交互原语自身（派发底座）
  "designsystem/components/buttonBase.tsx",
  "designsystem/components/ChoiceChip.tsx",
  "designsystem/components/SegmentedPill.tsx",
  "designsystem/components/TactileSwitch.tsx",
  "designsystem/components/ListRow.tsx",
  "designsystem/components/OptionRow.tsx",
  "designsystem/components/Select.tsx",
  "designsystem/components/SettingsSubTabs.tsx",
  // 风格包私有原生控件/壳体实现与中性默认壳体（0 环 DAG）
  "designsystem/packs/neumorphism/NeumorphismControls.tsx",
  "designsystem/packs/fluid/FluidDesktopShell.tsx",
  "designsystem/packs/liquid_glass/FloatingIslandsDesktopShell.tsx",
  "designsystem/packs/neumorphism/MonolithDesktopShell.tsx",
  "designsystem/core/defaults/DefaultChatStage.tsx",
  "designsystem/core/defaults/DefaultLockscreenShell.tsx",
  "designsystem/core/defaults/DefaultMobileShell.tsx",
  "designsystem/core/defaults/WindowControlsCluster.tsx",
]);

const RAW_TEXT_INPUT_ALLOWED_FILES = new Set([
  // 底层设计系统文本/数值/搜索输入原语底座
  "designsystem/components/FormControls.tsx",
  "designsystem/components/Select.tsx",
]);

const RAW_TEXTAREA_ALLOWED_FILES = new Set([
  "designsystem/components/FormControls.tsx",
]);

const ALLOWED_RAW_INPUT_TYPES = new Set([
  "file",
  "color",
  "hidden",
]);

const FONT_STACK_OWNER_FILES = new Set([
  "designsystem/core/stylePackApplier.ts",
  "designsystem/core/styleKitCssCompiler.ts",
  "designsystem/core/gpuWarmup.ts",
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
const BARE_ROUNDED_BASE_RE = /^rounded(?:-[trblse]{1,2})?$/;
const RAW_SHADOW_BASE_RE =
  /^(?:shadow(?:-(?:2xs|xs|sm|md|lg|xl|2xl|inner)|-\[(?!var\(--mio-)[^\]]+\])?|drop-shadow(?:-(?:2xs|xs|sm|md|lg|xl|2xl)|-\[(?!var\(--mio-)[^\]]+\])?)(?:\/(?:\d+|\[[^\]]+\]))?$/;
const PSEUDO_BUTTON_TAGS = new Set(["div", "span", "li", "a", "section", "article"]);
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
const CSS_HARDCODED_BORDER_PX_RE = /(?<![\w.])(?:[1-9]\d*(?:\.\d+)?|0?\.[1-9]\d*)px\b/i;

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

/** 判断相对路径是否属于生成物或测试文件（Gate #26 仅跳过 `__tests__`/`*.test.*` 与 `api/generated/`，严禁盲跳 `*.spec.*`）。 */
export function isStylePurityExcludedPath(rel) {
  const normRel = normalizeRelPath(rel);
  if (normRel.startsWith("api/generated/")) return true;
  if (/(?:^|\/)__tests__\//.test(normRel)) return true;
  if (/(?:^|\/)[^/]+\.test\.[^/]+$/.test(normRel)) return true;
  return false;
}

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

function hasButtonAsTagValue(expr) {
  const e = unwrapParens(expr);
  if (!e) return false;
  if (ts.isStringLiteral(e) || ts.isNoSubstitutionTemplateLiteral(e)) {
    return e.text.trim() === "button";
  }
  if (ts.isConditionalExpression(e)) {
    return hasButtonAsTagValue(e.whenTrue) || hasButtonAsTagValue(e.whenFalse);
  }
  const folded = extractInlineStringValue(e);
  return folded !== null && folded.trim() === "button";
}

function isAllowedRawInputTypeExpr(expr) {
  const e = unwrapParens(expr);
  if (!e) return false;
  if (ts.isStringLiteral(e) || ts.isNoSubstitutionTemplateLiteral(e)) {
    return ALLOWED_RAW_INPUT_TYPES.has(e.text.trim().toLowerCase());
  }
  if (ts.isConditionalExpression(e)) {
    return isAllowedRawInputTypeExpr(e.whenTrue) && isAllowedRawInputTypeExpr(e.whenFalse);
  }
  const folded = extractInlineStringValue(e);
  return folded !== null && ALLOWED_RAW_INPUT_TYPES.has(folded.trim().toLowerCase());
}

function isShapePropRoundedLiteral(node, sf) {
  if (!ts.isStringLiteral(node) && !ts.isNoSubstitutionTemplateLiteral(node)) return false;
  if (node.text.trim() !== "rounded") return false;

  let child = node;
  let cur = node.parent;
  while (cur) {
    if (ts.isJsxAttribute(cur)) {
      return cur.name.getText(sf) === "shape";
    }
    if (ts.isBindingElement(cur) || ts.isParameter(cur)) {
      return cur.initializer === child && cur.name.getText(sf) === "shape";
    }
    if (
      ts.isBinaryExpression(cur) &&
      (cur.operatorToken.kind === ts.SyntaxKind.EqualsEqualsEqualsToken ||
        cur.operatorToken.kind === ts.SyntaxKind.ExclamationEqualsEqualsToken ||
        cur.operatorToken.kind === ts.SyntaxKind.EqualsEqualsToken ||
        cur.operatorToken.kind === ts.SyntaxKind.ExclamationEqualsToken)
    ) {
      const other = unwrapParens(cur.left === child ? cur.right : cur.left);
      if (other && ts.isIdentifier(other) && other.text === "shape") return true;
      if (other && ts.isPropertyAccessExpression(other) && other.name.text === "shape") return true;
      return false;
    }
    if (
      ts.isParenthesizedExpression(cur) ||
      ts.isJsxExpression(cur) ||
      ts.isConditionalExpression(cur) ||
      ts.isAsExpression(cur) ||
      ts.isSatisfiesExpression(cur) ||
      (ts.isBinaryExpression(cur) &&
        (cur.operatorToken.kind === ts.SyntaxKind.BarBarToken ||
          cur.operatorToken.kind === ts.SyntaxKind.QuestionQuestionToken ||
          cur.operatorToken.kind === ts.SyntaxKind.AmpersandAmpersandToken))
    ) {
      child = cur;
      cur = cur.parent;
      continue;
    }
    return false;
  }
  return false;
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

function isFontStackOwnerFile(normRel) {
  return FONT_STACK_OWNER_FILES.has(normRel) || normRel.startsWith("designsystem/packs/");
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

function scanCssStylePurity(normRel, rawCss) {
  if (isStylePinTableCss(normRel)) return [];
  const clean = stripCssBlockComments(rawCss);
  const hits = [];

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
    normRel === "designsystem/core/styles/swatchDeck.css"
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
 * 基于真实 TypeScript TSX AST + CSS 的全仓单文件视觉纯度单源扫描器（Gate #26，全目录严格 0 容忍）：
 * - 形状：`rounded-full` 与裸 `rounded`（跳过 JSX `shape="rounded"` 与 `shape = "rounded"` 默认参数）
 * - 阴影：裸 `shadow` / `shadow-2xs..2xl` / `shadow-inner` / 非令牌任意阴影（放行 `shadow-none` 与令牌阴影）
 * - 控件：裸 `<button>`、可见裸文本 `<input>`、`<Surface as="button">` 与 `<Button>`/`<IconButton>` 混挂 `mio-pressable`
 * - 边框：固定/小数 `border*` 与 `divide-[xy]*`
 * - 动效：硬编码 `duration-*`/`delay-*`/`ease-*`、内联 `style.transition` 与非令牌 CSS 动效
 * - 字体：硬编码 `font-[...]`、内联 `fontFamily` 与非令牌 CSS `font-family`
 */
export function scanStylePurityForFile(rel, content, existingSf = null) {
  const normRel = normalizeRelPath(rel);
  if (isStylePurityExcludedPath(normRel)) return [];
  if (normRel.endsWith(".css")) {
    return scanCssStylePurity(normRel, content);
  }
  if (!/\.(?:ts|tsx)$/.test(normRel)) return [];

  const hits = [];
  const sf = existingSf ?? parseSourceFile(normRel, content);
  const lineOf = (pos) => sf.getLineAndCharacterOfPosition(pos).line + 1;

  const inspectClassText = (text, pos, { skipBareRounded = false } = {}) => {
    const line = lineOf(pos);
    for (const rawTok of text.split(/\s+/)) {
      if (!rawTok) continue;
      const base = stripTwVariantsAndBang(rawTok);
      if (ROUNDED_FULL_BASE_RE.test(base)) hits.push(`${normRel}:${line} [rounded-full] (${rawTok})`);
      if (!skipBareRounded && BARE_ROUNDED_BASE_RE.test(base)) {
        hits.push(`${normRel}:${line} [bare-rounded] (${rawTok})`);
      }
      if (RAW_SHADOW_BASE_RE.test(base)) hits.push(`${normRel}:${line} [raw-shadow] (${rawTok})`);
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
      if (PSEUDO_BUTTON_TAGS.has(tag) && !RAW_BUTTON_ALLOWED_FILES.has(normRel)) {
        for (const prop of node.attributes.properties) {
          if (ts.isJsxAttribute(prop) && prop.name.getText(sf) === "role" && prop.initializer) {
            const init = ts.isJsxExpression(prop.initializer)
              ? prop.initializer.expression
              : prop.initializer;
            if (init && hasButtonAsTagValue(init)) {
              hits.push(
                `${normRel}:${lineOf(prop.getStart(sf))} [pseudo-button] (<${tag} role="button"> — use Button / NativeButton)`,
              );
            }
          }
        }
      }
      if (tag === "textarea" && !RAW_TEXTAREA_ALLOWED_FILES.has(normRel)) {
        hits.push(`${normRel}:${lineOf(node.getStart(sf))} [raw-textarea] (<textarea>)`);
      }
      if (tag === "select") {
        hits.push(`${normRel}:${lineOf(node.getStart(sf))} [raw-select] (<select>)`);
      }
      if (tag === "input" && !RAW_TEXT_INPUT_ALLOWED_FILES.has(normRel)) {
        let typeAttr = null;
        for (const prop of node.attributes.properties) {
          if (ts.isJsxAttribute(prop) && prop.name.getText(sf) === "type") {
            typeAttr = prop;
          }
        }
        const typeInit = typeAttr?.initializer
          ? ts.isJsxExpression(typeAttr.initializer)
            ? typeAttr.initializer.expression
            : typeAttr.initializer
          : null;
        if (!typeInit || !isAllowedRawInputTypeExpr(typeInit)) {
          const desc = typeInit
            ? (extractInlineStringValue(typeInit) ?? typeInit.getText(sf))
            : "text";
          hits.push(
            `${normRel}:${lineOf(node.getStart(sf))} [raw-text-input] (<input type="${desc}">)`,
          );
        }
      }
      if (tag === "Surface") {
        for (const prop of node.attributes.properties) {
          if (ts.isJsxAttribute(prop) && prop.initializer) {
            const attrName = prop.name.getText(sf);
            const init = ts.isJsxExpression(prop.initializer)
              ? prop.initializer.expression
              : prop.initializer;
            if (attrName === "as" && init && hasButtonAsTagValue(init)) {
              hits.push(`${normRel}:${lineOf(prop.getStart(sf))} [surface-as-button] (<Surface as="button">)`);
            } else if (attrName === "role" && init && hasButtonAsTagValue(init)) {
              hits.push(
                `${normRel}:${lineOf(prop.getStart(sf))} [pseudo-button] (<Surface role="button"> — use InteractiveSurfaceCard / NativeButton)`,
              );
            }
          }
        }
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
      if (!isKey) {
        inspectClassText(node.text, node.getStart(sf), {
          skipBareRounded: isShapePropRoundedLiteral(node, sf),
        });
      }
    }

    ts.forEachChild(node, visit);
  };

  visit(sf);
  return hits;
}
