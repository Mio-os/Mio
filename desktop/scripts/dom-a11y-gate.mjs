import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import ts from "typescript";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const defaultSrcRoot = path.resolve(__dirname, "..", "src");

function getAttrMap(attrs) {
  const map = new Map();
  for (const prop of attrs.properties) {
    if (ts.isJsxAttribute(prop)) {
      const name = prop.name.getText();
      const val = prop.initializer ? prop.initializer.getText() : "true";
      map.set(name, val);
    } else if (ts.isJsxSpreadAttribute(prop)) {
      map.set("...spread", prop.expression.getText());
    }
  }
  return map;
}

function hasA11yExempt(lines, line0) {
  for (let i = Math.max(0, line0 - 2); i <= Math.min(lines.length - 1, line0); i++) {
    if (lines[i].toLowerCase().includes("a11y-ok:")) return true;
  }
  return false;
}

/**
 * Audit a single TSX source string for HTML/DOM structure & accessibility invariants.
 * Exported so unit tests can run positive and negative counterexample checks.
 */
export function auditTsxDomSource(rel, text) {
  const findings = [];
  const sf = ts.createSourceFile(rel, text, ts.ScriptTarget.Latest, true, ts.ScriptKind.TSX);
  const lines = text.split(/\r?\n/);

  const literalIds = new Map(); // id -> first line1

  function hasAncestorButton(el) {
    let cur = el.parent;
    while (cur) {
      if (ts.isJsxElement(cur)) {
        const t = cur.openingElement.tagName.getText(sf);
        if (t === "button" || t === "Button") return true;
      }
      cur = cur.parent;
    }
    return false;
  }

  function visit(node, insideInteractiveButton) {
    let nextInsideBtn = insideInteractiveButton;

    if (ts.isJsxElement(node)) {
      const openTag = node.openingElement.tagName.getText(sf);
      if (openTag === "button" || openTag === "Button") {
        nextInsideBtn = true;
      }
    }

    if (ts.isJsxOpeningElement(node) || ts.isJsxSelfClosingElement(node)) {
      const tag = node.tagName.getText(sf);
      const attrs = getAttrMap(node.attributes);
      const line0 = sf.getLineAndCharacterOfPosition(node.getStart(sf)).line;
      const line1 = line0 + 1;
      const exempt = hasA11yExempt(lines, line0);

      // Rule DOM-1: Invalid HTML — nested <button> inside <button>
      const nestedInsideButton =
        (tag === "button" || tag === "Button") &&
        (ts.isJsxOpeningElement(node) && node.parent && ts.isJsxElement(node.parent)
          ? hasAncestorButton(node.parent)
          : insideInteractiveButton);
      if (nestedInsideButton && !exempt) {
        findings.push({
          rule: "DOM-NO-NESTED-BUTTON",
          file: rel,
          line: line1,
          message: `禁止在交互按钮内再嵌套 <${tag}>（非法 HTML 且会引发双触发/无障碍破坏）。`,
        });
      }

      // Rule DOM-2: <img> must provide an explicit `alt` attribute (empty alt="" allowed for decorative)
      if (tag === "img" && !attrs.has("alt") && !attrs.has("...spread") && !exempt) {
        findings.push({
          rule: "DOM-IMG-ALT-REQUIRED",
          file: rel,
          line: line1,
          message: "<img> 必须显式提供 `alt` 属性（装饰图写 alt=\"\"），并优先使用 `ImageWithFallback`。",
        });
      }

      // Rule DOM-3: `grid-rows-[0fr]` collapsible hide containers MUST carry `aria-hidden` or `inert`
      const cls = attrs.get("className") || "";
      if (cls.includes("grid-rows-[0fr]") && !attrs.has("aria-hidden") && !attrs.has("inert") && !exempt) {
        findings.push({
          rule: "DOM-COLLAPSED-INERT-OR-ARIA-HIDDEN",
          file: rel,
          line: line1,
          message:
            "折叠隐藏容器（grid-rows-[0fr]）必须同步挂载 `aria-hidden` 或 `inert`，防止隐藏子按钮滞留键盘焦点与无障碍树（见 pitfalls.md）。",
        });
      }

      // Rule DOM-4: Clickable <div> / <span> with onClick should declare role/aria or be a real <button>
      // Allow modal backdrop wrappers (fixed inset-0 / onClick stopPropagation only)
      if ((tag === "div" || tag === "span") && attrs.has("onClick") && !exempt) {
        const onClickText = attrs.get("onClick") || "";
        const isStopPropOnly = /stopPropagation\s*\(\s*\)/.test(onClickText) && !/=>\s*\{[\s\S]*\n[\s\S]*\n/.test(onClickText);
        const isBackdrop = cls.includes("inset-0") || cls.includes("backdrop");
        const hasA11yRole = attrs.has("role") || attrs.has("tabIndex") || attrs.has("onKeyDown");
        if (!isStopPropOnly && !isBackdrop && !hasA11yRole) {
          findings.push({
            rule: "DOM-CLICKABLE-NON-SEMANTIC",
            file: rel,
            line: line1,
            message: `<${tag} onClick=...> 缺少语义 role/键盘支持；交互项请优先使用 <Button>/<button>，确需容器点击请配 role + tabIndex + onKeyDown（或注明 // a11y-ok: <原因>）。`,
          });
        }
      }

      // Rule DOM-6: Icon-only <button>/<Button> (only icon/svg children, zero visible text/expr) MUST have aria-label / aria-labelledby / title
      if (
        (tag === "button" || tag === "Button") &&
        ts.isJsxOpeningElement(node) &&
        node.parent &&
        ts.isJsxElement(node.parent) &&
        !attrs.has("aria-label") &&
        !attrs.has("aria-labelledby") &&
        !attrs.has("title") &&
        !attrs.has("...spread") &&
        !exempt
      ) {
        const meaningful = node.parent.children.filter((ch) => {
          if (ts.isJsxText(ch)) return ch.getText(sf).trim().length > 0;
          return true;
        });
        if (meaningful.length > 0) {
          const allIcons = meaningful.every((ch) => {
            if (ts.isJsxSelfClosingElement(ch)) {
              const ct = ch.tagName.getText(sf);
              return ct === "svg" || ct.startsWith("AppIcons.") || ct.endsWith("Icon");
            }
            if (ts.isJsxElement(ch)) {
              const ct = ch.openingElement.tagName.getText(sf);
              return ct === "svg" || ct.startsWith("AppIcons.") || ct.endsWith("Icon");
            }
            return false;
          });
          if (allIcons) {
            findings.push({
              rule: "DOM-ICON-BUTTON-LABEL",
              file: rel,
              line: line1,
              message: `纯图标 <${tag}> 缺少可读无障碍标签；请添加 \`aria-label\`、\`aria-labelledby\` 或 \`title\`（详见 desktop/AGENTS.md）。`,
            });
          }
        }
      }

      // Rule DOM-5: Duplicate static HTML id="..." within the same file
      const idVal = attrs.get("id");
      if (idVal && /^["'][A-Za-z0-9_-]+["']$/.test(idVal) && !exempt) {
        const cleanId = idVal.slice(1, -1);
        if (literalIds.has(cleanId)) {
          findings.push({
            rule: "DOM-DUPLICATE-STATIC-ID",
            file: rel,
            line: line1,
            message: `同一组件文件出现重复静态 DOM id="${cleanId}"（首次出现于第 ${literalIds.get(cleanId)} 行）。`,
          });
        } else {
          literalIds.set(cleanId, line1);
        }
      }
    }

    ts.forEachChild(node, (child) => visit(child, nextInsideBtn));
  }

  visit(sf, false);
  return findings;
}

export function scanDesktopDomA11y(srcRoot = defaultSrcRoot) {
  const allFindings = [];
  let scannedFiles = 0;

  function walk(dir) {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const full = path.join(dir, entry.name);
      if (entry.isDirectory()) {
        walk(full);
        continue;
      }
      if (!entry.name.endsWith(".tsx")) continue;
      const rel = path.relative(srcRoot, full).replace(/\\/g, "/");
      scannedFiles++;
      const text = fs.readFileSync(full, "utf8");
      allFindings.push(...auditTsxDomSource(rel, text));
    }
  }

  walk(srcRoot);
  return { scannedFiles, findings: allFindings };
}

const isMain = process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url);
if (isMain) {
  const { scannedFiles, findings } = scanDesktopDomA11y();
  if (findings.length > 0) {
    console.error(`domA11yGate ✗ 扫描 ${scannedFiles} 个 TSX 文件，发现 ${findings.length} 处 DOM/无障碍违规：`);
    for (const f of findings) {
      console.error(`  - ${f.file}:${f.line} [${f.rule}] ${f.message}`);
    }
    process.exit(1);
  }
  console.log(`domA11yGate ✓ 扫描 ${scannedFiles} 个 TSX 文件，HTML/DOM 结构与无障碍审计通过（0 违规）`);
}
