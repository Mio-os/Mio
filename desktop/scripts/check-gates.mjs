import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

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
const RAW_NATIVE_SELECT_RE = /<select(?:\s|>)/;
export const BARE_VAR_FONT_SIZE_RE =
  /\btext-\[var\(--mio-(?:text-(?:2xs|xs|sm|base|md|lg|xl|2xl)|chat-font-size)\)\]/;
const RAW_SLOT_CLASS_RE = /(?<!var\(--)\bmio-slot-(?:panel|card|float|inset|assistant-bubble|user-bubble|pill|thinking|code-block)\b/;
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
// 23b. 禁止在非 Token/非风格套件 CSS 规则属性中直接裸写非零尺寸 px/rem（仅允许写在 `--mio-*:` 全局槽位或 `--_*:` 组件私有变量声明内，且禁止 var() 回退值夹带像素）
const CSS_LAYOUT_SIZE_PROP_NAME_RE =
  /^(?:width|min-width|max-width|inline-size|min-inline-size|max-inline-size|height|min-height|max-height|block-size|min-block-size|max-block-size|padding(?:-(?:top|right|bottom|left|inline|block|inline-start|inline-end|block-start|block-end))?|margin(?:-(?:top|right|bottom|left|inline|block|inline-start|inline-end|block-start|block-end))?|(?:row-|column-)?gap|font-size|border(?:-(?:top|bottom)-(?:left|right))?-radius|border(?:-(?:top|right|bottom|left))?(?:-width)?|outline(?:-width|-offset)?|top|right|bottom|left|inset(?:-(?:inline|block)(?:-(?:start|end))?)?)$/i;
const CSS_NONZERO_LENGTH_RE =
  /(?<![\w.])(?!0+(?:\.0+)?(?:px|rem)\b)(?:\d+(?:\.\d+)?|\.(?!0+(?:px|rem)\b)\d+)(?:px|rem)\b/i;

// 24. CPU 风格插槽守门：
//     - designsystem/theme/ 之外严禁硬编码具体风格 ID、基底材质判断或专有光学类名/变量（一律走 suspendsWallpaper / shellVariant / <Surface> / 通用 --mio-* 引脚）；
//     - kits/*.css 严禁包含任何非 `:root` / `:root[data-style-kit="..."]` 选择器（必须 100% 纯声明式 --mio-* 引脚表）；
//     - surfaces.css 严禁按具体 data-style-kit 分支（一律走 data-canvas-theme / data-surface-canvas / data-group-card / data-corner-curve 能力属性）。
const DESKTOP_STYLE_SOCKET_TS_RE =
  /["'](?:mio_neumorphism|mio_liquid_glass|mio_fluid)["']|\bbaseKind\s*(?:===|!==|==|!=)\s*["'](?:solid|grain|glass|monolith|liquid_glass)["']|--mio-(?:neu|lg)-[a-z0-9-]+|\bmio-(?:neu|lg)-[a-z0-9-]+/g;
const KIT_PURE_ROOT_SELECTOR_RE = /^:root(?:\[data-style-kit=["'][^"']+["']\])?$/;
const SURFACES_CSS_KIT_LEAK_RE = /:root\[data-style-kit=/;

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
        const parts = header.split(",").map((s) => s.trim()).filter(Boolean);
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

export function findDesktopStyleSocketLeaks(rel, rawText) {
  const hits = [];
  if (rel.endsWith(".css")) {
    const cleanCss = stripCssBlockComments(rawText);
    if (rel.startsWith("designsystem/theme/kits/")) {
      for (const sel of findNonRootKitCssSelectors(cleanCss)) {
        hits.push(`${rel} (kit CSS contains non-root selector "${sel}" instead of pure --mio-* pin table)`);
      }
    }
    if (rel === "designsystem/theme/surfaces.css" && SURFACES_CSS_KIT_LEAK_RE.test(cleanCss)) {
      hits.push(`${rel} (uses data-style-kit instead of capability attribute data-canvas-theme)`);
    }
    if (!rel.startsWith("designsystem/theme/")) {
      for (const m of cleanCss.matchAll(DESKTOP_STYLE_SOCKET_TS_RE)) {
        hits.push(`${rel} (${m[0]})`);
      }
    }
    return hits;
  }
  const code = stripComments(rawText);
  if (!rel.startsWith("designsystem/theme/") && rel !== "designsystem/index.ts") {
    for (const m of code.matchAll(DESKTOP_STYLE_SOCKET_TS_RE)) {
      hits.push(`${rel} (${m[0]})`);
    }
  }
  return hits;
}

function stripCssBlockComments(cssText) {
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
      i++; // skip '/'
      out += " ";
      continue;
    }
    out += ch;
  }
  return out;
}

export function findTsxHardcodedSizes(tsxCode) {
  const code = stripComments(tsxCode);
  const re = new RegExp(HARDCODED_TSX_SIZE_RE.source, "g");
  return Array.from(code.matchAll(re), (m) => m[0]);
}

export function findCssHardcodedSizes(cssText) {
  const clean = stripCssBlockComments(cssText);
  const hits = [];
  const blockStack = []; // "rule" | "at" | "keyframes"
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
      if (!prop.startsWith("--mio-") && !prop.startsWith("--_") && CSS_NONZERO_LENGTH_RE.test(val)) {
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
      if (inCheckableRule()) {
        inspectDecl(token);
      }
      token = "";
      continue;
    }
    if (parenDepth === 0 && ch === "}") {
      if (inCheckableRule()) {
        inspectDecl(token);
      }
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
  scrollJankLeaks: [],
  rawStorageLeaks: [],
  numberSnapbackLeaks: [],
  selectionMenuLeaks: [],
  hardcodedSizeLeaks: [],
  styleSocketLeaks: [],
  rawImgLeaks: [],
};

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
      const cssRaw = fs.readFileSync(full, "utf8");
      const cssLines = cssRaw.split(/\r?\n/);
      // 15. CSS 单文件 ≤ 600 行硬门
      if (cssLines.length > 600) {
        results.cssOver600.push(`${rel} (${cssLines.length})`);
      }
      // 19. 列表/卡片 CSS 禁止静态常驻 will-change 导致冷启动合成层爆炸（允许动画类 controls.css 与静态锁屏 lockscreen.css）
      if (
        rel !== "designsystem/theme/controls.css" &&
        rel !== "designsystem/theme/lockscreen.css" &&
        /\bwill-change\s*:/.test(stripComments(cssRaw))
      ) {
        results.scrollJankLeaks.push(`${rel} (static will-change)`);
      }
      // 22a. 禁止在 controls.css 为全局选项选中态套回 --mio-accent-soft 外层背景框
      if (
        rel === "designsystem/theme/controls.css" &&
        SELECTED_CSS_ACCENT_BG_RE.test(stripComments(cssRaw))
      ) {
        results.selectionMenuLeaks.push(`${rel} (selected option accent-soft background)`);
      }
      // 23b. 禁止非 Token/非风格套件 CSS 规则属性裸写非零尺寸像素（须用 var(--mio-*) 或组件私有 var(--_*)）
      if (
        rel !== "designsystem/theme/tokens.css" &&
        rel !== "designsystem/theme/index.css" &&
        !rel.startsWith("designsystem/theme/kits/")
      ) {
        const cssHits = findCssHardcodedSizes(cssRaw);
        if (cssHits.length > 0) {
          results.hardcodedSizeLeaks.push(`${rel} (${cssHits.slice(0, 3).join("; ")})`);
        }
      }
      // 24b. CSS 风格插槽纯度守门
      results.styleSocketLeaks.push(...findDesktopStyleSocketLeaks(rel, cssRaw));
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
    // 14. 外部模块禁止绕过标准派发组件手写旧 *_CLS 常量、裸 mio-slot-* 类名；全仓禁止原生 <select> 与不带 length: 的 Tailwind v4 字号变量
    if (
      RAW_NATIVE_SELECT_RE.test(code) ||
      BARE_VAR_FONT_SIZE_RE.test(code) ||
      (!rel.startsWith("designsystem/") && (LEGACY_CLS_RE.test(code) || RAW_SLOT_CLASS_RE.test(code)))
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
    // 20. 全仓统一走 store/safeStorage.ts，禁止在 src/ 任意文件裸调 localStorage/sessionStorage（防隐私模式与配额满崩壳）
    if (rel !== "store/safeStorage.ts" && RAW_STORAGE_RE.test(code)) {
      results.rawStorageLeaks.push(rel);
    }
    // 21. 禁止受控数值输入框写 `Number(e.target.value) || N`（退格清空会立刻回弹默认值，改用字符串草稿态）
    if (NUMBER_SNAPBACK_RE.test(code)) {
      results.numberSnapbackLeaks.push(rel);
    }
    // 22. 全局选择态与模型选择器收口防回归：
    //     - 核心选中态底座与已收口浮层/芯片面板严禁回流 `accent-soft` 外层选中底色框（统一走 OptionRow / ChoiceChip / ListRow / ModelOptionList）；
    //     - 业务页严禁绕过 ModelSelect / ModelOptionList 手写 `<option>` 枚举模型列表。
    if (
      (UNIFIED_SELECTION_FILES.has(rel) && code.includes("var(--mio-accent-soft)")) ||
      (rel.startsWith("features/") && RAW_MODEL_OPTION_MAP_RE.test(code))
    ) {
      results.selectionMenuLeaks.push(rel);
    }
    // 23. 全局尺寸槽位铁律：TSX 严禁裸写字号/圆角/间距像素、固定弹层宽与裸安全区像素（统一消费 StyleKit 槽位语义类与 L2 护栏变量）
    if (HARDCODED_TSX_SIZE_RE.test(code)) {
      const m = code.match(HARDCODED_TSX_SIZE_RE);
      results.hardcodedSizeLeaks.push(`${rel} (${m?.[0] ?? "size"})`);
    }
    // 24a. CPU 风格插槽守门：外部模块禁止硬编码具体风格 ID 或 baseKind 材质分支
    results.styleSocketLeaks.push(...findDesktopStyleSocketLeaks(rel, text));
    // 25. 全仓动态与图标图像统一走 `<ImageWithFallback>`（仅 `ImageWithFallback.tsx` 原语内部允许承载原生 `<img>`）
    if (
      entry.name.endsWith(".tsx") &&
      rel !== "designsystem/components/ImageWithFallback.tsx" &&
      /<img\b/.test(code)
    ) {
      results.rawImgLeaks.push(rel);
    }
  }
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
  console.log("ALL 25 DESKTOP ARCHITECTURE GATES PASSED");
}
