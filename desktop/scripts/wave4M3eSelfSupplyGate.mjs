import fs from "node:fs";
import path from "node:path";
import ts from "typescript";

const REQUIRED_CHROME_KEYS = ["DesktopShell", "MobileShell", "LockscreenShell", "WindowControls"];
const REQUIRED_CHAT_STAGE_KEYS = [
  "MessageFrame",
  "ComposerChrome",
  "ChatSidebarFrame",
  "TurnProcessChrome",
];
const FORBIDDEN_DEFAULT_IDENT_RE = /^Default[A-Z][A-Za-z0-9_]*$/;
const FORBIDDEN_IDENT_SET = new Set([
  "WindowControlsCluster",
  "DEFAULT_APP_ICONS",
  "NEUTRAL_COMMON_CONTROL_PINS",
  "NEUTRAL_LIGHT_MODE_PINS",
  "NEUTRAL_DARK_MODE_PINS",
  "getNeutralPreviewShadowPins",
]);

/**
 * 全仓 6 套 Desktop OS StylePack 148/148 TSX + 121/121 明暗 CSS 引脚零回落契约清单（Wave 6 G-W6-7）：
 * 每包精确锁定：入口文件、导出包常量、5 槽 + 3 引脚表标识符、4 槽表格文件、图标索引目录、引脚表文件，
 * 以及扫描回落禁止列表的文件目录/根目录补充文件。
 */
export const DESKTOP_ALL_PACK_SPECS = [
  {
    id: "m3e",
    packVar: "m3ePack",
    entryRel: "designsystem/packs/m3e/index.ts",
    scanDirs: ["designsystem/packs/m3e"],
    extraScanFiles: [],
    bindings: [
      ["controls", "M3E_CONTROLS"],
      ["composites", "M3E_COMPOSITES"],
      ["chrome", "M3E_CHROME"],
      ["chatStage", "M3E_CHAT_STAGE"],
      ["iconPack", "M3E_ICON_PACK"],
    ],
    pinBindings: [
      ["controlPins", "M3E_CONTROL_PINS"],
      ["lightPins", "M3E_LIGHT_PINS"],
      ["darkPins", "M3E_DARK_PINS"],
    ],
    pinsFile: "designsystem/packs/m3e/m3ePins.ts",
    controlsFile: "designsystem/packs/m3e/controls/index.ts",
    compositesFile: "designsystem/packs/m3e/composites/index.ts",
    chromeFile: "designsystem/packs/m3e/chrome/index.ts",
    chatStageFile: "designsystem/packs/m3e/chatStage/M3eChatStage.tsx",
    iconsDir: "designsystem/packs/m3e/icons",
    iconSpecsVar: "ALL_M3E_ICON_SPECS",
  },
  {
    id: "fluid",
    packVar: "fluidPack",
    entryRel: "designsystem/packs/fluid/index.ts",
    scanDirs: ["designsystem/packs/fluid"],
    extraScanFiles: [],
    bindings: [
      ["controls", "FLUID_CONTROLS"],
      ["composites", "FLUID_COMPOSITES"],
      ["chrome", "FLUID_CHROME"],
      ["chatStage", "FLUID_CHAT_STAGE"],
      ["iconPack", "FLUID_ICON_PACK"],
    ],
    pinBindings: [
      ["controlPins", "FLUID_CONTROL_PINS"],
      ["lightPins", "FLUID_LIGHT_PINS"],
      ["darkPins", "FLUID_DARK_PINS"],
    ],
    pinsFile: "designsystem/packs/fluid/fluidPins.ts",
    controlsFile: "designsystem/packs/fluid/controls/index.ts",
    compositesFile: "designsystem/packs/fluid/composites/index.ts",
    chromeFile: "designsystem/packs/fluid/chrome/index.ts",
    chatStageFile: "designsystem/packs/fluid/chatStage/FluidChatStage.tsx",
    iconsDir: "designsystem/packs/fluid/icons",
    iconSpecsVar: "ALL_FLUID_ICON_SPECS",
  },
  {
    id: "neumorphism",
    packVar: "neumorphismPack",
    entryRel: "designsystem/packs/neumorphism/index.ts",
    scanDirs: ["designsystem/packs/neumorphism"],
    extraScanFiles: [],
    bindings: [
      ["controls", "NEUMORPHISM_CONTROLS"],
      ["composites", "NEUMORPHISM_COMPOSITES"],
      ["chrome", "NEUMORPHISM_CHROME"],
      ["chatStage", "NEUMORPHISM_CHAT_STAGE"],
      ["iconPack", "NEUMORPHISM_ICON_PACK"],
    ],
    pinBindings: [
      ["controlPins", "NEUMORPHISM_CONTROL_PINS"],
      ["lightPins", "NEUMORPHISM_LIGHT_PINS"],
      ["darkPins", "NEUMORPHISM_DARK_PINS"],
    ],
    pinsFile: "designsystem/packs/neumorphism/neumorphismPins.ts",
    controlsFile: "designsystem/packs/neumorphism/controls/index.ts",
    compositesFile: "designsystem/packs/neumorphism/composites/index.ts",
    chromeFile: "designsystem/packs/neumorphism/chrome/index.ts",
    chatStageFile: "designsystem/packs/neumorphism/chatStage/NeumorphismChatStage.tsx",
    iconsDir: "designsystem/packs/neumorphism/icons",
    iconSpecsVar: "ALL_NEUMORPHISM_ICON_SPECS",
  },
  {
    id: "liquid_glass",
    packVar: "liquidGlassPack",
    entryRel: "designsystem/packs/liquid_glass/index.ts",
    scanDirs: ["designsystem/packs/liquid_glass"],
    extraScanFiles: [],
    bindings: [
      ["controls", "LIQUID_GLASS_CONTROLS"],
      ["composites", "LIQUID_GLASS_COMPOSITES"],
      ["chrome", "LIQUID_GLASS_CHROME"],
      ["chatStage", "LIQUID_GLASS_CHAT_STAGE"],
      ["iconPack", "LIQUID_GLASS_ICON_PACK"],
    ],
    pinBindings: [
      ["controlPins", "LIQUID_GLASS_CONTROL_PINS"],
      ["lightPins", "LIQUID_GLASS_LIGHT_PINS"],
      ["darkPins", "LIQUID_GLASS_DARK_PINS"],
    ],
    pinsFile: "designsystem/packs/liquid_glass/liquidGlassPins.ts",
    controlsFile: "designsystem/packs/liquid_glass/controls/index.ts",
    compositesFile: "designsystem/packs/liquid_glass/composites/index.ts",
    chromeFile: "designsystem/packs/liquid_glass/chrome/index.ts",
    chatStageFile: "designsystem/packs/liquid_glass/chatStage/LiquidGlassChatStage.tsx",
    iconsDir: "designsystem/packs/liquid_glass/icons",
    iconSpecsVar: "ALL_LIQUID_GLASS_ICON_SPECS",
  },
  {
    id: "dev_brutalist",
    packVar: "devBrutalistPack",
    entryRel: "designsystem/packs/dev/brutalist.tsx",
    scanDirs: ["designsystem/packs/dev/brutalist"],
    extraScanFiles: [
      "designsystem/packs/dev/brutalist.tsx",
      "designsystem/packs/dev/brutalistChrome.tsx",
      "designsystem/packs/dev/brutalistPalette.ts",
      "designsystem/packs/dev/brutalistStageAndControls.tsx",
    ],
    bindings: [
      ["controls", "BRUTALIST_CONTROLS"],
      ["composites", "BRUTALIST_COMPOSITES"],
      ["chrome", "BRUTALIST_CHROME"],
      ["chatStage", "BRUTALIST_CHAT_STAGE"],
      ["iconPack", "BRUTALIST_ICON_PACK"],
    ],
    pinBindings: [
      ["controlPins", "BRUTALIST_CONTROL_PINS"],
      ["lightPins", "BRUTALIST_LIGHT_PINS"],
      ["darkPins", "BRUTALIST_DARK_PINS"],
    ],
    pinsFile: "designsystem/packs/dev/brutalist/brutalistPins.ts",
    controlsFile: "designsystem/packs/dev/brutalist/controls/index.ts",
    compositesFile: "designsystem/packs/dev/brutalist/composites/index.ts",
    chromeFile: "designsystem/packs/dev/brutalist/chrome/index.ts",
    chatStageFile: "designsystem/packs/dev/brutalist/chatStage/BrutalistChatStage.tsx",
    iconsDir: "designsystem/packs/dev/brutalist/icons",
    iconSpecsVar: "ALL_BRUTALIST_ICON_SPECS",
  },
  {
    id: "dev_eink",
    packVar: "devEinkPack",
    entryRel: "designsystem/packs/dev/eink.tsx",
    scanDirs: ["designsystem/packs/dev/eink"],
    extraScanFiles: [
      "designsystem/packs/dev/eink.tsx",
      "designsystem/packs/dev/einkPalette.ts",
    ],
    bindings: [
      ["controls", "EINK_CONTROLS"],
      ["composites", "EINK_COMPOSITES"],
      ["chrome", "EINK_CHROME"],
      ["chatStage", "EINK_CHAT_STAGE"],
      ["iconPack", "EINK_ICON_PACK"],
    ],
    pinBindings: [
      ["controlPins", "EINK_CONTROL_PINS"],
      ["lightPins", "EINK_LIGHT_PINS"],
      ["darkPins", "EINK_DARK_PINS"],
    ],
    pinsFile: "designsystem/packs/dev/eink/einkPins.ts",
    controlsFile: "designsystem/packs/dev/eink/controls/index.ts",
    compositesFile: "designsystem/packs/dev/eink/composites/index.ts",
    chromeFile: "designsystem/packs/dev/eink/chrome/index.ts",
    chatStageFile: "designsystem/packs/dev/eink/chatStage/EinkChatStage.tsx",
    iconsDir: "designsystem/packs/dev/eink/icons",
    iconSpecsVar: "ALL_EINK_ICON_SPECS",
  },
];

function normalizeRelPath(rel) {
  return rel.replace(/\\/g, "/");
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

function isObjectFreezeCall(expr) {
  if (!ts.isCallExpression(expr) || expr.arguments.length !== 1) return false;
  const cal = expr.expression;
  return (
    ts.isPropertyAccessExpression(cal) &&
    ts.isIdentifier(cal.expression) &&
    cal.expression.text === "Object" &&
    cal.name.text === "freeze"
  );
}

function unwrapExpr(expr) {
  let cur = expr;
  while (
    cur &&
    (ts.isAsExpression(cur) ||
      ts.isSatisfiesExpression(cur) ||
      ts.isParenthesizedExpression(cur) ||
      isObjectFreezeCall(cur))
  ) {
    cur = ts.isCallExpression(cur) ? cur.arguments[0] : cur.expression;
  }
  return cur;
}

function isNullishOrEmptyInitializer(rawExpr) {
  const expr = unwrapExpr(rawExpr);
  if (!expr) return true;
  if (expr.kind === ts.SyntaxKind.NullKeyword) return true;
  if (ts.isIdentifier(expr) && expr.text === "undefined") return true;
  if (ts.isVoidExpression(expr)) return true;
  if (ts.isObjectLiteralExpression(expr) && expr.properties.length === 0) return true;
  if ((ts.isStringLiteral(expr) || ts.isNoSubstitutionTemplateLiteral(expr)) && expr.text.trim().length === 0) {
    return true;
  }
  return false;
}

function extractValidObjectLiteralEntries(objExpr) {
  const entries = new Map();
  for (const prop of objExpr.properties) {
    if (ts.isShorthandPropertyAssignment(prop)) {
      if (prop.name.text !== "undefined") {
        entries.set(prop.name.text, prop.name);
      }
    } else if (ts.isPropertyAssignment(prop)) {
      const key =
        ts.isIdentifier(prop.name) || ts.isStringLiteral(prop.name) ? prop.name.text : null;
      if (!key) continue;
      if (isNullishOrEmptyInitializer(prop.initializer)) continue;
      entries.set(key, prop.initializer);
    }
  }
  return entries;
}

function findMultipleConstObjectEntriesInFile(filePath, constNames) {
  const result = new Map();
  if (!fs.existsSync(filePath)) return result;
  const wanted = new Set(constNames);
  const sf = createTsSourceFile(fs.readFileSync(filePath, "utf8"), filePath);
  const visit = (node) => {
    if (result.size === wanted.size) return;
    if (
      ts.isVariableDeclaration(node) &&
      ts.isIdentifier(node.name) &&
      wanted.has(node.name.text) &&
      node.initializer
    ) {
      const expr = unwrapExpr(node.initializer);
      if (expr && ts.isObjectLiteralExpression(expr)) {
        result.set(node.name.text, extractValidObjectLiteralEntries(expr));
        return;
      }
    }
    ts.forEachChild(node, visit);
  };
  visit(sf);
  return result;
}

function findConstObjectEntriesInFile(filePath, constName) {
  return findMultipleConstObjectEntriesInFile(filePath, [constName]).get(constName) ?? null;
}

function findMultipleConstArraysInFile(filePath, constNames) {
  const result = new Map();
  if (!fs.existsSync(filePath)) return result;
  const wanted = new Set(constNames);
  const sf = createTsSourceFile(fs.readFileSync(filePath, "utf8"), filePath);
  const visit = (node) => {
    if (result.size === wanted.size) return;
    if (
      ts.isVariableDeclaration(node) &&
      ts.isIdentifier(node.name) &&
      wanted.has(node.name.text) &&
      node.initializer
    ) {
      const expr = unwrapExpr(node.initializer);
      if (expr && ts.isArrayLiteralExpression(expr)) {
        const items = [];
        for (const el of expr.elements) {
          if (ts.isStringLiteral(el) || ts.isNoSubstitutionTemplateLiteral(el)) {
            items.push(el.text);
          }
        }
        result.set(node.name.text, items);
        return;
      }
    }
    ts.forEachChild(node, visit);
  };
  visit(sf);
  return result;
}

function findConstArrayStringsInFile(filePath, constName) {
  return findMultipleConstArraysInFile(filePath, [constName]).get(constName) ?? null;
}

function isNonEmptyIconSpecExpr(rawExpr) {
  const expr = unwrapExpr(rawExpr);
  if (!expr) return false;
  if (ts.isStringLiteral(expr) || ts.isNoSubstitutionTemplateLiteral(expr)) {
    return expr.text.trim().length > 0;
  }
  if (ts.isObjectLiteralExpression(expr)) {
    const entries = extractValidObjectLiteralEntries(expr);
    for (const [k, v] of entries) {
      if (k === "paths" || k === "circles" || k === "rects") {
        const arr = unwrapExpr(v);
        if (arr && ts.isArrayLiteralExpression(arr) && arr.elements.length > 0) {
          if (k !== "paths") return true;
          if (
            arr.elements.some(
              (el) =>
                (ts.isStringLiteral(el) || ts.isNoSubstitutionTemplateLiteral(el)) &&
                el.text.trim().length > 0,
            )
          ) {
            return true;
          }
        }
      }
    }
  }
  return false;
}

function collectWiredIconSpecKeys(iconsDir, iconSpecsVar, iconPackIdent) {
  const indexPath = path.join(iconsDir, "index.ts");
  if (!fs.existsSync(indexPath)) return null;
  const indexSf = createTsSourceFile(fs.readFileSync(indexPath, "utf8"), indexPath);

  const importMap = new Map();
  let specsObj = null;
  let hasValidIconPackDecl = false;
  let iconSpecsConsumed = false;
  const visitIndex = (node) => {
    if (
      ts.isImportDeclaration(node) &&
      ts.isStringLiteral(node.moduleSpecifier) &&
      node.importClause?.namedBindings &&
      ts.isNamedImports(node.importClause.namedBindings)
    ) {
      const modSpec = node.moduleSpecifier.text;
      if (modSpec.startsWith("./")) {
        for (const el of node.importClause.namedBindings.elements) {
          const base = path.join(iconsDir, modSpec.slice(2));
          const resolved = fs.existsSync(`${base}.ts`) ? `${base}.ts` : `${base}.tsx`;
          importMap.set(el.name.text, {
            file: resolved,
            exportedName: (el.propertyName ?? el.name).text,
          });
        }
      }
    } else if (
      ts.isVariableDeclaration(node) &&
      ts.isIdentifier(node.name) &&
      node.name.text === iconSpecsVar &&
      node.initializer
    ) {
      const expr = unwrapExpr(node.initializer);
      if (expr && ts.isObjectLiteralExpression(expr)) specsObj = expr;
    } else if (
      iconPackIdent &&
      ts.isVariableDeclaration(node) &&
      ts.isIdentifier(node.name) &&
      node.name.text === iconPackIdent &&
      node.initializer
    ) {
      if (!isNullishOrEmptyInitializer(node.initializer)) {
        hasValidIconPackDecl = true;
      }
    } else if (
      ts.isCallExpression(node) &&
      ts.isPropertyAccessExpression(node.expression) &&
      ts.isIdentifier(node.expression.expression) &&
      node.expression.expression.text === "Object" &&
      (node.expression.name.text === "entries" || node.expression.name.text === "keys") &&
      node.arguments.length >= 1
    ) {
      const firstArg = unwrapExpr(node.arguments[0]);
      if (firstArg && ts.isIdentifier(firstArg) && firstArg.text === iconSpecsVar) {
        iconSpecsConsumed = true;
      }
    }
    ts.forEachChild(node, visitIndex);
  };
  visitIndex(indexSf);
  if (!specsObj) return null;
  if (iconPackIdent && (!hasValidIconPackDecl || !iconSpecsConsumed)) return null;

  const keys = new Set();
  for (const prop of specsObj.properties) {
    if (ts.isSpreadAssignment(prop) && ts.isIdentifier(prop.expression)) {
      const info = importMap.get(prop.expression.text);
      if (!info) continue;
      const dictEntries = findConstObjectEntriesInFile(info.file, info.exportedName);
      if (!dictEntries) continue;
      for (const [k, v] of dictEntries) {
        if (isNonEmptyIconSpecExpr(v)) keys.add(k);
      }
    } else if (ts.isPropertyAssignment(prop)) {
      const k =
        ts.isIdentifier(prop.name) || ts.isStringLiteral(prop.name) ? prop.name.text : null;
      if (k && isNonEmptyIconSpecExpr(prop.initializer)) keys.add(k);
    }
  }
  return [...keys];
}

function checkForbiddenModuleSpec(packId, spec, normRel, line, leaks) {
  if (spec === "lucide-react" || spec.startsWith("lucide-react/")) {
    leaks.push(`${normRel}:${line} (30: ${packId} must not import lucide-react)`);
  }
  if (/(?:^|\/)core\/defaults(?:\/|$)/.test(spec)) {
    leaks.push(`${normRel}:${line} (30: ${packId} must not import core/defaults "${spec}")`);
  }
}

function scanPackFileForFallbackLeaks(packId, rel, rawText) {
  const normRel = normalizeRelPath(rel);
  const leaks = [];
  const sf = createTsSourceFile(rawText, normRel);
  const lineOf = (pos) => sf.getLineAndCharacterOfPosition(pos).line + 1;

  const visit = (node) => {
    if (
      (ts.isImportDeclaration(node) || ts.isExportDeclaration(node)) &&
      node.moduleSpecifier &&
      ts.isStringLiteral(node.moduleSpecifier)
    ) {
      checkForbiddenModuleSpec(packId, node.moduleSpecifier.text, normRel, lineOf(node.getStart(sf)), leaks);
    }

    if (ts.isCallExpression(node) && node.arguments.length >= 1) {
      const isDynImport = node.expression.kind === ts.SyntaxKind.ImportKeyword;
      const isRequire = ts.isIdentifier(node.expression) && node.expression.text === "require";
      const firstArg = node.arguments[0];
      if ((isDynImport || isRequire) && (ts.isStringLiteral(firstArg) || ts.isNoSubstitutionTemplateLiteral(firstArg))) {
        checkForbiddenModuleSpec(packId, firstArg.text, normRel, lineOf(node.getStart(sf)), leaks);
      }
    }

    if (
      ts.isElementAccessExpression(node) &&
      (ts.isStringLiteral(node.argumentExpression) ||
        ts.isNoSubstitutionTemplateLiteral(node.argumentExpression))
    ) {
      const propName = node.argumentExpression.text;
      if (FORBIDDEN_IDENT_SET.has(propName) || FORBIDDEN_DEFAULT_IDENT_RE.test(propName)) {
        leaks.push(`${normRel}:${lineOf(node.getStart(sf))} (30: ${packId} must not fallback to ${propName})`);
      }
    }

    if (ts.isIdentifier(node)) {
      const name = node.text;
      if (FORBIDDEN_IDENT_SET.has(name) || FORBIDDEN_DEFAULT_IDENT_RE.test(name)) {
        const p = node.parent;
        const isStringPropKey =
          (ts.isPropertyAssignment(p) && p.name === node) ||
          (ts.isJsxAttribute(p) && p.name === node);
        if (!isStringPropKey) {
          leaks.push(`${normRel}:${lineOf(node.getStart(sf))} (30: ${packId} must not fallback to ${name})`);
        }
      }
    }

    ts.forEachChild(node, visit);
  };

  visit(sf);
  return leaks;
}

function verifyKeySet(label, expectedKeys, actualKeys, leaks) {
  if (!actualKeys) {
    leaks.push(`${label} (30: missing or unparseable socket table fail-closed)`);
    return;
  }
  const actualSet = new Set(actualKeys);
  const missing = expectedKeys.filter((k) => !actualSet.has(k));
  if (missing.length > 0) {
    leaks.push(
      `${label} (30: incomplete self-supply — missing ${missing.length}/${expectedKeys.length}: [${missing.slice(0, 8).join(",")}${missing.length > 8 ? ",..." : ""}])`,
    );
  }
}

function loadExpectedContracts(srcDir) {
  const stylePackPath = path.join(srcDir, "designsystem/core/stylePack.ts");
  const spArrays = findMultipleConstArraysInFile(stylePackPath, [
    "STYLE_PACK_CONTROL_KEYS",
    "REQUIRED_STYLE_PACK_COMMON_PIN_KEYS",
    "REQUIRED_STYLE_PACK_MODE_PIN_KEYS",
  ]);
  const expectedControls = spArrays.get("STYLE_PACK_CONTROL_KEYS") ?? [];
  const expectedCommonPins = spArrays.get("REQUIRED_STYLE_PACK_COMMON_PIN_KEYS") ?? [];
  const expectedModePins = spArrays.get("REQUIRED_STYLE_PACK_MODE_PIN_KEYS") ?? [];
  const expectedComposites =
    findConstArrayStringsInFile(
      path.join(srcDir, "designsystem/core/stylePackComposites.ts"),
      "STYLE_PACK_COMPOSITE_KEYS",
    ) ?? [];
  const appIconKeysPath = path.join(srcDir, "designsystem/icons/appIconKeys.ts");
  const appIconsPath = path.join(srcDir, "designsystem/icons/AppIcons.tsx");
  const expectedIcons =
    findConstArrayStringsInFile(appIconKeysPath, "APP_ICON_KEYS") ??
    findConstArrayStringsInFile(appIconsPath, "APP_ICON_KEYS") ??
    [];
  const expectedCssPins = [...new Set([...expectedCommonPins, ...expectedModePins])];
  return {
    expectedControls,
    expectedComposites,
    expectedIcons,
    expectedCommonPins,
    expectedModePins,
    expectedCssPins,
  };
}

function auditSinglePackSpec(srcDir, spec, contracts) {
  const leaks = [];
  const entryFull = path.join(srcDir, spec.entryRel);

  if (!fs.existsSync(entryFull)) {
    leaks.push(`${spec.entryRel} (30: missing ${spec.id} pack entry fail-closed)`);
    return leaks;
  }

  // 1. Scan all non-test `.ts`/`.tsx` files belonging to this pack for forbidden fallback refs/imports
  const scanned = new Set();
  const scanFile = (full) => {
    const key = path.resolve(full);
    if (scanned.has(key) || !fs.existsSync(full)) return;
    scanned.add(key);
    const rel = normalizeRelPath(path.relative(srcDir, full));
    leaks.push(...scanPackFileForFallbackLeaks(spec.id, rel, fs.readFileSync(full, "utf8")));
  };
  const walkDir = (dir) => {
    if (!fs.existsSync(dir)) return;
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const full = path.join(dir, entry.name);
      if (entry.isDirectory()) {
        if (entry.name === "__tests__") continue;
        walkDir(full);
      } else if (/\.(?:ts|tsx)$/.test(entry.name) && !entry.name.includes(".test.")) {
        scanFile(full);
      }
    }
  };
  for (const dirRel of spec.scanDirs) walkDir(path.join(srcDir, dirRel));
  for (const fileRel of spec.extraScanFiles) scanFile(path.join(srcDir, fileRel));

  // 2. Verify `<packVar>` explicitly binds all 5 required renderer sockets + 3 CSS pin tables
  const packEntries = findConstObjectEntriesInFile(entryFull, spec.packVar);
  if (!packEntries) {
    leaks.push(`${spec.packVar}(5 sockets) (30: cannot parse ${spec.packVar} object literal fail-closed)`);
  } else {
    for (const [prop, expectedIdent] of spec.bindings) {
      const init = packEntries.get(prop);
      const unwrapped = init ? unwrapExpr(init) : null;
      if (!unwrapped || !ts.isIdentifier(unwrapped) || unwrapped.text !== expectedIdent) {
        leaks.push(
          `${spec.packVar}(5 sockets) (30: ${spec.packVar}.${prop} must bind directly to ${expectedIdent}, zero fallback/undefined/{})`,
        );
      }
    }
    for (const [prop, expectedIdent] of spec.pinBindings) {
      const init = packEntries.get(prop);
      const unwrapped = init ? unwrapExpr(init) : null;
      if (!unwrapped || !ts.isIdentifier(unwrapped) || unwrapped.text !== expectedIdent) {
        leaks.push(
          `${spec.packVar}(3 pin tables) (30: ${spec.packVar}.${prop} must bind directly to ${expectedIdent}, zero fallback/undefined/{})`,
        );
      }
    }
  }

  // 3. Verify 148 / 148 TSX slots + 121 / 121 light & dark CSS pins completeness
  const [, controlsIdent] = spec.bindings[0];
  const [, compositesIdent] = spec.bindings[1];
  const [, chromeIdent] = spec.bindings[2];
  const [, chatStageIdent] = spec.bindings[3];
  const [, iconPackIdent] = spec.bindings[4];

  if (contracts.expectedControls.length !== 19) {
    leaks.push(
      `designsystem/core/stylePack.ts (30: expected 19 STYLE_PACK_CONTROL_KEYS, got ${contracts.expectedControls.length})`,
    );
  } else {
    const ctrlEntries = findConstObjectEntriesInFile(path.join(srcDir, spec.controlsFile), controlsIdent);
    verifyKeySet(`${controlsIdent}(19)`, contracts.expectedControls, ctrlEntries ? [...ctrlEntries.keys()] : null, leaks);
  }

  if (contracts.expectedComposites.length !== 15) {
    leaks.push(
      `designsystem/core/stylePackComposites.ts (30: expected 15 STYLE_PACK_COMPOSITE_KEYS, got ${contracts.expectedComposites.length})`,
    );
  } else {
    const compEntries = findConstObjectEntriesInFile(path.join(srcDir, spec.compositesFile), compositesIdent);
    verifyKeySet(
      `${compositesIdent}(15)`,
      contracts.expectedComposites,
      compEntries ? [...compEntries.keys()] : null,
      leaks,
    );
  }

  const chromeEntries = findConstObjectEntriesInFile(path.join(srcDir, spec.chromeFile), chromeIdent);
  verifyKeySet(`${chromeIdent}(4)`, REQUIRED_CHROME_KEYS, chromeEntries ? [...chromeEntries.keys()] : null, leaks);

  const stageEntries = findConstObjectEntriesInFile(path.join(srcDir, spec.chatStageFile), chatStageIdent);
  verifyKeySet(
    `${chatStageIdent}(4)`,
    REQUIRED_CHAT_STAGE_KEYS,
    stageEntries ? [...stageEntries.keys()] : null,
    leaks,
  );

  if (contracts.expectedIcons.length !== 106) {
    leaks.push(
      `designsystem/icons/appIconKeys.ts (30: expected 106 APP_ICON_KEYS, got ${contracts.expectedIcons.length})`,
    );
  } else {
    verifyKeySet(
      `${iconPackIdent}(106)`,
      contracts.expectedIcons,
      collectWiredIconSpecKeys(path.join(srcDir, spec.iconsDir), spec.iconSpecsVar, iconPackIdent),
      leaks,
    );
  }

  if (
    contracts.expectedCommonPins.length !== 94 ||
    contracts.expectedModePins.length !== 27 ||
    contracts.expectedCssPins.length !== 121
  ) {
    leaks.push(
      `designsystem/core/stylePack.ts (30: expected 94+27=121 REQUIRED_STYLE_PACK_CSS_PIN_KEYS, got ${contracts.expectedCommonPins.length}+${contracts.expectedModePins.length}=${contracts.expectedCssPins.length})`,
    );
  } else {
    const pinsPath = path.join(srcDir, spec.pinsFile);
    const [, controlPinsIdent] = spec.pinBindings[0];
    const [, lightPinsIdent] = spec.pinBindings[1];
    const [, darkPinsIdent] = spec.pinBindings[2];
    const pinTables = findMultipleConstObjectEntriesInFile(pinsPath, [
      controlPinsIdent,
      lightPinsIdent,
      darkPinsIdent,
    ]);
    const controlPinEntries = pinTables.get(controlPinsIdent) ?? null;
    const lightPinEntries = pinTables.get(lightPinsIdent) ?? null;
    const darkPinEntries = pinTables.get(darkPinsIdent) ?? null;

    if (!controlPinEntries || !lightPinEntries) {
      leaks.push(`${spec.id} light CSS pins(121) (30: missing or unparseable ${controlPinsIdent}/${lightPinsIdent} in ${spec.pinsFile})`);
    } else {
      const lightUnion = [...new Set([...controlPinEntries.keys(), ...lightPinEntries.keys()])];
      verifyKeySet(`${spec.id} light CSS pins(121)`, contracts.expectedCssPins, lightUnion, leaks);
    }

    if (!controlPinEntries || !darkPinEntries) {
      leaks.push(`${spec.id} dark CSS pins(121) (30: missing or unparseable ${controlPinsIdent}/${darkPinsIdent} in ${spec.pinsFile})`);
    } else {
      const darkUnion = [...new Set([...controlPinEntries.keys(), ...darkPinEntries.keys()])];
      verifyKeySet(`${spec.id} dark CSS pins(121)`, contracts.expectedCssPins, darkUnion, leaks);
    }
  }

  return leaks;
}

/**
 * Gate #30 (Wave 4 兼容出口): 单独核验 `mio_m3e` 148 / 148 零默认回落锁。
 */
export function findM3eSelfSupplyLeaks(srcDir) {
  const contracts = loadExpectedContracts(srcDir);
  return auditSinglePackSpec(srcDir, DESKTOP_ALL_PACK_SPECS[0], contracts);
}

/**
 * Gate #30 (Wave 5 G-W5-2): 全仓 6 套 Desktop StylePack `888 / 888` 零默认回落锁：
 * 1) 全部 6 包（`m3e`/`fluid`/`neumorphism`/`liquid_glass`/`dev_brutalist`/`dev_eink`）严禁静/动态导入或引用
 *    `Default[A-Z]*`、`WindowControlsCluster`、`core/defaults`、`DEFAULT_APP_ICONS`、`lucide-react`；
 * 2) AST 核验每包精确绑定全部 5 槽（禁 `undefined`/`null`/`{}`），且覆盖 19 controls + 15 composites +
 *    4 chrome + 4 chatStage + 106 非空 iconPack = 148 × 6 = 888 满额。
 */
export function findAllPacksSelfSupplyLeaks(srcDir) {
  const contracts = loadExpectedContracts(srcDir);
  const leaks = [];
  for (const spec of DESKTOP_ALL_PACK_SPECS) {
    leaks.push(...auditSinglePackSpec(srcDir, spec, contracts));
  }
  // Scan ALL top-level non-test `.ts`/`.tsx` files directly under `designsystem/packs/dev/`
  // (covers `packs/dev/index.ts` and blocks any newly added sibling fallback file)
  const devRoot = path.join(srcDir, "designsystem/packs/dev");
  const coveredDevFiles = new Set(
    DESKTOP_ALL_PACK_SPECS.flatMap((s) => s.extraScanFiles).map((r) => normalizeRelPath(r)),
  );
  if (fs.existsSync(devRoot)) {
    for (const entry of fs.readdirSync(devRoot, { withFileTypes: true })) {
      if (!entry.isFile() || !/\.(?:ts|tsx)$/.test(entry.name) || entry.name.includes(".test.")) {
        continue;
      }
      const full = path.join(devRoot, entry.name);
      const rel = normalizeRelPath(path.relative(srcDir, full));
      if (coveredDevFiles.has(rel)) continue;
      leaks.push(...scanPackFileForFallbackLeaks("dev", rel, fs.readFileSync(full, "utf8")));
    }
  }
  return leaks;
}
