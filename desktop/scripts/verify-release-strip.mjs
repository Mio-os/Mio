import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const defaultDistDir = path.resolve(__dirname, "..", "dist");

export const DEV_STYLE_PACK_FORBIDDEN_PATTERNS = Object.freeze([
  "dev_brutalist",
  "dev_eink",
  "dev-brutalist",
  "dev-eink",
  "devBrutalist",
  "devEink",
  "DevBrutalist",
  "DevEink",
  "data-brutalist-",
  "--mio-pack-brutalist",
  "--mio-pack-eink",
  "packs/dev",
  "packs\\dev",
  "packs\\\\dev",
  "UI 风格包开发试金石",
  "lucide-react",
]);

function walkFiles(dir) {
  const files = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      files.push(...walkFiles(full));
    } else if (entry.isFile()) {
      files.push(full);
    }
  }
  return files;
}

/**
 * 递归扫描生产打包产物目录，强断言 0 字节包含任何开发态试金石风格包标识。
 * 空目录或目录不存在一律按 fail-closed 返回 `ok: false`（供 CLI 与单测正反例复用）。
 */
export function scanDistForDevStylePacks(distDir) {
  if (!distDir || !fs.existsSync(distDir) || !fs.statSync(distDir).isDirectory()) {
    return {
      ok: false,
      scannedFiles: 0,
      violations: [{ file: String(distDir), pattern: "<missing dist directory>" }],
    };
  }

  const files = walkFiles(distDir);
  if (files.length === 0) {
    return {
      ok: false,
      scannedFiles: 0,
      violations: [{ file: distDir, pattern: "<empty dist directory>" }],
    };
  }

  const violations = [];
  for (const absPath of files) {
    const rel = path.relative(distDir, absPath).replace(/\\/g, "/");
    const content = fs.readFileSync(absPath).toString("utf8");
    for (const pattern of DEV_STYLE_PACK_FORBIDDEN_PATTERNS) {
      if (rel.includes(pattern) || content.includes(pattern)) {
        violations.push({ file: rel, pattern });
      }
    }
  }

  return {
    ok: violations.length === 0,
    scannedFiles: files.length,
    violations,
  };
}

const isMain = process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url);
if (isMain) {
  const targetDir = process.argv[2] ? path.resolve(process.argv[2]) : defaultDistDir;
  const result = scanDistForDevStylePacks(targetDir);
  if (!result.ok) {
    console.error(`RELEASE STRIP CHECK FAILED (${targetDir}):`);
    for (const v of result.violations) {
      console.error(`  - [${v.pattern}] found in ${v.file}`);
    }
    process.exit(1);
  }
  console.log(
    `RELEASE STRIP CHECK PASSED: scanned ${result.scannedFiles} files in ${targetDir}, 0 dev style pack matches.`,
  );
}
