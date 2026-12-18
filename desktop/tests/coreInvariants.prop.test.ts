import * as fc from "fast-check";
import { describe, expect, it } from "vitest";
import { DEFAULT_CONTEXT_WINDOW_TOKENS, effectiveContextWindowTokens } from "@/api/capabilities";
import { applyPartPatches } from "@/api/partPatch";
import type { ChatMessage, ChatMessagePart, PartPatch } from "@/api/types";
import { scanDesktopTurnMeta } from "@/features/chat/timeline/turnGrouping";

const roleArb = fc.constantFrom<"User" | "Assistant">("User", "Assistant");
const sourceArb = fc.constantFrom("user", "goal", "subagent", "job", "schedule", "external");
const placementArb = fc.constantFrom(undefined, "SAME_RUN", "NEW_RUN");

const msgArb: fc.Arbitrary<{ message: ChatMessage; streaming: boolean }> = fc
  .record({
    id: fc.uuid(),
    role: roleArb,
    source: sourceArb,
    receiptPlacement: placementArb,
    isSummary: fc.boolean(),
    modelId: fc.constantFrom("gpt-5", "claude-4", "gemini-2.5"),
    content: fc.string({ maxLength: 40 }),
  })
  .map((r) => {
    const parts: ChatMessagePart[] = r.isSummary
      ? [{ type: "summary", content: r.content }]
      : [{ type: "text", content: r.content }];
    const message = {
      id: r.id,
      role: r.role,
      parts,
      source: r.source,
      modelId: r.modelId,
      receiptPlacement: r.receiptPlacement,
      createdAt: 1,
      slotOrder: 0,
      versionIndex: 0,
      isSelected: true,
    } as ChatMessage;
    return { message, streaming: false };
  });

// Note: use static `it()` + `fc.assert(fc.property(...))` instead of dynamic-title `test.prop()`
// so Stryker's Vitest 5 per-test `testNamePattern` matches deterministically across dryRun and mutant runs.
describe("Desktop Core Invariants (Track 05 Property-Based fast-check)", () => {
  it("turnGrouping chunk-concatenation homomorphism & role/hidden invariants", () => {
    fc.assert(
      fc.property(
        fc.array(msgArb, { maxLength: 30 }),
        fc.constantFrom("assistant", "model", "hidden") as fc.Arbitrary<"assistant" | "model" | "hidden">,
        (items, mode) => {
          const full = scanDesktopTurnMeta(items, mode, "gpt-5");
          expect(full.meta).toHaveLength(items.length);

          for (let i = 0; i < items.length; i++) {
            const msg = items[i].message;
            const row = full.meta[i];
            const isSummary = msg.parts.some((p) => p.type === "summary");
            if (msg.role === "User" || isSummary || mode === "hidden") {
              expect(row.showAssistantHeader).toBe(false);
            }
          }

          const split = Math.floor(items.length / 2);
          const first = scanDesktopTurnMeta(items.slice(0, split), mode, "gpt-5");
          const second = scanDesktopTurnMeta(items.slice(split), mode, "gpt-5", first.endState);
          expect([...first.meta, ...second.meta]).toEqual(full.meta);
          expect(second.endState).toEqual(full.endState);
        },
      ),
    );
  });

  it("applyPartPatches covers reset, append_part, replace_part, append_text & append_thinking immutably", () => {
    fc.assert(
      fc.property(
        fc.array(fc.string({ maxLength: 24 }), { minLength: 1, maxLength: 10 }),
        fc.string({ maxLength: 20 }),
        fc.string({ maxLength: 20 }),
        (deltas, extraText, thinkingDelta) => {
          const initial: ChatMessagePart[] = [{ type: "text", content: "" }];
          const snapshotBefore = structuredClone(initial);
          const ops: PartPatch[] = [
            ...deltas.map((delta): PartPatch => ({ type: "append_text", index: 0, delta })),
            { type: "append_part", part: { type: "text", content: extraText } },
            { type: "replace_part", index: 1, part: { type: "text", content: `${extraText}!` } },
            { type: "replace_part", index: 2, part: { type: "thinking", content: thinkingDelta, createdAt: 1, finishedAt: null } },
            { type: "append_thinking", index: 2, delta: "?", finishedAt: 99 },
            { type: "append_text", index: 2, delta: "fallback-text" },
            { type: "append_thinking", index: 0, delta: "fallback-think", finishedAt: 100 },
          ];
          const result = applyPartPatches(initial, ops);
          expect(initial).toEqual(snapshotBefore);
          expect(result).not.toBe(initial);
          expect(result[0]).toEqual({ type: "text", content: deltas.join("") });
          expect(result[1]).toEqual({ type: "text", content: `${extraText}!` });
          expect(result[2]).toMatchObject({ type: "thinking", content: `${thinkingDelta}?`, finishedAt: 99 });
          expect(result[3]).toEqual({ type: "text", content: "fallback-text" });
          expect(result[4]).toMatchObject({ type: "thinking", content: "fallback-think", finishedAt: 100 });

          // Out-of-bounds replace_part is ignored safely
          const oob = applyPartPatches(result, [{ type: "replace_part", index: 99, part: { type: "text", content: "noop" } }]);
          expect(oob).toHaveLength(result.length);
          const neg = applyPartPatches(result, [{ type: "replace_part", index: -1, part: { type: "text", content: "noop" } }]);
          expect(neg).toHaveLength(result.length);

          // Reset clones op.parts immutably
          const resetParts: ChatMessagePart[] = [{ type: "text", content: "fresh" }];
          const afterReset = applyPartPatches(result, [{ type: "reset", parts: resetParts }]);
          expect(afterReset).toEqual(resetParts);
          expect(afterReset).not.toBe(resetParts);

          // append_thinking without finishedAt preserves existing finishedAt or null
          const keepFin = applyPartPatches(
            [{ type: "thinking", content: "a", createdAt: 1, finishedAt: 42 }],
            [{ type: "append_thinking", index: 0, delta: "b" }],
          );
          expect(keepFin[0]).toMatchObject({ type: "thinking", content: "ab", finishedAt: 42 });
          const fallbackNull = applyPartPatches([], [{ type: "append_thinking", index: 0, delta: "c" }]);
          expect(fallbackNull[0]).toMatchObject({ type: "thinking", content: "c", finishedAt: null });
        },
      ),
    );
  });

  it("effectiveContextWindowTokens falls back to 162K iff nominal <= 0 or missing", () => {
    fc.assert(
      fc.property(fc.option(fc.integer({ min: -100_000, max: 2_000_000 }), { nil: undefined }), (nominal) => {
        const got = effectiveContextWindowTokens(nominal);
        if (nominal !== undefined && nominal > 0) {
          expect(got).toBe(nominal);
        } else {
          expect(got).toBe(DEFAULT_CONTEXT_WINDOW_TOKENS);
        }
      }),
    );
  });
});
