import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const DEFAULT_PUBLIC_ICONS_DIR = path.resolve(__dirname, "../public/icons");

export const BRAND_SPRITE_VIRTUAL_ID = "virtual:mio-brand-sprite";
const RESOLVED_VIRTUAL_ID = `\0${BRAND_SPRITE_VIRTUAL_ID}`;

function asciiCompare(a, b) {
  return a < b ? -1 : a > b ? 1 : 0;
}

function readAttr(attrsRaw, name) {
  const escaped = name.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
  const re = new RegExp(`(?:^|\\s)${escaped}\\s*=\\s*(?:"([^"]*)"|'([^']*)')`, "i");
  const match = re.exec(attrsRaw);
  return match ? (match[1] ?? match[2] ?? "") : null;
}

function extractSvgParts(rawSvg) {
  const stripped = rawSvg
    .replace(/<\?xml[\s\S]*?\?>/gi, "")
    .replace(/<!DOCTYPE[\s\S]*?>/gi, "")
    .replace(/<!--[\s\S]*?-->/g, "")
    .trim();
  const openMatch = /<svg\b([^>]*)>/i.exec(stripped);
  if (!openMatch) return null;
  const closeIdx = stripped.toLowerCase().lastIndexOf("</svg>");
  if (closeIdx === -1) return null;
  return {
    attrsRaw: openMatch[1],
    body: stripped.slice(openMatch.index + openMatch[0].length, closeIdx),
  };
}

/**
 * Compile `public/icons/model/*.svg` and `public/icons/provider/*.svg` into a single
 * deterministic SVG sprite payload (`<defs>...</defs><symbol ...>...</symbol>...`)
 * with namespaced IDs and hoisted `<defs>` / `<mask>` / `<clipPath>` elements.
 */
export function compileBrandSprite(publicIconsDir = DEFAULT_PUBLIC_ICONS_DIR) {
  const sharedDefs = [];
  const symbols = [];
  const ids = [];

  for (const category of ["model", "provider"]) {
    const dir = path.join(publicIconsDir, category);
    if (!fs.existsSync(dir)) continue;

    const files = fs
      .readdirSync(dir, { withFileTypes: true })
      .filter((entry) => entry.isFile() && /\.svg$/i.test(entry.name))
      .map((entry) => entry.name)
      .sort(asciiCompare);

    for (const fileName of files) {
      const stem = fileName.replace(/\.svg$/i, "");
      const symbolId = `mio-brand-${category}-${stem}`;
      const raw = fs.readFileSync(path.join(dir, fileName), "utf8");
      const parts = extractSvgParts(raw);
      if (!parts) continue;

      const viewBox = readAttr(parts.attrsRaw, "viewBox") || "0 0 24 24";
      const fill = readAttr(parts.attrsRaw, "fill");
      const fillRule = readAttr(parts.attrsRaw, "fill-rule");

      let body = parts.body.replace(/<title\b[^>]*>[\s\S]*?<\/title>/gi, "");

      const idMap = new Map();
      body = body.replace(/\bid=(["'])([^"']+)\1/g, (_match, quote, oldId) => {
        const nextId = `${symbolId}--${oldId}`;
        idMap.set(oldId, nextId);
        return `id=${quote}${nextId}${quote}`;
      });

      if (idMap.size > 0) {
        body = body.replace(/url\(\s*(['"]?)#([^'")\s]+)\1\s*\)/g, (match, _quote, refId) => {
          const mapped = idMap.get(refId);
          return mapped ? `url(#${mapped})` : match;
        });
        body = body.replace(
          /\b(xlink:href|href)=(["'])#([^"']+)\2/g,
          (match, attr, quote, refId) => {
            const mapped = idMap.get(refId);
            return mapped ? `${attr}=${quote}#${mapped}${quote}` : match;
          },
        );
      }

      body = body.replace(/<defs\b[^>]*>([\s\S]*?)<\/defs>/gi, (_match, inner) => {
        const trimmed = inner.trim();
        if (trimmed) sharedDefs.push(trimmed);
        return "";
      });
      body = body.replace(/<mask\b[^>]*>[\s\S]*?<\/mask>/gi, (match) => {
        sharedDefs.push(match.trim());
        return "";
      });
      body = body.replace(/<clipPath\b[^>]*>[\s\S]*?<\/clipPath>/gi, (match) => {
        sharedDefs.push(match.trim());
        return "";
      });
      body = body.replace(/<(linearGradient|radialGradient|filter)\b[^>]*>[\s\S]*?<\/\1>/gi, (match) => {
        sharedDefs.push(match.trim());
        return "";
      });

      const symbolAttrs = [`id="${symbolId}"`, `viewBox="${viewBox}"`];
      if (fill) symbolAttrs.push(`fill="${fill}"`);
      if (fillRule) symbolAttrs.push(`fill-rule="${fillRule}"`);

      symbols.push(`<symbol ${symbolAttrs.join(" ")}>${body.trim()}</symbol>`);
      ids.push(symbolId);
    }
  }

  const defsBlock = sharedDefs.length > 0 ? `<defs>${sharedDefs.join("")}</defs>` : "";
  const spriteSvg = `${defsBlock}${symbols.join("")}`;
  const fingerprint = crypto
    .createHash("sha256")
    .update(spriteSvg, "utf8")
    .digest("hex")
    .slice(0, 16);

  return { spriteSvg, fingerprint, ids };
}

export function mioBrandSpritePlugin(options = {}) {
  const iconsDir = path.resolve(options.publicIconsDir ?? DEFAULT_PUBLIC_ICONS_DIR);

  return {
    name: "mio-brand-sprite",
    resolveId(id) {
      if (id === BRAND_SPRITE_VIRTUAL_ID) return RESOLVED_VIRTUAL_ID;
      return null;
    },
    load(id) {
      if (id !== RESOLVED_VIRTUAL_ID) return null;
      const { spriteSvg, fingerprint, ids } = compileBrandSprite(iconsDir);
      return [
        `export const BRAND_SPRITE_SVG = ${JSON.stringify(spriteSvg)};`,
        `export const BRAND_SPRITE_FINGERPRINT = ${JSON.stringify(fingerprint)};`,
        `export const BRAND_SPRITE_IDS = new Set(${JSON.stringify(ids)});`,
      ].join("\n");
    },
    configureServer(server) {
      server.watcher.add([path.join(iconsDir, "model"), path.join(iconsDir, "provider")]);
      const isInsideIconsDir = (filePath) => {
        const rel = path.relative(
          process.platform === "win32" ? iconsDir.toLowerCase() : iconsDir,
          process.platform === "win32" ? filePath.toLowerCase() : filePath,
        );
        return Boolean(rel) && !rel.startsWith("..") && !path.isAbsolute(rel);
      };
      const invalidateIfBrandIcon = (changedFile) => {
        const resolved = path.resolve(changedFile);
        if (isInsideIconsDir(resolved) && /\.svg$/i.test(resolved)) {
          const mod = server.moduleGraph.getModuleById(RESOLVED_VIRTUAL_ID);
          if (mod) {
            server.moduleGraph.invalidateModule(mod);
            server.ws.send({ type: "full-reload" });
          }
        }
      };
      server.watcher.on("add", invalidateIfBrandIcon);
      server.watcher.on("change", invalidateIfBrandIcon);
      server.watcher.on("unlink", invalidateIfBrandIcon);
    },
  };
}
