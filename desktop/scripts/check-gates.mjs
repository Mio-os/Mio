import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import {
  KIT_PURE_ROOT_SELECTOR_RE,
  findDesktopStyleSocketLeaks,
  findForbiddenLegacyFilesOnDisk,
  isForbiddenLegacyPath,
  isPackOrKitCss,
  isStylePinTableCss,
  stripComments,
  stripCssBlockComments,
} from "./stylePackGates.mjs";
import { findDevPackIsolationLeaks } from "./devPackIsolationGate.mjs";
import { isStylePurityExcludedPath, scanStylePurityForFile } from "./stylePurityScanner.mjs";

export {
  KIT_PURE_ROOT_SELECTOR_RE,
  findDesktopStyleSocketLeaks,
  findDevPackIsolationLeaks,
  findForbiddenLegacyFilesOnDisk,
  isForbiddenLegacyPath,
  isPackOrKitCss,
  isStylePinTableCss,
  isStylePurityExcludedPath,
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
  /\b(?:text-white|bg-white)\b|\b(?:bg|border)-black\/|(?:#[0-9a-fA-F]{6}\b)/i;
const DS_SUBPATH_RE = /from\s+["']@\/designsystem\/[^"']+["']/;
const SHARED_SUBPATH_RE = /from\s+["']@\/shared\/[^"']+["']/;
const LEGACY_CLS_RE =
  /\b(?:PRIMARY_BTN_CLS|GHOST_BTN_CLS|DANGER_BTN_CLS|DANGER_SOLID_BTN_CLS|FIELD_CLS)\b/;
const RAW_NATIVE_SELECT_RE = /<select(?:\s|>)/;
export const BARE_VAR_FONT_SIZE_RE =
  /\btext-\[var\(--mio-(?:text-(?:2xs|xs|sm|base|md|lg|xl|2xl)|chat-font-size)\)\]/;
const RAW_SLOT_CLASS_RE =
  /(?<!var\(--)\bmio-slot-(?:panel|card|float|inset|assistant-bubble|user-bubble|pill|thinking|code-block)\b/;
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
  "workenv",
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

/** 运行全量 27 条 Desktop 架构门禁（支持注入临时目录与基线路径供真入口端到端自测）。 */
export function runDesktopGates({
  srcDir = srcRoot,
  baselineFilePath = stylePackBaselinePath,
} = {}) {
  const results = createEmptyGateResults();

  // Fail-Closed：磁盘上严禁残留退役目录/文件与旧 Ratchet 基线文件
  results.styleSocketLeaks.push(...findForbiddenLegacyFilesOnDisk(srcDir));
  results.stylePurityLeaks.push(...checkNoLegacyStylePackBaseline(baselineFilePath));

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
        // 15. CSS 单文件 ≤ 600 行硬门
        if (cssLines.length > 600) {
          results.cssOver600.push(`${rel} (${cssLines.length})`);
        }
        // 19. 列表/卡片 CSS 禁止静态常驻 will-change 导致冷启动合成层爆炸
        if (
          rel !== "designsystem/theme/controls.css" &&
          rel !== "designsystem/theme/lockscreen.css" &&
          /\bwill-change\s*:/.test(stripCssBlockComments(cssRaw))
        ) {
          results.scrollJankLeaks.push(`${rel} (static will-change)`);
        }
        // 22a. 禁止在 controls.css 为全局选项选中态套回 --mio-accent-soft 外层背景框
        if (
          rel === "designsystem/theme/controls.css" &&
          SELECTED_CSS_ACCENT_BG_RE.test(stripCssBlockComments(cssRaw))
        ) {
          results.selectionMenuLeaks.push(`${rel} (selected option accent-soft background)`);
        }
        // 23b. 禁止 CSS 规则属性裸写非零尺寸像素（tokens.css / packs/**/*.css 仅豁免 --mio-* 变量声明表，组件 CSS 仅豁免 --mio-* / --_*）
        if (rel !== "designsystem/theme/index.css") {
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
        checkSettingsRouteTreeDepth(rel, text, results);
      }
      // 12. 外部模块一律从 `@/designsystem` 总出口导入（禁止穿透子路径）
      if (!rel.startsWith("designsystem/") && DS_SUBPATH_RE.test(code)) {
        results.dsBarrelLeaks.push(rel);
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
      results.styleSocketLeaks.push(...findDesktopStyleSocketLeaks(rel, text));
      // 25. 全仓动态与图标图像统一走 `<ImageWithFallback>`
      if (
        entry.name.endsWith(".tsx") &&
        rel !== "designsystem/components/ImageWithFallback.tsx" &&
        /<img\b/.test(code)
      ) {
        results.rawImgLeaks.push(rel);
      }
      // 26. 全仓生产源码视觉纯度严格 0 容忍（零基线豁免）
      results.stylePurityLeaks.push(...scanStylePurityForFile(rel, text));
      // 27. Dev 试金石风格包隔离守门
      results.devPackIsolationLeaks.push(...findDevPackIsolationLeaks(rel, text));
    }
  }

  walk(srcDir);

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
  console.log("ALL 27 DESKTOP ARCHITECTURE GATES PASSED");
}
