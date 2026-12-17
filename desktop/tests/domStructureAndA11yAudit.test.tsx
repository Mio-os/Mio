import { describe, expect, it } from "vitest";
import { render } from "@testing-library/react";
import { ContentReveal } from "@/designsystem";
import type { ServerInfoResponse as GeneratedServerInfo, Workspace as GeneratedWorkspace } from "@/api/generated/mioModel.generated";
import type { ServerInfoResponse, Workspace } from "@/api/types";
// @ts-expect-error ESM script helpers tested directly with positive & negative counterexamples
import { auditTsxDomSource, scanDesktopDomA11y } from "../scripts/dom-a11y-gate.mjs";
// @ts-expect-error ESM script helper tested directly with positive & negative counterexamples
import { auditHandDuplicatedMioModelDtos, auditTsAstComplexityAndNesting } from "../scripts/check-gates.mjs";

describe("Frontend HTML/DOM Structure & Accessibility Gate (Layer 4.6)", () => {
  it("passes across all live Desktop TSX production files with 0 violations", () => {
    const res = scanDesktopDomA11y();
    expect(res.scannedFiles).toBeGreaterThan(100);
    expect(res.findings).toEqual([]);
  });

  it("NEGATIVE: catches nested <button>, missing img alt, unguarded collapsed grid-rows-[0fr], raw clickable div, unlabeled icon button, and duplicate static id", () => {
    const badTsx = `
      export function BrokenView() {
        return (
          <div>
            <button onClick={() => {}}><button>Inner</button></button>
            <img src="/x.png" />
            <div className="grid grid-rows-[0fr] opacity-0"><button>Leak</button></div>
            <div onClick={() => doWork()}>NotKeyboardAccessible</div>
            <button type="button" onClick={() => {}}><AppIcons.Code /></button>
            <section id="dup-panel" />
            <section id="dup-panel" />
          </div>
        );
      }
    `;
    const findings = auditTsxDomSource("BrokenView.tsx", badTsx) as Array<{ rule: string }>;
    const rules = new Set(findings.map((f) => f.rule));
    expect(rules.has("DOM-NO-NESTED-BUTTON")).toBe(true);
    expect(rules.has("DOM-IMG-ALT-REQUIRED")).toBe(true);
    expect(rules.has("DOM-COLLAPSED-INERT-OR-ARIA-HIDDEN")).toBe(true);
    expect(rules.has("DOM-CLICKABLE-NON-SEMANTIC")).toBe(true);
    expect(rules.has("DOM-ICON-BUTTON-LABEL")).toBe(true);
    expect(rules.has("DOM-DUPLICATE-STATIC-ID")).toBe(true);
  });

  it("POSITIVE: allows semantic buttons, labeled icon buttons, alt-tagged images, aria-hidden/inert collapse containers, and accessible role+keyboard rows", () => {
    const goodTsx = `
      export function CleanView() {
        return (
          <div>
            <button type="button" onClick={() => {}}>Action</button>
            <button type="button" aria-label="查看代码" onClick={() => {}}><AppIcons.Code /></button>
            <img src="/x.png" alt="Preview" />
            <div className="grid grid-rows-[0fr] invisible" aria-hidden="true" inert={true}><button tabIndex={-1}>Safe</button></div>
            <div role="button" tabIndex={0} onClick={() => {}} onKeyDown={() => {}}>Row</div>
            <section id="unique-a" />
            <section id="unique-b" />
          </div>
        );
      }
    `;
    const findings = auditTsxDomSource("CleanView.tsx", goodTsx);
    expect(findings).toEqual([]);
  });

  it("TS AST GATES (19 & 20): catches excessive nesting and cyclomatic complexity while allowing clean helpers", () => {
    const badNesting = `
      export function deep(a: boolean) {
        if (a) { if (a) { if (a) { if (a) { if (a) { if (a) { if (a) { return 1; } } } } } } }
        return 0;
      }
    `;
    const badBranches = Array.from({ length: 80 }, (_, i) => `if (x === ${i}) return ${i};`).join("\n");
    const badComplexity = `export function bloated(x: number) {\n${badBranches}\nreturn -1;\n}`;
    const cleanHelper = `export function ok(a: boolean, b: boolean) { if (!a) return 0; return b ? 1 : 2; }`;

    const resNest = auditTsAstComplexityAndNesting("badNest.ts", badNesting) as { nestingLeaks: string[] };
    expect(resNest.nestingLeaks.length).toBeGreaterThan(0);

    const resCc = auditTsAstComplexityAndNesting("badCc.ts", badComplexity) as { complexityLeaks: string[] };
    expect(resCc.complexityLeaks.length).toBeGreaterThan(0);

    const resOk = auditTsAstComplexityAndNesting("ok.ts", cleanHelper) as { nestingLeaks: string[]; complexityLeaks: string[] };
    expect(resOk.nestingLeaks).toEqual([]);
    expect(resOk.complexityLeaks).toEqual([]);
  });

  it("CODEGEN PARITY & GATE 21: generated types match API re-exports and Gate 21 blocks hand-duplicated DTOs, renamed overlaps, and abusive Omit", () => {
    const wsCheck: Pick<GeneratedWorkspace, "id" | "name"> = { id: "w1", name: "Demo" };
    const wsApi: Pick<Workspace, "id" | "name"> = wsCheck;
    const infoCheck: Pick<GeneratedServerInfo, "nodeId" | "platform" | "runtimeMode"> = {
      nodeId: "n1",
      platform: "windows",
      runtimeMode: "desktop",
    };
    const infoApi: Pick<ServerInfoResponse, "nodeId" | "platform" | "runtimeMode"> = infoCheck;
    expect(wsApi.id).toBe("w1");
    expect(infoApi.platform).toBe("windows");

    // Negative 1: exact name, *Dto alias, Raw*Dto duplicate
    const badNames = `
      export interface Workspace { id: string; name: string; }
      export interface UserProfile { name: string; }
      export interface RawInstalledPluginDto { enabled?: boolean; }
      export type ProviderType = "OpenAI" | "Claude";
    `;
    const nameLeaks = auditHandDuplicatedMioModelDtos("api/badNames.ts", badNames) as string[];
    expect(nameLeaks.length).toBeGreaterThanOrEqual(4);

    // Negative 2: renamed structural overlap (>= 3 fields & Jaccard >= 0.6 against BackupDatabaseInfo)
    const badRenamed = `
      export interface SneakyDbMeta {
        name: string;
        schemaVersion: number;
        identityHash: string;
        bytes: number;
        sha256: string;
      }
    `;
    const overlapLeaks = auditHandDuplicatedMioModelDtos("api/badOverlap.ts", badRenamed) as string[];
    expect(overlapLeaks.some((l) => l.includes("BackupDatabaseInfo"))).toBe(true);

    // Negative 3: Omit escape hatch on non-JsonValue field & Omit on flattened PluginManifest
    const badOmit = `
      import type * as Generated from "./generated/mioModel.generated";
      export type BadSession = Omit<Generated.ChatSession, "title"> & { title: string };
      export type BadFlat = Omit<Generated.PluginManifest, "ui"> & { ui?: null };
    `;
    const omitLeaks = auditHandDuplicatedMioModelDtos("api/badOmit.ts", badOmit) as string[];
    expect(omitLeaks.some((l) => l.includes('Omit key "title"'))).toBe(true);
    expect(omitLeaks.some((l) => l.includes("flattened Generated.PluginManifest"))).toBe(true);

    // Negative 4: Bypass attempts (type-literal overlap, Generated. substring bypass, named/renamed import Omit, local alias & interface extends Omit)
    const badBypasses = `
      import type * as M from "./generated/mioModel.generated";
      import type { ChatSession as GenChat, PluginManifest as GenManifest } from "./generated/mioModel.generated";
      export type SneakyTypeDbMeta = { name: string; schemaVersion: number; identityHash: string; bytes: number; sha256: string };
      export type Workspace = { id: string; name: string; note?: M.JsonValue };
      export type BadNamedOmit = Omit<GenChat, "title"> & { title: string };
      export type BadNamedFlat = Omit<GenManifest, "ui"> & { ui?: null };
      type LocalBase = GenChat;
      export type BadLocalAliasOmit = Omit<LocalBase, "title"> & { title: string };
      export interface BadHeritageFlat extends Omit<GenManifest, "ui"> {}
    `;
    const bypassLeaks = auditHandDuplicatedMioModelDtos("api/badBypass.ts", badBypasses) as string[];
    expect(bypassLeaks.some((l) => l.includes("SneakyTypeDbMeta") && l.includes("BackupDatabaseInfo"))).toBe(true);
    expect(bypassLeaks.some((l) => l.includes("Workspace(hand-written type collides"))).toBe(true);
    expect(bypassLeaks.some((l) => l.includes("BadNamedOmit"))).toBe(true);
    expect(bypassLeaks.some((l) => l.includes("BadNamedFlat"))).toBe(true);
    expect(bypassLeaks.some((l) => l.includes("BadLocalAliasOmit"))).toBe(true);
    expect(bypassLeaks.some((l) => l.includes("BadHeritageFlat"))).toBe(true);

    // Positive: pure alias (both namespace & named import), JsonValue-only Omit, and pure frontend UI config pass cleanly
    const goodApi = `
      import type * as Generated from "./generated/mioModel.generated";
      import type { UserProfileDto } from "./generated/mioModel.generated";
      export type { Workspace } from "./generated/mioModel.generated";
      export type UserProfile = UserProfileDto;
      export type ChatSession = Omit<Generated.ChatSession, "config"> & { config?: Record<string, unknown> | null };
      export interface LocalShellUiPrefs { themeName: string; compactMode: boolean; zoomLevel: number; }
    `;
    expect(auditHandDuplicatedMioModelDtos("api/goodApi.ts", goodApi)).toEqual([]);
  });

  it("RUNTIME DOM: ContentReveal enforces aria-hidden and inert when collapsed and clears them when visible", () => {
    const { container, rerender } = render(
      <ContentReveal visible={true} releaseWhenClosed={false}>
        <button type="button">PanelChild</button>
      </ContentReveal>,
    );
    const wrapper = container.firstElementChild as HTMLElement;
    expect(wrapper).not.toBeNull();
    expect(wrapper.getAttribute("aria-hidden")).toBe("false");
    expect(wrapper.hasAttribute("inert")).toBe(false);

    rerender(
      <ContentReveal visible={false} releaseWhenClosed={false}>
        <button type="button">PanelChild</button>
      </ContentReveal>,
    );
    expect(wrapper.getAttribute("aria-hidden")).toBe("true");
    expect(wrapper.hasAttribute("inert")).toBe(true);
  });
});
