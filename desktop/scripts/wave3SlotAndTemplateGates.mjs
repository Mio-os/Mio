import fs from "node:fs";
import path from "node:path";
import ts from "typescript";

export const B_CLASS_TEMPLATE_FILES = [
  "designsystem/components/MasterDetailLayout.tsx",
  "designsystem/components/ColumnResizeHandles.tsx",
  "designsystem/components/ResizeHandle.tsx",
  "designsystem/components/EmptyState.tsx",
  "designsystem/components/StyleTuningPanel.tsx",
  "shared/components/ModelCapsule.tsx",
  "shared/components/ModelOptionList.tsx",
  "shared/components/ModelSelect.tsx",
  "shared/components/ThinkingLevelSelector.tsx",
  "shared/hostfs/HostDirectoryBrowserPanel.tsx",
  "shared/hostfs/NodeFilePreviewModal.tsx",
  "shared/layout/PageColumnResizeHandles.tsx",
  "shared/layout/PageStageShell.tsx",
  "shared/node/DisconnectedCard.tsx",
];
const B_CLASS_TEMPLATE_SET = new Set(B_CLASS_TEMPLATE_FILES);

const B_CLASS_NUMERIC_SIZE_RE =
  /(?:^|[\s"'`:])(?:min-|max-)?-?(?:w|h|size|top|right|bottom|left|inset(?:-[xy])?|p|px|py|pt|pr|pb|pl|ps|pe|m|mx|my|mt|mr|mb|ml|ms|me|gap(?:-[xy])?|space-[xy])-\[[^\]]*(?<![\d.])(?!0+(?:\.0+)?(?:px|rem)\b)\d+(?:\.\d+)?(?:px|rem)\b[^\]]*\]/g;
const B_CLASS_BORDER_OR_BG_RE =
  /(?:^|[\s"'`:])(?:border(?:-[trblxyse])?-mio-(?:hairline|strong)|border-\[var\(--mio-|bg-\[var\(--mio-|bg-(?:background|muted|primary|sidebar)\b|border-border\b)/g;
const B_CLASS_RAW_SLOT_RE = /(?<!var\(--)\bmio-slot-[a-z0-9-]+\b/g;
const B_CLASS_RAW_ROUNDED_RE = /(?:^|[\s"'`:])rounded(?:-[a-z0-9[\]()-]+)?(?=$|[\s"'`])/g;
const B_CLASS_FORBIDDEN_STYLE_PROPS = new Set([
  "background",
  "backgroundColor",
  "border",
  "borderTop",
  "borderRight",
  "borderBottom",
  "borderLeft",
  "borderColor",
  "borderRadius",
  "boxShadow",
  "color",
]);
const B_CLASS_FORBIDDEN_HTML_TAGS = new Set(["button", "input", "textarea", "select"]);

function normalizeRelPath(rel) {
  return rel.replace(/\\/g, "/");
}

function stripTsCommentsOnly(rawText) {
  const chars = Array.from(rawText);
  const scanner = ts.createScanner(ts.ScriptTarget.Latest, false, ts.LanguageVariant.JSX, rawText);
  let tok = scanner.scan();
  while (tok !== ts.SyntaxKind.EndOfFileToken) {
    if (
      tok === ts.SyntaxKind.SingleLineCommentTrivia ||
      tok === ts.SyntaxKind.MultiLineCommentTrivia
    ) {
      const start = scanner.getTokenPos();
      const end = scanner.getTextPos();
      for (let i = start; i < end; i++) {
        if (chars[i] !== "\n" && chars[i] !== "\r") chars[i] = " ";
      }
    }
    tok = scanner.scan();
  }
  return chars.join("");
}

function createTsSourceFile(rawText, filePath = "file.tsx") {
  return ts.createSourceFile(
    filePath,
    rawText,
    ts.ScriptTarget.Latest,
    true,
    filePath.endsWith(".tsx") ? ts.ScriptKind.TSX : ts.ScriptKind.TS,
  );
}

function lineOfPos(sf, pos) {
  return sf.getLineAndCharacterOfPosition(pos).line + 1;
}

function unwrapExpr(expr) {
  let cur = expr;
  while (
    cur &&
    (ts.isAsExpression(cur) ||
      ts.isSatisfiesExpression(cur) ||
      ts.isParenthesizedExpression(cur))
  ) {
    cur = cur.expression;
  }
  return cur;
}

/**
 * Gate #29A (Wave 3): 对单个 B 类业务模板执行 AST + 字符串级零样式扫描。
 */
export function scanBClassTemplateFile(rel, rawText) {
  const normRel = normalizeRelPath(rel);
  const hits = [];
  const sf = createTsSourceFile(rawText, normRel);

  // Collect same-file `const <name> = { ... }` object literals (unwrapping `as CSSProperties` / `satisfies`)
  const localStyleObjects = new Map();
  const collectStyleVars = (node) => {
    if (ts.isVariableDeclaration(node) && ts.isIdentifier(node.name) && node.initializer) {
      const unwrapped = unwrapExpr(node.initializer);
      if (unwrapped && ts.isObjectLiteralExpression(unwrapped)) {
        localStyleObjects.set(node.name.text, unwrapped);
      }
    }
    ts.forEachChild(node, collectStyleVars);
  };
  collectStyleVars(sf);

  const inspectStyleObject = (objExpr, fallbackPos) => {
    for (const prop of objExpr.properties) {
      if (!ts.isPropertyAssignment(prop) && !ts.isShorthandPropertyAssignment(prop)) continue;
      const propName = ts.isIdentifier(prop.name)
        ? prop.name.text
        : ts.isStringLiteral(prop.name)
          ? prop.name.text
          : null;
      if (propName && B_CLASS_FORBIDDEN_STYLE_PROPS.has(propName)) {
        hits.push(
          `${normRel}:${lineOfPos(sf, prop.getStart(sf) ?? fallbackPos)} (29A: B-class template forbids inline visual style "${propName}")`,
        );
      }
    }
  };

  const isNonClassJsxPropLiteral = (node) => {
    const p = node.parent;
    if (!p || !ts.isJsxAttribute(p) || !ts.isIdentifier(p.name)) return false;
    const attrName = p.name.text;
    return attrName !== "className" && !/Class(?:Name)?$/.test(attrName);
  };

  const checkClassTokens = (literalText, pos, skipRounded = false) => {
    const line = lineOfPos(sf, pos);
    for (const m of literalText.matchAll(B_CLASS_NUMERIC_SIZE_RE)) {
      hits.push(`${normRel}:${line} (29A: B-class template forbids numeric px/rem size "${m[0].trim()}")`);
    }
    for (const m of literalText.matchAll(B_CLASS_BORDER_OR_BG_RE)) {
      hits.push(`${normRel}:${line} (29A: B-class template forbids hand-rolled border/bg "${m[0].trim()}")`);
    }
    for (const m of literalText.matchAll(B_CLASS_RAW_SLOT_RE)) {
      hits.push(`${normRel}:${line} (29A: B-class template forbids raw slot class "${m[0]}")`);
    }
    if (!skipRounded) {
      for (const m of literalText.matchAll(B_CLASS_RAW_ROUNDED_RE)) {
        hits.push(`${normRel}:${line} (29A: B-class template forbids raw rounded class "${m[0].trim()}")`);
      }
    }
  };

  const visit = (node) => {
    if (ts.isStringLiteral(node) || ts.isNoSubstitutionTemplateLiteral(node)) {
      checkClassTokens(node.text, node.getStart(sf), isNonClassJsxPropLiteral(node));
    } else if (ts.isTemplateExpression(node)) {
      checkClassTokens(node.head.text, node.head.getStart(sf));
      for (const span of node.templateSpans) {
        checkClassTokens(span.literal.text, span.literal.getStart(sf));
      }
    } else if (
      (ts.isJsxOpeningElement(node) || ts.isJsxSelfClosingElement(node)) &&
      ts.isIdentifier(node.tagName) &&
      B_CLASS_FORBIDDEN_HTML_TAGS.has(node.tagName.text)
    ) {
      hits.push(
        `${normRel}:${lineOfPos(sf, node.getStart(sf))} (29A: B-class template forbids raw HTML <${node.tagName.text}>)`,
      );
    } else if (
      ts.isJsxAttribute(node) &&
      ts.isIdentifier(node.name) &&
      node.name.text === "style" &&
      node.initializer &&
      ts.isJsxExpression(node.initializer) &&
      node.initializer.expression
    ) {
      const styleExpr = unwrapExpr(node.initializer.expression);
      if (styleExpr && ts.isObjectLiteralExpression(styleExpr)) {
        inspectStyleObject(styleExpr, node.getStart(sf));
      } else if (styleExpr && ts.isIdentifier(styleExpr) && localStyleObjects.has(styleExpr.text)) {
        inspectStyleObject(localStyleObjects.get(styleExpr.text), node.getStart(sf));
      }
    }
    ts.forEachChild(node, visit);
  };

  visit(sf);
  return hits;
}

/**
 * Gate #29A (Wave 3): 全仓 14 份 B 类纯业务/布局模板 Fail-Closed 零样式门禁。
 */
export function findBClassTemplateStyleLeaks(srcDir) {
  const leaks = [];
  for (const rel of B_CLASS_TEMPLATE_FILES) {
    const full = path.join(srcDir, rel);
    if (!fs.existsSync(full)) {
      leaks.push(`${rel} (29A: managed B-class template missing fail-closed)`);
      continue;
    }
    const raw = fs.readFileSync(full, "utf8");
    leaks.push(...scanBClassTemplateFile(rel, raw));
  }
  return leaks;
}

function parseInterfaceMembersAndConstArray(filePath, interfaceName, constArrayName) {
  const raw = fs.readFileSync(filePath, "utf8");
  const sf = createTsSourceFile(raw, filePath);
  const ifaceKeys = [];
  const arrayKeys = [];
  let foundInterface = false;
  let foundArray = false;

  const visit = (node) => {
    if (ts.isInterfaceDeclaration(node) && node.name.text === interfaceName) {
      foundInterface = true;
      for (const member of node.members) {
        if (ts.isPropertySignature(member) && member.name) {
          if (ts.isIdentifier(member.name) || ts.isStringLiteral(member.name)) {
            ifaceKeys.push(member.name.text);
          }
        }
      }
    } else if (
      ts.isVariableDeclaration(node) &&
      ts.isIdentifier(node.name) &&
      node.name.text === constArrayName &&
      node.initializer
    ) {
      let expr = node.initializer;
      while (
        ts.isAsExpression(expr) ||
        ts.isSatisfiesExpression(expr) ||
        ts.isParenthesizedExpression(expr) ||
        (ts.isCallExpression(expr) && expr.arguments.length === 1)
      ) {
        expr = ts.isCallExpression(expr) ? expr.arguments[0] : expr.expression;
      }
      if (ts.isArrayLiteralExpression(expr)) {
        foundArray = true;
        for (const el of expr.elements) {
          if (ts.isStringLiteral(el) || ts.isNoSubstitutionTemplateLiteral(el)) {
            arrayKeys.push(el.text);
          }
        }
      }
    }
    ts.forEachChild(node, visit);
  };
  visit(sf);
  return { foundInterface, foundArray, ifaceKeys, arrayKeys };
}

function compareKeyLists(label, ifaceKeys, arrayKeys, expectedCount, leaks) {
  const ifaceSet = new Set(ifaceKeys);
  const arrSet = new Set(arrayKeys);
  if (ifaceKeys.length !== expectedCount || ifaceSet.size !== expectedCount) {
    leaks.push(`${label} (29B: expected ${expectedCount} unique interface keys, got ${ifaceKeys.length})`);
  }
  const missingInArr = [...ifaceSet].filter((k) => !arrSet.has(k));
  const extraInArr = [...arrSet].filter((k) => !ifaceSet.has(k));
  if (missingInArr.length > 0 || extraInArr.length > 0) {
    leaks.push(
      `${label} (29B: const key array drift — missing:[${missingInArr.join(",")}] extra:[${extraInArr.join(",")}])`,
    );
  }
}

function collectRuntimeRefsAndExports(sf) {
  const runtimeRefs = new Set();
  const exportedDefs = new Set();

  const hasExportModifier = (node) =>
    Array.isArray(node.modifiers) &&
    node.modifiers.some((m) => m.kind === ts.SyntaxKind.ExportKeyword);

  const visit = (node) => {
    if (
      ts.isImportDeclaration(node) ||
      ts.isExportDeclaration(node) ||
      ts.isImportEqualsDeclaration(node) ||
      ts.isInterfaceDeclaration(node) ||
      ts.isTypeAliasDeclaration(node) ||
      ts.isTypeNode(node)
    ) {
      return;
    }

    if (ts.isFunctionDeclaration(node) && node.name && hasExportModifier(node)) {
      exportedDefs.add(node.name.text);
    } else if (ts.isVariableStatement(node) && hasExportModifier(node)) {
      for (const decl of node.declarationList.declarations) {
        if (ts.isIdentifier(decl.name)) exportedDefs.add(decl.name.text);
      }
    }

    if (ts.isJsxOpeningElement(node) || ts.isJsxSelfClosingElement(node)) {
      if (ts.isIdentifier(node.tagName)) {
        runtimeRefs.add(node.tagName.text);
      } else if (ts.isPropertyAccessExpression(node.tagName)) {
        runtimeRefs.add(node.tagName.name.text);
      }
    } else if (ts.isIdentifier(node)) {
      const p = node.parent;
      const isNonRefPosition =
        (ts.isVariableDeclaration(p) && p.name === node) ||
        (ts.isFunctionDeclaration(p) && p.name === node) ||
        (ts.isFunctionExpression(p) && p.name === node) ||
        (ts.isClassDeclaration(p) && p.name === node) ||
        (ts.isClassExpression(p) && p.name === node) ||
        (ts.isParameter(p) && p.name === node) ||
        (ts.isMethodDeclaration(p) && p.name === node) ||
        (ts.isPropertyDeclaration(p) && p.name === node) ||
        (ts.isPropertyAssignment(p) && p.name === node) ||
        (ts.isPropertyAccessExpression(p) && p.name === node) ||
        (ts.isJsxAttribute(p) && p.name === node) ||
        (ts.isJsxClosingElement(p) && p.tagName === node) ||
        (ts.isLabeledStatement(p) && p.label === node) ||
        (ts.isBreakOrContinueStatement(p) && p.label === node);
      if (!isNonRefPosition) {
        runtimeRefs.add(node.text);
      }
    }

    ts.forEachChild(node, visit);
  };

  visit(sf);
  return { runtimeRefs, exportedDefs };
}

/**
 * Gate #29B (Wave 3): A 类 StylePackControls(19) + StylePackComposites(15) 零 Write-Only、全派发与外部零 Default* 绕过门禁。
 */
export function findControlAndCompositeSlotLeaks(srcDir) {
  const leaks = [];
  const stylePackPath = path.join(srcDir, "designsystem/core/stylePack.ts");
  const compositesPath = path.join(srcDir, "designsystem/core/stylePackComposites.ts");

  if (!fs.existsSync(stylePackPath)) {
    leaks.push("designsystem/core/stylePack.ts (29B: missing stylePack.ts fail-closed)");
    return leaks;
  }
  if (!fs.existsSync(compositesPath)) {
    leaks.push("designsystem/core/stylePackComposites.ts (29B: missing stylePackComposites.ts fail-closed)");
    return leaks;
  }

  const controls = parseInterfaceMembersAndConstArray(
    stylePackPath,
    "StylePackControls",
    "STYLE_PACK_CONTROL_KEYS",
  );
  const composites = parseInterfaceMembersAndConstArray(
    compositesPath,
    "StylePackComposites",
    "STYLE_PACK_COMPOSITE_KEYS",
  );

  if (!controls.foundInterface || !controls.foundArray) {
    leaks.push("designsystem/core/stylePack.ts (29B: cannot parse StylePackControls / STYLE_PACK_CONTROL_KEYS)");
    return leaks;
  }
  if (!composites.foundInterface || !composites.foundArray) {
    leaks.push("designsystem/core/stylePackComposites.ts (29B: cannot parse StylePackComposites / STYLE_PACK_COMPOSITE_KEYS)");
    return leaks;
  }

  compareKeyLists("StylePackControls", controls.ifaceKeys, controls.arrayKeys, 19, leaks);
  compareKeyLists("StylePackComposites", composites.ifaceKeys, composites.arrayKeys, 15, leaks);

  const allRawEntries = [];
  const collect = (dir) => {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const full = path.join(dir, entry.name);
      if (entry.isDirectory()) {
        if (entry.name === "__tests__") continue;
        collect(full);
      } else if (/\.(?:ts|tsx)$/.test(entry.name) && !entry.name.includes(".test.")) {
        const rel = normalizeRelPath(path.relative(srcDir, full));
        if (rel.startsWith("api/generated/")) continue;
        allRawEntries.push({ rel, raw: fs.readFileSync(full, "utf8") });
      }
    }
  };
  collect(srcDir);

  // Only comment-strip `designsystem/components/` (~20 files) for dispatcher verification
  const componentCodeList = allRawEntries
    .filter(({ rel }) => rel.startsWith("designsystem/components/"))
    .map(({ raw }) => stripTsCommentsOnly(raw));

  // Lazy AST consumer resolution: parse only consumer files mentioning an unsatisfied slot key
  const remainingSlots = new Set([...controls.ifaceKeys, ...composites.ifaceKeys]);
  const consumedSlots = new Set();
  for (const { rel, raw } of allRawEntries) {
    if (remainingSlots.size === 0) break;
    if (
      rel.startsWith("designsystem/core/") ||
      rel.startsWith("designsystem/packs/") ||
      rel === "designsystem/index.ts"
    ) {
      continue;
    }
    let mentionsAny = false;
    for (const key of remainingSlots) {
      if (raw.includes(key)) {
        mentionsAny = true;
        break;
      }
    }
    if (!mentionsAny) continue;
    const sf = createTsSourceFile(raw, rel);
    const { runtimeRefs, exportedDefs } = collectRuntimeRefsAndExports(sf);
    for (const key of [...remainingSlots]) {
      if (!exportedDefs.has(key) && runtimeRefs.has(key)) {
        consumedSlots.add(key);
        remainingSlots.delete(key);
      }
    }
  }

  // 1) 校验每个 Control 键必须经 useStylePackControl("<Key>") 派发且具 >= 1 AST 真实运行时生产消费者
  for (const key of controls.ifaceKeys) {
    const dispatchRe = new RegExp(`\\buseStylePackControl\\s*\\(\\s*["']${key}["']\\s*\\)`);
    if (!componentCodeList.some((code) => dispatchRe.test(code))) {
      leaks.push(`StylePackControls.${key} (29B: missing useStylePackControl("${key}") dispatcher in designsystem/components/)`);
    }
    if (!consumedSlots.has(key)) {
      leaks.push(`StylePackControls.${key} (29B: Write-Only control slot has 0 production consumers)`);
    }
  }

  // 2) 校验每个 Composite 键必须经 useStylePackComposite("<Key>") 派发且具 >= 1 AST 真实运行时生产消费者
  for (const key of composites.ifaceKeys) {
    const dispatchRe = new RegExp(`\\buseStylePackComposite\\s*\\(\\s*["']${key}["']\\s*\\)`);
    if (!componentCodeList.some((code) => dispatchRe.test(code))) {
      leaks.push(`StylePackComposites.${key} (29B: missing useStylePackComposite("${key}") dispatcher in designsystem/components/)`);
    }
    if (!consumedSlots.has(key)) {
      leaks.push(`StylePackComposites.${key} (29B: Write-Only composite slot has 0 production consumers)`);
    }
  }

  // 3) Wave 6: 全仓 100% 严禁直调、定义或导出任何控件/复合组件 Default<Key>（零目录豁免）
  const defaultNames = [...controls.ifaceKeys, ...composites.ifaceKeys].map((k) => `Default${k}`);
  const forbiddenDefaultRe = new RegExp(`\\b(?:${defaultNames.join("|")})\\b`, "g");
  for (const { rel, raw } of allRawEntries) {
    forbiddenDefaultRe.lastIndex = 0;
    if (!forbiddenDefaultRe.test(raw)) continue;
    const code = stripTsCommentsOnly(raw);
    forbiddenDefaultRe.lastIndex = 0;
    for (const m of code.matchAll(forbiddenDefaultRe)) {
      const line = code.slice(0, m.index).split("\n").length;
      leaks.push(`${rel}:${line} (29B: retired default symbol ${m[0]} is forbidden anywhere in src/)`);
    }
  }

  return leaks;
}
