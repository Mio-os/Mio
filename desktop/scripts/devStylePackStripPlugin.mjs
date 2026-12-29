import path from "node:path";

export const EMPTY_DEV_STYLE_PACKS_VIRTUAL_ID = "\0mio-empty-dev-style-packs";

const DEV_PACK_ALIAS_RE = /^@\/designsystem\/(?:theme\/)?packs\/dev(?:\/|$|\.)/;
const DEV_PACK_ANY_PATH_RE = /(?:^|\/)designsystem\/(?:theme\/)?packs\/dev(?:\/|$|\.)/;
const DEV_PACK_SRC_PATH_RE = /(?:^|\/)src\/designsystem\/(?:theme\/)?packs\/dev(?:\/|$|\.)/;

function stripQueryAndHash(specifier) {
  return String(specifier).split(/[?#]/)[0].replace(/\\/g, "/");
}

/**
 * 构建期物理裁剪开发试金石风格包（`apply: "build"`、`enforce: "pre"`）：
 * 拦截任何解析到 `designsystem/packs/dev` 与历史 `designsystem/theme/packs/dev`（含 `@/designsystem/...`、
 * 相对路径 `../packs/dev`、Windows 反斜杠及 `?raw`/`?url`/`#hash` 后缀）的模块请求并返回空虚拟模块，
 * 与 `__MIO_DEV_STYLE_PACKS__ === false` 死代码消除构成双保险。
 */
export function mioStripDevStylePacksPlugin() {
  return {
    name: "mio-strip-dev-style-packs",
    apply: "build",
    enforce: "pre",
    resolveId(source, importer) {
      const normSource = stripQueryAndHash(source);
      const normalizedAlias = normSource.startsWith("@/")
        ? path.posix.normalize(normSource.slice(2)).replace(/^\.\//, "")
        : null;
      if (
        DEV_PACK_ALIAS_RE.test(normSource) ||
        DEV_PACK_ANY_PATH_RE.test(normSource) ||
        (normalizedAlias !== null && DEV_PACK_ANY_PATH_RE.test(normalizedAlias))
      ) {
        return EMPTY_DEV_STYLE_PACKS_VIRTUAL_ID;
      }
      if (importer && normSource.startsWith(".")) {
        const cleanImporter = stripQueryAndHash(importer);
        const resolved = path
          .resolve(path.dirname(cleanImporter), normSource)
          .replace(/\\/g, "/");
        if (DEV_PACK_SRC_PATH_RE.test(resolved) || DEV_PACK_ANY_PATH_RE.test(resolved)) {
          return EMPTY_DEV_STYLE_PACKS_VIRTUAL_ID;
        }
      }
      return null;
    },
    load(id) {
      if (id === EMPTY_DEV_STYLE_PACKS_VIRTUAL_ID) {
        return [
          "export const DEV_STYLE_PACKS = Object.freeze([]);",
          "export function registerDevStylePacks() { return []; }",
          "export function unregisterDevStylePacks() {}",
          "",
        ].join("\n");
      }
      return null;
    },
  };
}
