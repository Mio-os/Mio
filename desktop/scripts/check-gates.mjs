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
  /\b(?:text-white|bg-white)\b|\b(?:bg|border)-black\/|(?:#3B82F6|#F59E0B)/i;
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
  surfaceLeaks: [],
  designsystemPurity: [],
  sharedPurity: [],
  crossFeatureLeaks: [],
  hardcodedColorLeaks: [],
  settingsTreeDepthLeaks: [],
  settingsModalLeaks: [],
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

  // 提取完整数组字面量，并剥离注释/字符串避免误判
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

  // 在剥离字符串和注释后的 SETTINGS_ROUTE_TREE 骨架中统计 children:[ 嵌套层数：
  // 顶层数组 depth=1 -> 一级分组 children:[ depth=2 -> 若内部再出现 children: 即为 3 级违规
  let bracketDepth = 0;
  for (let i = 0; i < cleaned.length; i++) {
    const ch = cleaned[i];
    if (ch === "[") bracketDepth++;
    else if (ch === "]") bracketDepth--;
    else if (cleaned.startsWith("children", i)) {
      const prev = cleaned[i - 1] ?? "";
      const after = cleaned.slice(i + 8);
      if (!/[A-Za-z0-9_$]/.test(prev) && /^\s*:\s*\[/.test(after) && bracketDepth >= 2) {
        results.settingsTreeDepthLeaks.push(`${rel} (nested children at array depth ${bracketDepth + 1})`);
      }
    }
  }
}

function walk(dir) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      walk(full);
      continue;
    }
    if (!/\.(?:ts|tsx)$/.test(entry.name)) continue;

    const rel = path.relative(srcRoot, full).replace(/\\/g, "/");
    const text = fs.readFileSync(full, "utf8");
    const lines = text.split(/\r?\n/);

    // 1. 单文件 ≤ 600 行硬门
    if (lines.length > 600) {
      results.over600.push(`${rel} (${lines.length})`);
    }
    // 2. api/ 外禁止裸 fetch(
    if (!rel.startsWith("api/") && /\bfetch\s*\(/.test(text)) {
      results.fetchLeaks.push(rel);
    }
    // 3. designsystem/icons/ 外禁止直引 lucide-react
    if (!rel.startsWith("designsystem/icons/") && text.includes("lucide-react")) {
      results.iconLeaks.push(rel);
    }
    // 4. 全仓禁止 hover:bg-
    if (/\bhover:bg-/.test(text)) {
      results.hoverLeaks.push(rel);
    }
    // 5. 全仓禁止内联 backdrop-blur-、旧表面别名与手写大圆角表面
    if (
      /\bbackdrop-blur-/.test(text) ||
      /\bmio-(?:glass|card|pill-surface)\b/.test(text) ||
      (!rel.startsWith("designsystem/") && AD_HOC_CARD_RE.test(text))
    ) {
      results.surfaceLeaks.push(rel);
    }
    // 6. designsystem/ 零业务/壳体/状态/Tauri 反向依赖
    if (rel.startsWith("designsystem/") && DS_FORBIDDEN_RE.test(text)) {
      results.designsystemPurity.push(rel);
    }
    // 7. shared/ 零 shell/ 或 features/ 反向依赖
    if (rel.startsWith("shared/") && SHARED_FORBIDDEN_RE.test(text)) {
      results.sharedPurity.push(rel);
    }
    // 8. features/<A> 严禁跨模块 import features/<B>
    if (rel.startsWith("features/")) {
      const ownFeat = rel.split("/")[1];
      for (const m of text.matchAll(FEATURE_IMPORT_RE)) {
        const targetFeat = m[1];
        if (targetFeat !== ownFeat) {
          results.crossFeatureLeaks.push(`${rel} -> features/${targetFeat}`);
        }
      }
      // 11. 设置及各业务模块严禁使用编辑弹窗 ModalDialog（仅白名单只读图片灯箱）
      if (
        SETTINGS_MODAL_MODULES.has(ownFeat) &&
        !SETTINGS_MODAL_WHITELIST.has(rel) &&
        /\bModalDialog\b/.test(text)
      ) {
        results.settingsModalLeaks.push(rel);
      }
    }
    // 9. 禁止散落硬编码黑白与历史硬色值
    if (
      !rel.startsWith("designsystem/theme/") &&
      !rel.endsWith("builtInMioPack.ts") &&
      HARDCODED_COLOR_RE.test(text)
    ) {
      results.hardcodedColorLeaks.push(rel);
    }
    // 10. 设置导航树严格最多 2 级（1 级分组 + 2 级业务页，禁止 3 级 children）
    if (rel === "shell/routeRegistry.ts") {
      checkSettingsRouteTreeDepth(rel, text);
    }
  }
}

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
console.log("ALL 11 DESKTOP ARCHITECTURE GATES PASSED");
