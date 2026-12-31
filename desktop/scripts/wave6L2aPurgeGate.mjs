import fs from "node:fs";
import path from "node:path";
import { parseSourceFile, stripComments, ts } from "./stylePackGates.mjs";

const RETIRED_W6_DISK_PATHS = [
  "designsystem/core/defaults",
  "designsystem/icons/MioVectors.tsx",
  "designsystem/icons/MioActionVectors.tsx",
  "designsystem/icons/MioSettingsVectors.tsx",
  "designsystem/icons/MioToolVectors.tsx",
  "designsystem/components/iconButtonBase.tsx",
];

const MANDATORY_STYLE_PACK_FIELDS = [
  "controlPins",
  "lightPins",
  "darkPins",
  "iconPack",
  "controls",
  "composites",
  "chrome",
  "chatStage",
];

const MANDATORY_CHROME_MEMBERS = [
  "DesktopShell",
  "MobileShell",
  "LockscreenShell",
  "WindowControls",
];

const MANDATORY_CHAT_STAGE_MEMBERS = [
  "MessageFrame",
  "ComposerChrome",
  "ChatSidebarFrame",
  "TurnProcessChrome",
];

const FORBIDDEN_COMPILER_SYMBOLS_RE =
  /\b(?:NEUTRAL_COMMON_CONTROL_PINS|NEUTRAL_LIGHT_MODE_PINS|NEUTRAL_DARK_MODE_PINS|getNeutralPreviewShadowPins)\b/g;

const FORBIDDEN_APP_ICONS_RE = /\bDEFAULT_APP_ICONS\b|["'`]lucide-react(?:\/[^"'`]*)?["'`]/g;

function getPropertyName(member) {
  if (!member?.name) return null;
  if (ts.isIdentifier(member.name) || ts.isStringLiteral(member.name)) {
    return member.name.text;
  }
  return null;
}

const FORBIDDEN_RELAXING_TYPE_REFS = new Set(["Partial", "Pick", "Omit"]);

function hasNullishOrPartialType(typeNode, sf, { forbidPartial = false } = {}) {
  if (!typeNode) return false;
  let bad = false;
  const visit = (node) => {
    if (bad) return;
    if (
      node.kind === ts.SyntaxKind.UndefinedKeyword ||
      node.kind === ts.SyntaxKind.NullKeyword ||
      (ts.isLiteralTypeNode(node) && node.literal.kind === ts.SyntaxKind.NullKeyword)
    ) {
      bad = true;
      return;
    }
    if (forbidPartial) {
      if (
        ts.isMappedTypeNode(node) &&
        Boolean(node.questionToken) &&
        node.questionToken.kind !== ts.SyntaxKind.MinusToken
      ) {
        bad = true;
        return;
      }
      if (ts.isPropertySignature(node) && Boolean(node.questionToken)) {
        bad = true;
        return;
      }
      if (ts.isTypeReferenceNode(node)) {
        const refName = node.typeName.getText(sf);
        if (FORBIDDEN_RELAXING_TYPE_REFS.has(refName)) {
          bad = true;
          return;
        }
      }
    }
    ts.forEachChild(node, visit);
  };
  visit(typeNode);
  return bad;
}

function unwrapReadonlyType(typeNode, sf) {
  let cur = typeNode;
  while (cur) {
    if (ts.isParenthesizedTypeNode(cur)) {
      cur = cur.type;
      continue;
    }
    if (
      ts.isTypeReferenceNode(cur) &&
      cur.typeName.getText(sf) === "Readonly" &&
      cur.typeArguments?.length === 1
    ) {
      cur = cur.typeArguments[0];
      continue;
    }
    break;
  }
  return cur;
}

function isStrictAppIconKeyMapType(typeNode, sf) {
  const inner = unwrapReadonlyType(typeNode, sf);
  if (!inner) return false;
  if (
    ts.isTypeReferenceNode(inner) &&
    inner.typeName.getText(sf) === "Record" &&
    inner.typeArguments?.length === 2
  ) {
    return inner.typeArguments[0].getText(sf).trim() === "AppIconKey";
  }
  if (
    ts.isMappedTypeNode(inner) &&
    (!inner.questionToken || inner.questionToken.kind === ts.SyntaxKind.MinusToken) &&
    !inner.nameType
  ) {
    return inner.typeParameter?.constraint?.getText(sf).trim() === "AppIconKey";
  }
  return false;
}

function findInterfaceDecl(sf, name) {
  let found = null;
  const visit = (node) => {
    if (found) return;
    if (ts.isInterfaceDeclaration(node) && node.name.text === name) {
      found = node;
      return;
    }
    ts.forEachChild(node, visit);
  };
  visit(sf);
  return found;
}

function findTypeAliasDecl(sf, name) {
  let found = null;
  const visit = (node) => {
    if (found) return;
    if (ts.isTypeAliasDeclaration(node) && node.name.text === name) {
      found = node;
      return;
    }
    ts.forEachChild(node, visit);
  };
  visit(sf);
  return found;
}

function auditAllMembersMandatory(sf, rel, ifaceName, { expectedCount, requiredNames }, leaks) {
  const decl = findInterfaceDecl(sf, ifaceName);
  if (!decl) {
    leaks.push(`${rel} (31: missing interface ${ifaceName} fail-closed)`);
    return;
  }
  const seen = new Set();
  for (const member of decl.members) {
    if (!ts.isPropertySignature(member)) continue;
    const propName = getPropertyName(member);
    if (!propName) continue;
    seen.add(propName);
    if (member.questionToken) {
      leaks.push(`${rel} (31: ${ifaceName}.${propName} must not be optional '?')`);
    }
    if (hasNullishOrPartialType(member.type, sf, { forbidPartial: true })) {
      leaks.push(
        `${rel} (31: ${ifaceName}.${propName} must not allow undefined/null/Partial/Pick/Omit or optional keys)`,
      );
    }
  }
  if (typeof expectedCount === "number" && seen.size !== expectedCount) {
    leaks.push(`${rel} (31: ${ifaceName} must declare exact ${expectedCount} members, got ${seen.size})`);
  }
  if (Array.isArray(requiredNames)) {
    for (const req of requiredNames) {
      if (!seen.has(req)) {
        leaks.push(`${rel} (31: ${ifaceName} missing mandatory member "${req}")`);
      }
    }
  }
}

/**
 * Gate #31 (Wave 6 G-W6-8): L2A 零默认物理清零与 `StylePack` 编译期非可选强锁：
 * 1) 磁盘严禁存在 `core/defaults/`、`Mio*Vectors.tsx`、`iconButtonBase.tsx`；
 * 2) AST 锁死 `StylePack` 全部 8 必填槽位、`StylePackControls`(19)、`StylePackComposites`(15)、
 *    `StylePackChrome`(4)、`StylePackChatStage`(4) 零 `?` 与零 `| undefined`，且 `StylePackIconPack` 零 `Partial<`；
 * 3) `styleKitCssCompiler.ts` 零 `NEUTRAL_*_PINS`/`getNeutralPreviewShadowPins`，
 *    `AppIcons.tsx` 零 `DEFAULT_APP_ICONS`/`lucide-react`。
 */
export function findWave6L2aPurgeAndLockLeaks(srcDir) {
  const leaks = [];

  // 1. 磁盘防复辟校验
  for (const rel of RETIRED_W6_DISK_PATHS) {
    if (fs.existsSync(path.join(srcDir, rel))) {
      leaks.push(`${rel} (31: retired Wave 6 L2A default path must not exist on disk)`);
    }
  }

  // 2. AST 强锁 `designsystem/core/stylePack.ts`
  const stylePackRel = "designsystem/core/stylePack.ts";
  const stylePackFull = path.join(srcDir, stylePackRel);
  if (!fs.existsSync(stylePackFull)) {
    leaks.push(`${stylePackRel} (31: missing stylePack.ts fail-closed)`);
  } else {
    const raw = fs.readFileSync(stylePackFull, "utf8");
    const sf = parseSourceFile(stylePackRel, raw);

    const spDecl = findInterfaceDecl(sf, "StylePack");
    if (!spDecl) {
      leaks.push(`${stylePackRel} (31: missing interface StylePack fail-closed)`);
    } else {
      const propMap = new Map();
      for (const member of spDecl.members) {
        if (!ts.isPropertySignature(member)) continue;
        const propName = getPropertyName(member);
        if (propName) propMap.set(propName, member);
      }
      for (const field of MANDATORY_STYLE_PACK_FIELDS) {
        const member = propMap.get(field);
        if (!member) {
          leaks.push(`${stylePackRel} (31: StylePack missing mandatory field "${field}")`);
          continue;
        }
        if (member.questionToken) {
          leaks.push(`${stylePackRel} (31: StylePack.${field} must not be optional '?')`);
        }
        if (hasNullishOrPartialType(member.type, sf, { forbidPartial: true })) {
          leaks.push(
            `${stylePackRel} (31: StylePack.${field} must not allow undefined/null/Partial/Pick/Omit or optional keys)`,
          );
        }
      }
    }

    auditAllMembersMandatory(sf, stylePackRel, "StylePackControls", { expectedCount: 19 }, leaks);
    auditAllMembersMandatory(
      sf,
      stylePackRel,
      "StylePackChrome",
      { expectedCount: 4, requiredNames: MANDATORY_CHROME_MEMBERS },
      leaks,
    );
    auditAllMembersMandatory(
      sf,
      stylePackRel,
      "StylePackChatStage",
      { expectedCount: 4, requiredNames: MANDATORY_CHAT_STAGE_MEMBERS },
      leaks,
    );

    const iconPackAlias = findTypeAliasDecl(sf, "StylePackIconPack");
    if (!iconPackAlias) {
      leaks.push(`${stylePackRel} (31: missing type StylePackIconPack fail-closed)`);
    } else {
      if (hasNullishOrPartialType(iconPackAlias.type, sf, { forbidPartial: true })) {
        leaks.push(
          `${stylePackRel} (31: StylePackIconPack must not use Partial<>/Pick<>/Omit<>, optional mapped/property, or undefined/null)`,
        );
      }
      if (!isStrictAppIconKeyMapType(iconPackAlias.type, sf)) {
        leaks.push(
          `${stylePackRel} (31: StylePackIconPack must explicitly bind AppIconKey via Record<AppIconKey, ...> or non-optional [K in AppIconKey])`,
        );
      }
    }
  }

  // 3. AST 强锁 `designsystem/core/stylePackComposites.ts`
  const compRel = "designsystem/core/stylePackComposites.ts";
  const compFull = path.join(srcDir, compRel);
  if (!fs.existsSync(compFull)) {
    leaks.push(`${compRel} (31: missing stylePackComposites.ts fail-closed)`);
  } else {
    const raw = fs.readFileSync(compFull, "utf8");
    const sf = parseSourceFile(compRel, raw);
    auditAllMembersMandatory(sf, compRel, "StylePackComposites", { expectedCount: 15 }, leaks);
  }

  // 4. `styleKitCssCompiler.ts` 零中性引脚残留
  const compilerRel = "designsystem/core/styleKitCssCompiler.ts";
  const compilerFull = path.join(srcDir, compilerRel);
  if (!fs.existsSync(compilerFull)) {
    leaks.push(`${compilerRel} (31: missing styleKitCssCompiler.ts fail-closed)`);
  } else {
    const raw = fs.readFileSync(compilerFull, "utf8");
    const sf = parseSourceFile(compilerRel, raw);
    const code = stripComments(raw, sf);
    for (const m of code.matchAll(FORBIDDEN_COMPILER_SYMBOLS_RE)) {
      leaks.push(`${compilerRel} (31: retired neutral pin symbol "${m[0]}" must not exist)`);
    }
  }

  // 5. `AppIcons.tsx` 零 DEFAULT_APP_ICONS / lucide-react 残留
  const appIconsRel = "designsystem/icons/AppIcons.tsx";
  const appIconsFull = path.join(srcDir, appIconsRel);
  if (!fs.existsSync(appIconsFull)) {
    leaks.push(`${appIconsRel} (31: missing AppIcons.tsx fail-closed)`);
  } else {
    const raw = fs.readFileSync(appIconsFull, "utf8");
    const sf = parseSourceFile(appIconsRel, raw);
    const code = stripComments(raw, sf);
    for (const m of code.matchAll(FORBIDDEN_APP_ICONS_RE)) {
      leaks.push(`${appIconsRel} (31: retired icon fallback "${m[0]}" must not exist)`);
    }
  }

  return leaks;
}
