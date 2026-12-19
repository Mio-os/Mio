import { afterEach, describe, expect, it, vi } from "vitest";
import type { RegexScript } from "@/api/configTypes";
import { applyPartPatches } from "@/api/partPatch";
import type { ChatMessagePart, PartPatch } from "@/api/types";
import {
  applyDisplayRegex,
  computeReorderedRegexScripts,
  DISPLAY_REGEX_SLOW_THRESHOLD_MS,
  displayScriptApplies,
  isDisplayRegexQuarantined,
  parseDisplayRegex,
  resetDisplayRegexQuarantine,
  selectActiveDisplayRegexScripts,
  sortDisplayRegexScripts,
  transformDisplayMessageParts,
  UNGROUPED_REGEX_GROUP_ID,
} from "@/shared/utils/displayRegex";

function makeScript(
  overrides: Partial<RegexScript> & Pick<RegexScript, "id" | "findRegex">,
): RegexScript {
  return {
    name: overrides.id,
    ownerAssistantId: null,
    groupId: null,
    scope: "GLOBAL",
    replaceString: "",
    trimStrings: [],
    placement: ["AI_OUTPUT"],
    disabled: false,
    minDepth: null,
    maxDepth: null,
    sortOrder: 0,
    ...overrides,
  };
}

afterEach(() => {
  vi.restoreAllMocks();
  resetDisplayRegexQuarantine();
});

describe("Wave 11 Mutation Killers: applyPartPatches (100% mutation coverage)", () => {
  it("append_part appends exact part at tail without mutating input array", () => {
    const first: ChatMessagePart = { type: "text", content: "head" };
    const initial: ChatMessagePart[] = [first];
    const appended: ChatMessagePart = { type: "image", url: "https://example.com/1.png" };

    const result = applyPartPatches(initial, [{ type: "append_part", part: appended }]);

    expect(result).toEqual([first, appended]);
    expect(result).not.toBe(initial);
    expect(result[0]).toBe(first);
    expect(result[1]).toBe(appended);
    expect(initial).toEqual([first]);
    expect(initial).toHaveLength(1);
  });

  it("replace_part handles index === 0, in-bounds, index === length append, negative and out-of-bounds no-ops", () => {
    const p0: ChatMessagePart = { type: "text", content: "first" };
    const p1: ChatMessagePart = { type: "text", content: "second" };
    const initial: ChatMessagePart[] = [p0, p1];

    // index === 0 replaces first element in place without touching sibling or input
    const replacedZero = applyPartPatches(initial, [
      { type: "replace_part", index: 0, part: { type: "text", content: "replaced-0" } },
    ]);
    expect(replacedZero).toEqual([{ type: "text", content: "replaced-0" }, p1]);
    expect(replacedZero[1]).toBe(p1);
    expect(initial[0]).toBe(p0);

    // index === -1 is a strict no-op (must NOT assign expando property "-1")
    const neg = applyPartPatches(initial, [
      { type: "replace_part", index: -1, part: { type: "text", content: "bad-neg" } },
    ]);
    expect(neg).toEqual(initial);
    expect(Object.keys(neg)).toEqual(["0", "1"]);
    expect("-1" in neg).toBe(false);

    // index === next.length appends at tail (matches Rust mio-model PartPatch::apply)
    const atEnd = applyPartPatches(initial, [
      { type: "replace_part", index: 2, part: { type: "text", content: "tail" } },
    ]);
    expect(atEnd).toEqual([p0, p1, { type: "text", content: "tail" }]);

    // index > next.length is a strict no-op (must NOT create sparse array hole)
    const beyondEnd = applyPartPatches(initial, [
      { type: "replace_part", index: 3, part: { type: "text", content: "oob" } },
    ]);
    expect(beyondEnd).toEqual(initial);
    expect(beyondEnd).toHaveLength(2);
    expect(3 in beyondEnd).toBe(false);
  });

  it("reset clones parts immutably and discards prior elements", () => {
    const initial: ChatMessagePart[] = [{ type: "text", content: "old" }];
    const resetParts: ChatMessagePart[] = [{ type: "text", content: "fresh" }];

    const result = applyPartPatches(initial, [
      { type: "reset", parts: resetParts },
      { type: "append_part", part: { type: "text", content: "after-reset" } },
    ]);

    expect(result).toEqual([
      { type: "text", content: "fresh" },
      { type: "text", content: "after-reset" },
    ]);
    expect(resetParts).toEqual([{ type: "text", content: "fresh" }]);
    expect(initial).toEqual([{ type: "text", content: "old" }]);
  });

  it("append_text updates matching text part immutably and falls back to pushing when type mismatches or index missing", () => {
    const txt: ChatMessagePart = { type: "text", content: "hi" };
    const think: ChatMessagePart = {
      type: "thinking",
      content: "hmm",
      createdAt: 10,
      finishedAt: null,
    };
    const initial: ChatMessagePart[] = [txt, think];

    const ops: PartPatch[] = [
      { type: "append_text", index: 0, delta: " there" },
      { type: "append_text", index: 1, delta: "mismatch-push" },
      { type: "append_text", index: 99, delta: "oob-push" },
    ];
    const result = applyPartPatches(initial, ops);

    expect(result).toEqual([
      { type: "text", content: "hi there" },
      think,
      { type: "text", content: "mismatch-push" },
      { type: "text", content: "oob-push" },
    ]);
    expect(txt.content).toBe("hi");
    expect(result[1]).toBe(think);
  });

  it("append_thinking updates thinking part finishedAt/content immutably and falls back with Date.now()", () => {
    vi.spyOn(Date, "now").mockReturnValue(7777);

    const thinkWithFin: ChatMessagePart = {
      type: "thinking",
      content: "a",
      createdAt: 100,
      finishedAt: 500,
    };
    const thinkNoFin: ChatMessagePart = {
      type: "thinking",
      content: "b",
      createdAt: 200,
    };
    const textPart: ChatMessagePart = { type: "text", content: "plain" };

    const result = applyPartPatches([thinkWithFin, thinkNoFin, textPart], [
      { type: "append_thinking", index: 0, delta: "1" },
      { type: "append_thinking", index: 0, delta: "2", finishedAt: 900 },
      { type: "append_thinking", index: 1, delta: "3" },
      { type: "append_thinking", index: 2, delta: "fallback-1", finishedAt: 888 },
      { type: "append_thinking", index: 50, delta: "fallback-2" },
    ]);

    expect(result).toEqual([
      { type: "thinking", content: "a12", createdAt: 100, finishedAt: 900 },
      { type: "thinking", content: "b3", createdAt: 200, finishedAt: null },
      textPart,
      { type: "thinking", content: "fallback-1", createdAt: 7777, finishedAt: 888 },
      { type: "thinking", content: "fallback-2", createdAt: 7777, finishedAt: null },
    ]);
    expect(thinkWithFin.content).toBe("a");
    expect(thinkWithFin.finishedAt).toBe(500);
  });
});

describe("Wave 11 Mutation Killers: displayRegex circuit breaker, quarantine & reset", () => {
  it("resetDisplayRegexQuarantine clears both quarantined set and consecutive slow streaks", () => {
    vi.spyOn(console, "warn").mockImplementation(() => {});

    const singleSlow = makeScript({
      id: "reset-single",
      findRegex: "/alpha/g",
      replaceString: "ALPHA",
    });
    let now = 0;
    vi.spyOn(performance, "now").mockImplementation(() => {
      const v = now;
      now += 60;
      return v;
    });
    expect(applyDisplayRegex("alpha", [singleSlow], "AI_OUTPUT", 0)).toBe("alpha");
    expect(isDisplayRegexQuarantined(singleSlow)).toBe(true);

    resetDisplayRegexQuarantine();
    expect(isDisplayRegexQuarantined(singleSlow)).toBe(false);

    vi.spyOn(performance, "now").mockReturnValue(0);
    expect(applyDisplayRegex("alpha", [singleSlow], "AI_OUTPUT", 0)).toBe("ALPHA");

    // Verify slowRunStreaks is also cleared: 2 slow runs -> reset -> 2 slow runs must NOT quarantine yet
    const streakScript = makeScript({
      id: "reset-streak",
      findRegex: "/beta/g",
      replaceString: "BETA",
    });
    let t = 0;
    vi.spyOn(performance, "now").mockImplementation(() => {
      const v = t;
      t += 20;
      return v;
    });
    expect(applyDisplayRegex("beta", [streakScript], "AI_OUTPUT", 0)).toBe("BETA");
    expect(applyDisplayRegex("beta", [streakScript], "AI_OUTPUT", 0)).toBe("BETA");
    expect(isDisplayRegexQuarantined(streakScript)).toBe(false);

    resetDisplayRegexQuarantine();
    expect(applyDisplayRegex("beta", [streakScript], "AI_OUTPUT", 0)).toBe("BETA");
    expect(applyDisplayRegex("beta", [streakScript], "AI_OUTPUT", 0)).toBe("BETA");
    expect(isDisplayRegexQuarantined(streakScript)).toBe(false);

    // 3rd consecutive slow run after reset now quarantines
    expect(applyDisplayRegex("beta", [streakScript], "AI_OUTPUT", 0)).toBe("beta");
    expect(isDisplayRegexQuarantined(streakScript)).toBe(true);
  });

  it("enforces exact timing boundaries (>50ms single, >16ms consecutive), fast-run streak reset, and warning messages", () => {
    const warnSpy = vi.spyOn(console, "warn").mockImplementation(() => {});

    // Exact 50ms boundary must NOT single-shot quarantine (only > 50ms does)
    const boundary50 = makeScript({
      id: "exact-50",
      name: "边界50",
      findRegex: "/hit/g",
      replaceString: "OK",
    });
    let t50 = 0;
    vi.spyOn(performance, "now").mockImplementation(() => {
      const v = t50;
      t50 += DISPLAY_REGEX_SLOW_THRESHOLD_MS;
      return v;
    });
    expect(applyDisplayRegex("hit", [boundary50], "AI_OUTPUT", 0)).toBe("OK");
    expect(isDisplayRegexQuarantined(boundary50)).toBe(false);
    expect(warnSpy).not.toHaveBeenCalled();

    // Exact 16ms boundary repeated 4 times must NEVER quarantine (only > 16ms increments streak)
    const boundary16 = makeScript({
      id: "exact-16",
      findRegex: "/hit/g",
      replaceString: "OK",
    });
    let t16 = 0;
    vi.spyOn(performance, "now").mockImplementation(() => {
      const v = t16;
      t16 += 16;
      return v;
    });
    for (let i = 0; i < 4; i++) {
      expect(applyDisplayRegex("hit", [boundary16], "AI_OUTPUT", 0)).toBe("OK");
    }
    expect(isDisplayRegexQuarantined(boundary16)).toBe(false);

    // Fast run between slow runs resets consecutive streak back to 0
    const interleaved = makeScript({
      id: "interleaved-streak",
      findRegex: "/hit/g",
      replaceString: "OK",
    });
    const deltas = [20, 20, 5, 20, 20];
    let idx = 0;
    let clock = 0;
    let isEnd = false;
    vi.spyOn(performance, "now").mockImplementation(() => {
      if (isEnd) {
        clock += deltas[idx++];
      }
      isEnd = !isEnd;
      return clock;
    });
    for (let i = 0; i < deltas.length; i++) {
      expect(applyDisplayRegex("hit", [interleaved], "AI_OUTPUT", 0)).toBe("OK");
      expect(isDisplayRegexQuarantined(interleaved)).toBe(false);
    }

    // Exact warning text for named script (single slow) & unnamed fallback to id (consecutive slow)
    const namedSlow = makeScript({
      id: "warn-named",
      name: "慢规则名",
      findRegex: "/a/g",
      replaceString: "b",
    });
    let tw1 = 0;
    vi.spyOn(performance, "now").mockImplementation(() => {
      const v = tw1;
      tw1 += 60.5;
      return v;
    });
    expect(applyDisplayRegex("a", [namedSlow], "AI_OUTPUT", 0)).toBe("a");
    expect(warnSpy).toHaveBeenLastCalledWith(
      "[displayRegex] 规则「慢规则名」(warn-named)单次耗时 60.5ms 超过 50ms 阈值，已在本会话内熔断隔离",
    );

    const unnamedStreak = makeScript({
      id: "warn-fallback-id",
      name: "",
      findRegex: "/a/g",
      replaceString: "b",
    });
    let tw2 = 0;
    vi.spyOn(performance, "now").mockImplementation(() => {
      const v = tw2;
      tw2 += 20.5;
      return v;
    });
    applyDisplayRegex("a", [unnamedStreak], "AI_OUTPUT", 0);
    applyDisplayRegex("a", [unnamedStreak], "AI_OUTPUT", 0);
    applyDisplayRegex("a", [unnamedStreak], "AI_OUTPUT", 0);
    expect(warnSpy).toHaveBeenLastCalledWith(
      "[displayRegex] 规则「warn-fallback-id」(warn-fallback-id)连续 3 次耗时超过 16ms（最近 20.5ms），已在本会话内熔断隔离",
    );
  });

  it("evicts oldest quarantined script at MAX_QUARANTINED_SCRIPTS (256) and clears its slowRunStreaks entry", () => {
    vi.spyOn(console, "warn").mockImplementation(() => {});

    // Quarantine q-0 via 3 consecutive slow runs so slowRunStreaks has an entry before quarantine
    const q0 = makeScript({ id: "q-0", findRegex: "/q0/g", replaceString: "Q0" });
    let tStreak = 0;
    vi.spyOn(performance, "now").mockImplementation(() => {
      const v = tStreak;
      tStreak += 20;
      return v;
    });
    applyDisplayRegex("q0", [q0], "AI_OUTPUT", 0);
    applyDisplayRegex("q0", [q0], "AI_OUTPUT", 0);
    applyDisplayRegex("q0", [q0], "AI_OUTPUT", 0);
    expect(isDisplayRegexQuarantined(q0)).toBe(true);

    // Fill slots 1..255 (total 256 quarantined scripts): q-0 must STILL be quarantined
    let tSingle = 0;
    vi.spyOn(performance, "now").mockImplementation(() => {
      const v = tSingle;
      tSingle += 60;
      return v;
    });
    const others: RegexScript[] = [];
    for (let i = 1; i < 256; i++) {
      const s = makeScript({ id: `q-${i}`, findRegex: `/q${i}/g`, replaceString: "X" });
      others.push(s);
      applyDisplayRegex(`q${i}`, [s], "AI_OUTPUT", 0);
    }
    expect(isDisplayRegexQuarantined(q0)).toBe(true);
    expect(isDisplayRegexQuarantined(others[0])).toBe(true);
    expect(isDisplayRegexQuarantined(others[254])).toBe(true);

    // 257th quarantined script evicts oldest (q-0), keeps q-1 and q-256
    const q256 = makeScript({ id: "q-256", findRegex: "/q256/g", replaceString: "X" });
    applyDisplayRegex("q256", [q256], "AI_OUTPUT", 0);
    expect(isDisplayRegexQuarantined(q0)).toBe(false);
    expect(isDisplayRegexQuarantined(others[0])).toBe(true);
    expect(isDisplayRegexQuarantined(q256)).toBe(true);

    // Re-running evicted q-0 once at 20ms must NOT immediately re-quarantine (slowRunStreaks was deleted)
    let tAfterEvict = 0;
    vi.spyOn(performance, "now").mockImplementation(() => {
      const v = tAfterEvict;
      tAfterEvict += 20;
      return v;
    });
    expect(applyDisplayRegex("q0", [q0], "AI_OUTPUT", 0)).toBe("Q0");
    expect(isDisplayRegexQuarantined(q0)).toBe(false);
  });
});

describe("Wave 11 Mutation Killers: sorting, selection, parsing & cache eviction", () => {
  it("sortDisplayRegexScripts orders positive sortOrders, missing sortOrder, tie-breaks by id, and preserves stability on equal ids", () => {
    // Already-ascending positive sortOrders (kills `(a.sortOrder && 0) - ...` mutant)
    const ordered = [
      makeScript({ id: "z", findRegex: "a", sortOrder: 1 }),
      makeScript({ id: "a", findRegex: "b", sortOrder: 2 }),
      makeScript({ id: "m", findRegex: "c", sortOrder: 5 }),
    ];
    expect(sortDisplayRegexScripts(ordered).map((s) => s.id)).toEqual(["z", "a", "m"]);

    // Equal sortOrder tie-breaks ascending by id
    const tied = [
      makeScript({ id: "charlie", findRegex: "c", sortOrder: 3 }),
      makeScript({ id: "alpha", findRegex: "a", sortOrder: 3 }),
      makeScript({ id: "bravo", findRegex: "b", sortOrder: 3 }),
    ];
    expect(sortDisplayRegexScripts(tied).map((s) => s.id)).toEqual(["alpha", "bravo", "charlie"]);

    // Equal id preserves relative stability (kills `a <= b ? -1` in compareIds)
    const dupIds = [
      makeScript({ id: "b", name: "b1", findRegex: "x", sortOrder: 0 }),
      makeScript({ id: "a", name: "first", findRegex: "x", sortOrder: 0 }),
      makeScript({ id: "a", name: "second", findRegex: "x", sortOrder: 0 }),
    ];
    expect(sortDisplayRegexScripts(dupIds).map((s) => s.name)).toEqual(["first", "second", "b1"]);

    // Missing sortOrder defaults to 0
    const withUndefined = [
      makeScript({ id: "pos", findRegex: "x", sortOrder: 1 }),
      makeScript({ id: "undef", findRegex: "x", sortOrder: undefined as unknown as number }),
      makeScript({ id: "neg", findRegex: "x", sortOrder: -1 }),
    ];
    expect(sortDisplayRegexScripts(withUndefined).map((s) => s.id)).toEqual(["neg", "undef", "pos"]);
  });

  it("selectActiveDisplayRegexScripts handles assistant ownership, whitespace trimming, null regexGroupIds, and deduplication", () => {
    const ownedA = makeScript({
      id: "own-a",
      ownerAssistantId: "  asst-1  ",
      groupId: "g1",
      findRegex: "a",
      sortOrder: 1,
    });
    const ownedB = makeScript({
      id: "own-b",
      ownerAssistantId: "asst-2",
      findRegex: "b",
      sortOrder: 2,
    });
    const whitespaceOwner = makeScript({
      id: "ws-own",
      ownerAssistantId: "   ",
      groupId: "   ",
      findRegex: "w",
      sortOrder: 3,
    });
    const trimmedGroup = makeScript({
      id: "grp-trim",
      groupId: "  g1  ",
      findRegex: "g",
      sortOrder: 4,
    });
    const strykerSentinel = makeScript({
      id: "sentinel",
      groupId: "Stryker was here",
      findRegex: "s",
      sortOrder: 5,
    });
    const all = [ownedA, ownedB, whitespaceOwner, trimmedGroup, strykerSentinel, trimmedGroup];

    // Undefined/null regexGroupIds must default to empty (never select sentinel group)
    expect(
      selectActiveDisplayRegexScripts(all, {
        regexEnabled: true,
        regexGroupIds: undefined,
        assistantId: null,
      }),
    ).toEqual([]);

    // Whitespace assistantId does NOT match whitespace ownerAssistantId
    expect(
      selectActiveDisplayRegexScripts(all, {
        regexEnabled: true,
        regexGroupIds: [],
        assistantId: "   ",
      }),
    ).toEqual([]);

    // Matching assistantId (with surrounding whitespace) selects ownedA only; skips ownedB
    expect(
      selectActiveDisplayRegexScripts(all, {
        regexEnabled: true,
        regexGroupIds: [],
        assistantId: "  asst-1 ",
      }).map((s) => s.id),
    ).toEqual(["own-a"]);

    // Owned script with groupId "g1" is NOT selected merely because group "g1" is active when assistantId mismatches
    expect(
      selectActiveDisplayRegexScripts(all, {
        regexEnabled: true,
        regexGroupIds: ["  g1  "],
        assistantId: "asst-other",
      }).map((s) => s.id),
    ).toEqual(["grp-trim"]);

    // Duplicate script IDs are deduplicated; whitespace owner+group treated as ungrouped
    expect(
      selectActiveDisplayRegexScripts([trimmedGroup, trimmedGroup, whitespaceOwner], {
        regexEnabled: true,
        regexGroupIds: ["g1", UNGROUPED_REGEX_GROUP_ID],
      }).map((s) => s.id),
    ).toEqual(["ws-own", "grp-trim"]);
  });

  it("parseDisplayRegex parses literals, bare patterns, rejects invalid flags/empty body, caches hits, and evicts at 256", () => {
    // Empty and whitespace-only return null
    expect(parseDisplayRegex("")).toBeNull();
    expect(parseDisplayRegex("   \t\n  ")).toBeNull();

    // Bare patterns compile and match (including embedded slash not at index 0, and single leading slash)
    const bare = parseDisplayRegex("bare-word");
    expect(bare).toBeInstanceOf(RegExp);
    expect(bare?.test("bare-word")).toBe(true);
    expect(parseDisplayRegex("bare-word")).toBe(bare);

    const midSlash = parseDisplayRegex("a/g");
    expect(midSlash).toBeInstanceOf(RegExp);
    expect(midSlash?.test("a/g")).toBe(true);

    const leadingSlashOnly = parseDisplayRegex("/onlyletters");
    expect(leadingSlashOnly).toBeInstanceOf(RegExp);
    expect(leadingSlashOnly?.test("/onlyletters")).toBe(true);

    // Slash literal whose suffix is NOT purely ASCII letters falls back to bare regex
    const nonAlphaSuffix1 = parseDisplayRegex("/a/1g");
    expect(nonAlphaSuffix1).toBeInstanceOf(RegExp);
    expect(nonAlphaSuffix1?.test("/a/1g")).toBe(true);

    const nonAlphaSuffix2 = parseDisplayRegex("/a/g1");
    expect(nonAlphaSuffix2).toBeInstanceOf(RegExp);
    expect(nonAlphaSuffix2?.test("/a/g1")).toBe(true);

    // Empty body slash literal returns null
    expect(parseDisplayRegex("//g")).toBeNull();

    // Valid JS flags not in allowlist ("y", "d") MUST be rejected (return null)
    expect(parseDisplayRegex("/foo/y")).toBeNull();
    expect(parseDisplayRegex("/foo/d")).toBeNull();
    expect(parseDisplayRegex("/foo/gg")).toBeNull();

    // Malformed regex inside valid slash literal returns null
    expect(parseDisplayRegex("/[unclosed/g")).toBeNull();

    // All 5 allowed flags compile and hit compiledCache by reference
    const allFlags = parseDisplayRegex("/cache-literal-hit/gimsu");
    expect(allFlags).toBeInstanceOf(RegExp);
    expect(allFlags?.flags).toBe("gimsu");
    expect(parseDisplayRegex("/cache-literal-hit/gimsu")).toBe(allFlags);

    // FIFO cache eviction at exact MAX_COMPILED_CACHE = 256
    const keys: string[] = [];
    const compiled: (RegExp | null)[] = [];
    for (let i = 0; i < 256; i++) {
      const k = `/evict-slot-${i}/g`;
      keys.push(k);
      compiled.push(parseDisplayRegex(k));
    }
    // All 256 entries must still be cached before 257th insert
    expect(parseDisplayRegex(keys[0])).toBe(compiled[0]);
    expect(parseDisplayRegex(keys[255])).toBe(compiled[255]);

    // 257th entry evicts keys[0] while keeping keys[1]
    parseDisplayRegex("/evict-slot-256/g");
    expect(parseDisplayRegex(keys[1])).toBe(compiled[1]);
    expect(parseDisplayRegex(keys[0])).not.toBe(compiled[0]);
  });
});

describe("Wave 11 Mutation Killers: depth filters, replacements, size limits, parts & reorder", () => {
  it("displayScriptApplies enforces disabled, placement, minDepth and maxDepth exact boundaries", () => {
    const base = makeScript({ id: "d1", findRegex: "x", placement: ["AI_OUTPUT"] });

    expect(displayScriptApplies({ ...base, disabled: true }, "AI_OUTPUT", 0)).toBe(false);
    expect(displayScriptApplies(base, "USER_INPUT", 0)).toBe(false);

    // minDepth boundaries: depth < minDepth false, depth === minDepth true, minDepth=0 rejects depth=-1
    expect(displayScriptApplies({ ...base, minDepth: 2 }, "AI_OUTPUT", 1)).toBe(false);
    expect(displayScriptApplies({ ...base, minDepth: 2 }, "AI_OUTPUT", 2)).toBe(true);
    expect(displayScriptApplies({ ...base, minDepth: 0 }, "AI_OUTPUT", -1)).toBe(false);
    // negative or null minDepth means no lower bound
    expect(displayScriptApplies({ ...base, minDepth: -1 }, "AI_OUTPUT", -2)).toBe(true);
    expect(displayScriptApplies({ ...base, minDepth: null }, "AI_OUTPUT", -1)).toBe(true);

    // maxDepth boundaries: depth === maxDepth true, depth > maxDepth false, maxDepth=0 rejects depth=1
    expect(displayScriptApplies({ ...base, maxDepth: 1 }, "AI_OUTPUT", 1)).toBe(true);
    expect(displayScriptApplies({ ...base, maxDepth: 1 }, "AI_OUTPUT", 2)).toBe(false);
    expect(displayScriptApplies({ ...base, maxDepth: 0 }, "AI_OUTPUT", 0)).toBe(true);
    expect(displayScriptApplies({ ...base, maxDepth: 0 }, "AI_OUTPUT", 1)).toBe(false);
    // negative maxDepth means no upper bound
    expect(displayScriptApplies({ ...base, maxDepth: -1 }, "AI_OUTPUT", 10)).toBe(true);
  });

  it("buildReplacement handles $0, out-of-range $N, missing/named groups, {{MATCH}}, undefined trimStrings & runtime throw recovery", () => {
    // Unnamed regex: matchArgs = ["foo", "foo", 7, "prefix foo suffix"] -> captureLimit = 2
    const unnamed = makeScript({
      id: "rep-unnamed",
      findRegex: "/(foo)/g",
      replaceString: "$0|$1|$2|$3|$<missing>|{{MATCH}}",
      trimStrings: undefined as unknown as string[],
    });
    expect(applyDisplayRegex("prefix foo suffix", [unnamed], "AI_OUTPUT", 0)).toBe(
      "prefix foo|foo||||foo suffix",
    );

    // Named regex: matchArgs = ["foo", "foo", 7, "prefix foo suffix", { w: "foo" }] -> captureLimit = 2
    const named = makeScript({
      id: "rep-named",
      findRegex: "/(?<w>foo)/g",
      replaceString: "$0|$1|$2|$3|$<w>|$<nope>",
      trimStrings: ["", "NOPE"],
    });
    expect(applyDisplayRegex("prefix foo suffix", [named], "AI_OUTPUT", 0)).toBe(
      "prefix foo|foo|||foo| suffix",
    );

    // Empty capture group produces empty string
    const emptyCap = makeScript({
      id: "rep-empty-cap",
      findRegex: "/(a?)(b)/g",
      replaceString: "[$1][$2]",
      trimStrings: ["x"],
    });
    expect(applyDisplayRegex("b", [emptyCap], "AI_OUTPUT", 0)).toBe("[][b]");

    // Missing replaceString defaults to ""
    const nullTemplate = makeScript({
      id: "rep-null-template",
      findRegex: "/secret/g",
      replaceString: undefined as unknown as string,
    });
    expect(applyDisplayRegex("my secret word", [nullTemplate], "AI_OUTPUT", 0)).toBe("my  word");

    // Empty text short-circuits without running catch-all /.*/g rule
    const catchAll = makeScript({ id: "catch-all", findRegex: "/.*/g", replaceString: "INJECTED" });
    expect(applyDisplayRegex("", [catchAll], "AI_OUTPUT", 0)).toBe("");

    // Invalid regex short-circuits before calling performance.now()
    const perfSpy = vi.spyOn(performance, "now");
    const badRx = makeScript({ id: "bad-rx", findRegex: "/[bad/g", replaceString: "X" });
    expect(applyDisplayRegex("hello", [badRx], "AI_OUTPUT", 0)).toBe("hello");
    expect(perfSpy).not.toHaveBeenCalled();

    // Runtime exception inside replace (non-iterable dirty trimStrings) is caught and skipped cleanly
    const throwingScript = makeScript({
      id: "throw-1",
      findRegex: "/(ok)/g",
      replaceString: "$1",
      trimStrings: { length: 1 } as unknown as string[],
      sortOrder: 0,
    });
    const survivor = makeScript({
      id: "ok-2",
      findRegex: "/ok/g",
      replaceString: "SURVIVED",
      sortOrder: 1,
    });
    expect(applyDisplayRegex("ok", [throwingScript, survivor], "AI_OUTPUT", 0)).toBe("SURVIVED");
  });

  it("applyDisplayRegex enforces exact MAX_INPUT_CHARS (256_000) and MAX_OUTPUT_CHARS (512_000) boundaries", () => {
    const markerRule = makeScript({ id: "max-in", findRegex: "/XYZ/g", replaceString: "OK" });

    // Exactly 256_000 chars IS processed
    const exactMaxIn = `${"a".repeat(255_997)}XYZ`;
    expect(exactMaxIn).toHaveLength(256_000);
    expect(applyDisplayRegex(exactMaxIn, [markerRule], "AI_OUTPUT", 0).endsWith("OK")).toBe(true);

    // 256_001 chars is skipped (loop breaks)
    const overMaxIn = `${"a".repeat(255_998)}XYZ`;
    expect(overMaxIn).toHaveLength(256_001);
    expect(applyDisplayRegex(overMaxIn, [markerRule], "AI_OUTPUT", 0).endsWith("XYZ")).toBe(true);

    // Exactly 512_000 output chars IS accepted
    const exactOutRule = makeScript({
      id: "max-out-ok",
      findRegex: "/X/g",
      replaceString: "b".repeat(512_000),
    });
    expect(applyDisplayRegex("X", [exactOutRule], "AI_OUTPUT", 0)).toHaveLength(512_000);

    // 512_001 output chars is rejected (kept as "X")
    const overOutRule = makeScript({
      id: "max-out-over",
      findRegex: "/X/g",
      replaceString: "b".repeat(512_001),
    });
    expect(applyDisplayRegex("X", [overOutRule], "AI_OUTPUT", 0)).toBe("X");
  });

  it("transformDisplayMessageParts preserves identity on no-op, handles thinking-only changes, and ignores non-text/non-thinking parts", () => {
    const aiRule = makeScript({ id: "t-ai", findRegex: "/foo/g", replaceString: "BAR", placement: ["AI_OUTPUT"] });
    const thinkRule = makeScript({
      id: "t-think",
      findRegex: "/raw/g",
      replaceString: "CLEAN",
      placement: ["REASONING"],
    });

    // Empty scripts or empty parts return original array reference
    const sampleParts: ChatMessagePart[] = [{ type: "text", content: "foo" }];
    expect(transformDisplayMessageParts("Assistant", sampleParts, 0, [])).toBe(sampleParts);
    const emptyParts: ChatMessagePart[] = [];
    expect(transformDisplayMessageParts("Assistant", emptyParts, 0, [aiRule])).toBe(emptyParts);

    // Non-matching text, thinking, and summary parts return exact original array & item references
    const summaryPart: ChatMessagePart = {
      type: "summary",
      content: "raw summary",
      foldedFromId: "m1",
      foldedToId: "m2",
      createdAt: 1,
    };
    const unchangedParts: ChatMessagePart[] = [
      { type: "text", content: "untouched" },
      { type: "thinking", content: "untouched", createdAt: 1, finishedAt: null },
      summaryPart,
    ];
    const unchangedOut = transformDisplayMessageParts(
      "Assistant",
      unchangedParts,
      0,
      [aiRule, thinkRule],
    );
    expect(unchangedOut).toBe(unchangedParts);
    expect(unchangedOut[2]).toBe(summaryPart);

    // Thinking-only change MUST return new array (kills `changed = false` in thinking branch)
    const thinkingOnly: ChatMessagePart[] = [
      { type: "thinking", content: "raw idea", createdAt: 1, finishedAt: null },
    ];
    const thinkingOut = transformDisplayMessageParts("Assistant", thinkingOnly, 0, [thinkRule]);
    expect(thinkingOut).not.toBe(thinkingOnly);
    expect(thinkingOut[0]).toMatchObject({ type: "thinking", content: "CLEAN idea" });

    // Mixed array keeps unchanged text part by reference while cloning changed part
    const mixed: ChatMessagePart[] = [
      { type: "text", content: "keep-ref" },
      { type: "text", content: "foo" },
    ];
    const mixedOut = transformDisplayMessageParts("Assistant", mixed, 0, [aiRule]);
    expect(mixedOut).not.toBe(mixed);
    expect(mixedOut[0]).toBe(mixed[0]);
    expect(mixedOut[1]).toEqual({ type: "text", content: "BAR" });
  });

  it("computeReorderedRegexScripts handles bounds, missing IDs, moving index 0 down, multi-item swap, and unchanged sortOrder preservation", () => {
    const a = makeScript({ id: "a", findRegex: "a", sortOrder: 0 });
    const b = makeScript({ id: "b", findRegex: "b", sortOrder: 1 });
    const c = makeScript({ id: "c", findRegex: "c", sortOrder: 2 });

    // scriptId missing from visibleIds (with delta +1 so visTarget=0 is in bounds -> specifically tests visIdx < 0)
    expect(computeReorderedRegexScripts([a, b, c], ["a", "b", "c"], "missing", 1)).toBeNull();
    // Moving first visible item up (visTarget < 0)
    expect(computeReorderedRegexScripts([a, b, c], ["a", "b", "c"], "a", -1)).toBeNull();
    // Moving last visible item down (visTarget === visibleIds.length)
    expect(computeReorderedRegexScripts([a, b, c], ["a", "b", "c"], "c", 1)).toBeNull();

    // Missing scriptId in allScripts (idxA < 0, idxB >= 0)
    expect(computeReorderedRegexScripts([b], ["ghost-a", "b"], "ghost-a", 1)).toBeNull();
    // Missing neighborId in allScripts (idxA >= 0, idxB < 0)
    expect(computeReorderedRegexScripts([a], ["a", "ghost-b"], "a", 1)).toBeNull();

    // Moving index 0 down succeeds (kills `visIdx <= 0` and `idxA <= 0`)
    const moveFirstDown = computeReorderedRegexScripts([a, b, c], ["a", "b", "c"], "a", 1);
    expect(moveFirstDown?.nextAll.map((s) => [s.id, s.sortOrder])).toEqual([
      ["b", 0],
      ["a", 1],
      ["c", 2],
    ]);
    expect(moveFirstDown?.nextAll[2]).toBe(c);
    expect(moveFirstDown?.changed.map((s) => s.id)).toEqual(["b", "a"]);

    // Moving middle item ("b") down swaps with "c" (idx 2, NOT idx 0!) and preserves untouched "a" reference
    const moveMiddleDown = computeReorderedRegexScripts([a, b, c], ["a", "b", "c"], "b", 1);
    expect(moveMiddleDown?.nextAll.map((s) => [s.id, s.sortOrder])).toEqual([
      ["a", 0],
      ["c", 1],
      ["b", 2],
    ]);
    expect(moveMiddleDown?.nextAll[0]).toBe(a);
    expect(moveMiddleDown?.changed.map((s) => s.id)).toEqual(["c", "b"]);
  });
});
