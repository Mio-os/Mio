import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import ts from "typescript";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const srcRoot = path.resolve(__dirname, "..", "src");

const AD_HOC_CARD_RE =
  /rounded-\[(?:16|18|20|22|24)px\][^\n"']*bg-\[var\(--mio-surface\)\]|bg-\[var\(--mio-surface\)\]\/92/;
const DS_FORBIDDEN_RE =
  /from\s+["']@\/(?:shell|store|features|api|shared)(?:\/|["'])|from\s+["']@tauri-apps\/|import\(\s*["']@tauri-apps\//;
const SHARED_FORBIDDEN_RE = /from\s+["']@\/(?:shell|features)(?:\/|["'])/;
const FEATURE_IMPORT_RE = /from\s+["']@\/features\/([^/"']+)/g;
const HARDCODED_COLOR_RE =
  /\b(?:text-white|bg-white)\b|\b(?:bg|border)-black\/|(?:#[0-9a-fA-F]{6}\b)/i;
const DS_SUBPATH_RE = /from\s+["']@\/designsystem\/[^"']+["']/;
const SHARED_SUBPATH_RE = /from\s+["']@\/shared\/[^"']+["']/;
const LEGACY_CLS_RE =
  /\b(?:PRIMARY_BTN_CLS|GHOST_BTN_CLS|DANGER_BTN_CLS|DANGER_SOLID_BTN_CLS|FIELD_CLS)\b/;
const RAW_SLOT_CLASS_RE = /(?<!var\(--)\bmio-slot-(?:panel|card|float|inset|assistant-bubble|user-bubble|pill|thinking|code-block)\b/;
const WHOLE_STORE_RE = /\buse[A-Z][A-Za-z]+Store\s*\(\s*\)/;
const HARDCODED_ASSET_PATH_RE = /["'`]\/(?:icons|pet_packs)\//;
const SILENT_CATCH_RE = /\bcatch\s*(?:\([^)]*\))?\s*\{\s*\}/;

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
  "workenv",
  "data",
  "debug",
]);
// 唯一白名单：媒体管理只读大图灯箱
const SETTINGS_MODAL_WHITELIST = new Set(["features/data/MediaSection.tsx"]);

const results = {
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
  tsAstNestingLeaks: [],
  tsAstComplexityLeaks: [],
  handDuplicatedMioModelDtoLeaks: [],
};

const MAX_TS_CONTROL_NESTING = 6;
const MAX_TS_CYCLOMATIC_COMPLEXITY = 75;

/**
 * 19 & 20. 使用真实 TypeScript 编译器 AST 扫描生产函数控制流嵌套深度（<= 6）与圈复杂度（<= 75）。
 *          导出供单元测试做正反例校验；自动排除 `api/generated/`。
 */
export function auditTsAstComplexityAndNesting(rel, text) {
  const nestingLeaks = [];
  const complexityLeaks = [];
  if (rel.startsWith("api/generated/")) return { nestingLeaks, complexityLeaks };
  const kind = rel.endsWith(".tsx") ? ts.ScriptKind.TSX : ts.ScriptKind.TS;
  const sf = ts.createSourceFile(rel, text, ts.ScriptTarget.Latest, true, kind);
  const lines = text.split(/\r?\n/);

  function isControlNode(node) {
    return (
      ts.isIfStatement(node) ||
      ts.isSwitchStatement(node) ||
      ts.isForStatement(node) ||
      ts.isForInStatement(node) ||
      ts.isForOfStatement(node) ||
      ts.isWhileStatement(node) ||
      ts.isDoStatement(node) ||
      ts.isTryStatement(node)
    );
  }

  function isElseIf(node) {
    return ts.isIfStatement(node) && node.parent && ts.isIfStatement(node.parent) && node.parent.elseStatement === node;
  }

  function hasExemption(line0) {
    for (let i = Math.max(0, line0 - 1); i <= Math.min(lines.length - 1, line0); i++) {
      const low = lines[i].toLowerCase();
      if (low.includes("ast-ok:") || low.includes("nesting-ok:") || low.includes("complexity-ok:")) return true;
    }
    return false;
  }

  function isFnNode(node) {
    return (
      ts.isFunctionDeclaration(node) ||
      ts.isMethodDeclaration(node) ||
      ts.isArrowFunction(node) ||
      ts.isFunctionExpression(node)
    );
  }

  function measureNesting(node, depth) {
    let nextDepth = depth;
    let best = { depth, pos: node.getStart(sf) };
    if (isControlNode(node) && !isElseIf(node)) {
      nextDepth = depth + 1;
      best = { depth: nextDepth, pos: node.getStart(sf) };
    }
    ts.forEachChild(node, (child) => {
      const sub = measureNesting(child, nextDepth);
      if (sub.depth > best.depth) best = sub;
    });
    return best;
  }

  /** Per-function cyclomatic complexity: stop at nested function boundaries (measured independently). */
  function measureOwnBranches(node, isRoot) {
    if (!isRoot && isFnNode(node)) return 0;
    let branches = 0;
    if (
      ts.isIfStatement(node) ||
      ts.isForStatement(node) ||
      ts.isForInStatement(node) ||
      ts.isForOfStatement(node) ||
      ts.isWhileStatement(node) ||
      ts.isDoStatement(node) ||
      ts.isCaseClause(node) ||
      ts.isCatchClause(node) ||
      ts.isConditionalExpression(node)
    ) {
      branches += 1;
    } else if (
      ts.isBinaryExpression(node) &&
      (node.operatorToken.kind === ts.SyntaxKind.AmpersandAmpersandToken ||
        node.operatorToken.kind === ts.SyntaxKind.BarBarToken)
    ) {
      branches += 1;
    }
    ts.forEachChild(node, (child) => {
      branches += measureOwnBranches(child, false);
    });
    return branches;
  }

  function visitAll(node, insideFn) {
    if (isFnNode(node)) {
      const fnLine = sf.getLineAndCharacterOfPosition(node.getStart(sf)).line;
      if (!insideFn) {
        const peak = measureNesting(node, 0);
        const peakLine = sf.getLineAndCharacterOfPosition(peak.pos).line;
        if (peak.depth > MAX_TS_CONTROL_NESTING && !hasExemption(fnLine) && !hasExemption(peakLine)) {
          nestingLeaks.push(`${rel}:${peakLine + 1}(depth=${peak.depth})`);
        }
      }
      const cyclomatic = 1 + measureOwnBranches(node, true);
      if (cyclomatic > MAX_TS_CYCLOMATIC_COMPLEXITY && !hasExemption(fnLine)) {
        complexityLeaks.push(`${rel}:${fnLine + 1}(cc=${cyclomatic})`);
      }
      ts.forEachChild(node, (child) => visitAll(child, true));
      return;
    }
    ts.forEachChild(node, (child) => visitAll(child, insideFn));
  }

  visitAll(sf, false);
  return { nestingLeaks, complexityLeaks };
}

function checkTsAstControlNesting(rel, text) {
  const { nestingLeaks, complexityLeaks } = auditTsAstComplexityAndNesting(rel, text);
  results.tsAstNestingLeaks.push(...nestingLeaks);
  results.tsAstComplexityLeaks.push(...complexityLeaks);
}

/**
 * 机械检查 `SETTINGS_ROUTE_TREE` 嵌套深度（1 级分组 -> 2 级业务页，严禁出现 3 级 `children:`）。
 */
function checkSettingsRouteTreeDepth(rel, text) {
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

/** 剥离注释避免注释里的示例文本触发源码门禁误报。 */
function stripComments(source) {
  return source.replace(/\/\*[\s\S]*?\*\/|(?<![:\\])\/\/.*$/gm, "");
}

function walk(dir) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      walk(full);
      continue;
    }
    const rel = path.relative(srcRoot, full).replace(/\\/g, "/");
    if (rel.startsWith("api/generated/")) continue;

    if (entry.name.endsWith(".css")) {
      const cssLines = fs.readFileSync(full, "utf8").split(/\r?\n/);
      // 15. CSS 单文件 ≤ 600 行硬门
      if (cssLines.length > 600) {
        results.cssOver600.push(`${rel} (${cssLines.length})`);
      }
      continue;
    }
    if (!/\.(?:ts|tsx)$/.test(entry.name)) continue;

    const text = fs.readFileSync(full, "utf8");
    const code = stripComments(text);
    const lines = text.split(/\r?\n/);

    // 1. 生产 TS/TSX 单文件 ≤ 600 行硬门
    if (lines.length > 600) {
      results.over600.push(`${rel} (${lines.length})`);
    }
    // 2. api/ 外禁止裸 fetch(
    if (!rel.startsWith("api/") && /\bfetch\s*\(/.test(code)) {
      results.fetchLeaks.push(rel);
    }
    // 3. designsystem/icons/ 外禁止直引 lucide-react
    if (!rel.startsWith("designsystem/icons/") && text.includes("lucide-react")) {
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
    // 9. 禁止散落硬编码黑白与十六进制色值（统一归口 designsystem/theme/）
    if (
      !rel.startsWith("designsystem/theme/") &&
      !rel.endsWith("builtInMioPack.ts") &&
      !rel.endsWith("builtInSpritePack.ts") &&
      HARDCODED_COLOR_RE.test(code)
    ) {
      results.hardcodedColorLeaks.push(rel);
    }
    // 10. 设置导航树严格最多 2 级（1 级分组 + 2 级业务页，禁止 3 级 children）
    if (rel === "shell/routeRegistry.ts") {
      checkSettingsRouteTreeDepth(rel, text);
    }
    // 12. 外部模块一律从 `@/designsystem` 总出口导入（禁止穿透子路径）
    if (!rel.startsWith("designsystem/") && DS_SUBPATH_RE.test(code)) {
      results.dsBarrelLeaks.push(rel);
    }
    // 13. 外部模块一律从 `@/shared` 总出口导入（禁止穿透子路径）
    if (!rel.startsWith("shared/") && SHARED_SUBPATH_RE.test(code)) {
      results.sharedBarrelLeaks.push(rel);
    }
    // 14. 外部模块禁止绕过标准派发组件手写旧 *_CLS 常量或裸 mio-slot-* 类名
    if (!rel.startsWith("designsystem/") && (LEGACY_CLS_RE.test(code) || RAW_SLOT_CLASS_RE.test(code))) {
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
    // 18. api/ 与 store/ 禁止无原因注释且无处理的裸空 catch {} 静默吞错
    if ((rel.startsWith("api/") || rel.startsWith("store/")) && SILENT_CATCH_RE.test(text)) {
      results.silentCatchLeaks.push(rel);
    }

    // 19. TypeScript 编译器 AST 控制流嵌套深度硬门（<= 6 层）
    checkTsAstControlNesting(rel, text);
    // 21. 禁止在 api/ 下手工重复抄写 Rust mio-model 单源 DTO（含同名、结构重叠与 Omit 逃生门校验）
    if (rel.startsWith("api/") && !rel.startsWith("api/generated/") && rel.endsWith(".ts")) {
      for (const leak of auditHandDuplicatedMioModelDtos(rel, text)) {
        results.handDuplicatedMioModelDtoLeaks.push(leak);
      }
    }
  }
}

const ADAPTER_OMIT_ALLOWLIST = new Set(["InstalledPlugin", "StagedPlugin"]);
let cachedGenIndex = null;

function loadGeneratedMioModelIndex(genFilePath = path.join(srcRoot, "api", "generated", "mioModel.generated.ts")) {
  if (cachedGenIndex && genFilePath === path.join(srcRoot, "api", "generated", "mioModel.generated.ts")) {
    return cachedGenIndex;
  }
  const names = new Set();
  const interfaces = new Map();
  if (!fs.existsSync(genFilePath)) return { names, interfaces };
  const txt = fs.readFileSync(genFilePath, "utf8");
  const sf = ts.createSourceFile(genFilePath, txt, ts.ScriptTarget.Latest, true, ts.ScriptKind.TS);
  for (const st of sf.statements) {
    const exported = Boolean(st.modifiers?.some((m) => m.kind === ts.SyntaxKind.ExportKeyword));
    if (!exported) continue;
    if (ts.isInterfaceDeclaration(st)) {
      const name = st.name.text;
      names.add(name);
      const fields = new Map();
      let hasIndexSig = false;
      for (const m of st.members) {
        if (ts.isIndexSignatureDeclaration(m)) hasIndexSig = true;
        if (ts.isPropertySignature(m) && m.name) {
          const k = m.name.getText(sf).replace(/^["']|["']$/g, "");
          fields.set(k, m.type ? m.type.getText(sf).replace(/\s+/g, " ") : "unknown");
        }
      }
      interfaces.set(name, { fields, hasIndexSig });
    } else if (ts.isTypeAliasDeclaration(st) && st.name.text !== "JsonValue") {
      names.add(st.name.text);
    }
  }
  const idx = { names, interfaces };
  if (genFilePath === path.join(srcRoot, "api", "generated", "mioModel.generated.ts")) {
    cachedGenIndex = idx;
  }
  return idx;
}

function collectOmitKeys(typeNode) {
  const keys = [];
  if (ts.isLiteralTypeNode(typeNode) && ts.isStringLiteral(typeNode.literal)) {
    keys.push(typeNode.literal.text);
  } else if (ts.isUnionTypeNode(typeNode)) {
    for (const t of typeNode.types) keys.push(...collectOmitKeys(t));
  }
  return keys;
}

function findGeneratedCollision(name, genNames) {
  if (genNames.has(name)) return name;
  if (genNames.has(`${name}Dto`)) return `${name}Dto`;
  if (name.startsWith("Raw") && genNames.has(name.slice(3))) return name.slice(3);
  return null;
}

function checkOverlapMembers(declLabel, members, sf, genIfaces, leaks) {
  const ownKeys = new Set();
  for (const m of members) {
    if (ts.isPropertySignature(m) && m.name) {
      ownKeys.add(m.name.getText(sf).replace(/^["']|["']$/g, ""));
    }
  }
  if (ownKeys.size < 3) return;
  for (const [gname, gmeta] of genIfaces) {
    if (gname.endsWith("Input") || gmeta.fields.size < 3) continue;
    let inter = 0;
    for (const k of ownKeys) if (gmeta.fields.has(k)) inter++;
    if (inter === 0) continue;
    const union = new Set([...ownKeys, ...gmeta.fields.keys()]).size;
    if (inter / union >= 0.6) {
      leaks.push(`${declLabel}(structurally overlaps generated ${gname} ${inter}/${union})`);
      return;
    }
  }
}

/**
 * 21. TS 编译器 AST 反重复守门：禁止在 `desktop/src/api/` 手抄任何已在 `mioModel.generated.ts`
 *     自动生成的 Rust `mio-model` 线协议 DTO（封堵同名、改名 interface/type 字段重叠 ≥ 0.6、
 *     任意 import 别名/本地别名、interface extends 与滥用 `Omit` 逃生门）。
 */
export function auditHandDuplicatedMioModelDtos(rel, text, genIndex = loadGeneratedMioModelIndex()) {
  const leaks = [];
  if (rel.startsWith("api/generated/")) return leaks;
  const { names: genNames, interfaces: genIfaces } = genIndex;
  const sf = ts.createSourceFile(rel, text, ts.ScriptTarget.Latest, true, ts.ScriptKind.TS);

  const nsAliases = new Set();
  const namedImports = new Map();
  for (const st of sf.statements) {
    if (!ts.isImportDeclaration(st) || !ts.isStringLiteral(st.moduleSpecifier)) continue;
    const spec = st.moduleSpecifier.text;
    if (!/(?:^|\/)mioModel\.generated(?:\.ts)?$/.test(spec)) continue;
    const bindings = st.importClause?.namedBindings;
    if (!bindings) continue;
    if (ts.isNamespaceImport(bindings)) {
      nsAliases.add(bindings.name.text);
    } else if (ts.isNamedImports(bindings)) {
      for (const el of bindings.elements) {
        namedImports.set(el.name.text, (el.propertyName ?? el.name).text);
      }
    }
  }

  const localAliasToGen = new Map();
  function resolveGeneratedTarget(typeNode) {
    if (!typeNode) return null;
    if (ts.isParenthesizedTypeNode(typeNode)) return resolveGeneratedTarget(typeNode.type);
    if (!ts.isTypeReferenceNode(typeNode)) return null;
    const tn = typeNode.typeName;
    if (ts.isQualifiedName(tn) && ts.isIdentifier(tn.left) && nsAliases.has(tn.left.text)) {
      return genNames.has(tn.right.text) ? tn.right.text : null;
    }
    if (ts.isIdentifier(tn)) {
      const candidate = namedImports.get(tn.text) ?? localAliasToGen.get(tn.text);
      return candidate && genNames.has(candidate) ? candidate : null;
    }
    return null;
  }

  for (let pass = 0; pass < 4; pass++) {
    let changed = false;
    for (const st of sf.statements) {
      if (!ts.isTypeAliasDeclaration(st) || localAliasToGen.has(st.name.text)) continue;
      const target = resolveGeneratedTarget(st.type);
      if (target) {
        localAliasToGen.set(st.name.text, target);
        changed = true;
      }
    }
    if (!changed) break;
  }

  function isDerivedFromGenerated(node) {
    if (!node) return false;
    if (ts.isParenthesizedTypeNode(node)) return isDerivedFromGenerated(node.type);
    if (resolveGeneratedTarget(node)) return true;
    if (ts.isTypeReferenceNode(node) && ts.isIdentifier(node.typeName)) {
      const util = node.typeName.text;
      if (["Omit", "Pick", "Partial", "Readonly", "Required"].includes(util) && node.typeArguments?.length) {
        return isDerivedFromGenerated(node.typeArguments[0]);
      }
    }
    if (ts.isIntersectionTypeNode(node)) {
      return node.types.some((arm) => isDerivedFromGenerated(arm));
    }
    return false;
  }

  function auditOmitSubtree(declName, rootNode) {
    function checkOmitArgs(typeArgs) {
      const targetName = resolveGeneratedTarget(typeArgs[0]);
      if (!targetName) return;
      const gmeta = genIfaces.get(targetName);
      if (gmeta?.hasIndexSig) {
        leaks.push(`${rel}:${declName}(Omit on flattened Generated.${targetName} erases named keys)`);
      } else if (!ADAPTER_OMIT_ALLOWLIST.has(declName) && gmeta) {
        const keys = collectOmitKeys(typeArgs[1]);
        if (keys.length === 0) {
          leaks.push(`${rel}:${declName}(Omit on Generated.${targetName} must use literal keys)`);
        }
        for (const k of keys) {
          const gType = gmeta.fields.get(k);
          if (!gType || !/\b(?:JsonValue|ChatMessage)\b/.test(gType)) {
            leaks.push(`${rel}:${declName}(Omit key "${k}" on Generated.${targetName} is not a JsonValue field)`);
          }
        }
      }
    }
    function walk(node) {
      if (ts.isTypeReferenceNode(node) && ts.isIdentifier(node.typeName) && node.typeName.text === "Omit" && node.typeArguments?.length === 2) {
        checkOmitArgs(node.typeArguments);
      } else if (ts.isExpressionWithTypeArguments(node) && node.expression.getText(sf) === "Omit" && node.typeArguments?.length === 2) {
        checkOmitArgs(node.typeArguments);
      }
      ts.forEachChild(node, walk);
    }
    walk(rootNode);
  }

  for (const st of sf.statements) {
    if (ts.isInterfaceDeclaration(st) || ts.isEnumDeclaration(st)) {
      const name = st.name.text;
      if (ts.isInterfaceDeclaration(st) && st.heritageClauses) {
        for (const hc of st.heritageClauses) auditOmitSubtree(name, hc);
      }
      const hit = findGeneratedCollision(name, genNames);
      if (hit) {
        leaks.push(`${rel}:${name}(duplicates generated ${hit})`);
        continue;
      }
      if (ts.isInterfaceDeclaration(st)) {
        checkOverlapMembers(`${rel}:${name}`, st.members, sf, genIfaces, leaks);
      }
    } else if (ts.isTypeAliasDeclaration(st)) {
      const name = st.name.text;
      const derived = isDerivedFromGenerated(st.type);
      const hit = findGeneratedCollision(name, genNames);
      if (hit && !derived) {
        leaks.push(`${rel}:${name}(hand-written type collides with generated ${hit})`);
        continue;
      }
      auditOmitSubtree(name, st.type);
      if (!derived) {
        const arms = ts.isIntersectionTypeNode(st.type) ? st.type.types : [st.type];
        for (const arm of arms) {
          const inner = ts.isParenthesizedTypeNode(arm) ? arm.type : arm;
          if (ts.isTypeLiteralNode(inner)) {
            checkOverlapMembers(`${rel}:${name}`, inner.members, sf, genIfaces, leaks);
          }
        }
      }
    }
  }
  return leaks;
}

const isMain = process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url);
if (isMain) {
  walk(srcRoot);

  let failed = false;
  for (const [name, list] of Object.entries(results)) {
    console.log(`${name}=${list.length}${list.length ? ` [${list.join(", ")}]` : ""}`);
    if (list.length > 0) failed = true;
  }

  if (failed) {
    console.error("DESKTOP ARCHITECTURE GATES FAILED");
    process.exit(1);
  }
  console.log("ALL 21 DESKTOP ARCHITECTURE GATES PASSED");
}
