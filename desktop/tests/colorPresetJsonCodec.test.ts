import { describe, expect, it } from "vitest";
import { COLOR_SCHEME_48_KEYS } from "../src/designsystem/core/colorCatalog";
import { parseExternalColorPresetJson } from "../src/designsystem/color/colorPresetJsonCodec";
import { generateM3ColorScheme48 } from "../src/designsystem/color/m3Generator";
import { THEME_PRESETS } from "../src/designsystem/color/presets";

function makeValidSeedJson(overrides: Record<string, unknown> = {}): string {
  return JSON.stringify({
    schemaVersion: "mio.color.preset.v1",
    id: "ocean_breeze",
    name: "海盐青岚",
    mode: "seed",
    colorMode: "one",
    spec: "spec2025",
    variant: "expressive",
    seeds: ["#2E7D5B"],
    contrastLevel: 0.25,
    ...overrides,
  });
}

function makeValidFrozenJson(overrides: Record<string, unknown> = {}): string {
  return JSON.stringify({
    schemaVersion: "mio.color.preset.v1",
    id: "frozen_claude_copy",
    name: "冻结陶土",
    mode: "frozen",
    light: { ...THEME_PRESETS.claude.lightScheme },
    dark: { ...THEME_PRESETS.claude.darkScheme },
    ...overrides,
  });
}

describe("Wave 1 T5 / T7 / T8 / T9 / T10: L1 外部配色预设 JSON 编解码唯一咽喉 (mio.color.preset.v1)", () => {
  it("T5: 合法 seed 模式（1/2/3 种子 + Spec2021/2025/2026/Fusion）与 frozen 模式解析成功且烘焙 48 槽与 L1 MCU 同源", () => {
    // 1-seed Spec2025
    const r1 = parseExternalColorPresetJson(makeValidSeedJson());
    expect(r1.ok).toBe(true);
    if (r1.ok) {
      expect(r1.theme.id).toBe("ocean_breeze");
      expect(r1.theme.name).toBe("海盐青岚");
      expect(r1.theme.colorMode).toBe("one");
      expect(r1.theme.spec).toBe("spec2025");
      expect(r1.theme.variant).toBe("expressive");
      expect(r1.theme.seeds).toEqual(["#2E7D5B"]);
      expect(r1.theme.contrastLevel).toBe(0.25);
      expect(r1.theme.lightScheme).toEqual(
        generateM3ColorScheme48({
          colorMode: "one", spec: "spec2025", variant: "expressive",
          seeds: ["#2E7D5B"], contrastLevel: 0.25, isDark: false,
        }),
      );
      expect(r1.theme.darkScheme).toEqual(
        generateM3ColorScheme48({
          colorMode: "one", spec: "spec2025", variant: "expressive",
          seeds: ["#2E7D5B"], contrastLevel: 0.25, isDark: true,
        }),
      );
    }

    // 2-seed Spec2026 (SchemeCmf)
    const r2 = parseExternalColorPresetJson(
      makeValidSeedJson({
        id: "cmf_dual",
        colorMode: "two",
        spec: "spec2026",
        variant: "tonal_spot",
        seeds: ["#6750a4", "#e4906e"],
        contrastLevel: 0,
      }),
    );
    expect(r2.ok).toBe(true);
    if (r2.ok) {
      expect(r2.theme.seeds).toEqual(["#6750A4", "#E4906E"]);
      expect(r2.theme.lightScheme).toEqual(
        generateM3ColorScheme48({
          colorMode: "two", spec: "spec2026", variant: "tonal_spot",
          seeds: ["#6750A4", "#E4906E"], contrastLevel: 0, isDark: false,
        }),
      );
    }

    // 3-seed Fusion
    const r3 = parseExternalColorPresetJson(
      makeValidSeedJson({
        id: "fusion_tri",
        colorMode: "three",
        spec: "fusion",
        variant: "tonal_spot",
        seeds: ["#6750A4", "#E4906E", "#2E7D5B"],
        contrastLevel: -0.5,
      }),
    );
    expect(r3.ok).toBe(true);
    if (r3.ok) {
      expect(r3.theme.seeds).toEqual(["#6750A4", "#E4906E", "#2E7D5B"]);
      expect(r3.theme.darkScheme).toEqual(
        generateM3ColorScheme48({
          colorMode: "three", spec: "fusion", variant: "tonal_spot",
          seeds: ["#6750A4", "#E4906E", "#2E7D5B"], contrastLevel: -0.5, isDark: true,
        }),
      );
    }

    // Frozen 48+48
    const rf = parseExternalColorPresetJson(makeValidFrozenJson());
    expect(rf.ok).toBe(true);
    if (rf.ok) {
      expect(rf.theme.id).toBe("frozen_claude_copy");
      expect(rf.theme.spec).toBe("spec2025");
      expect(rf.theme.lightScheme).toEqual(THEME_PRESETS.claude.lightScheme);
      expect(rf.theme.darkScheme).toEqual(THEME_PRESETS.claude.darkScheme);
    }
  });

  it("T7: 超过 65536 UTF-8 bytes、60KB 深嵌套 JSON（10000 层不栈溢出）、语法错误 JSON 与非对象根节点一律 Fail-Closed", () => {
    const oversized = `{"pad":"${"a".repeat(65537)}"}`;
    const resLarge = parseExternalColorPresetJson(oversized);
    expect(resLarge.ok).toBe(false);
    if (!resLarge.ok) {
      expect(resLarge.errors.some((e) => e.code === "PAYLOAD_TOO_LARGE")).toBe(true);
    }

    // 多字节 UTF-8 字符按字节数计超 65536 同样拦截
    const utf8Oversized = `{"pad":"${"中".repeat(22000)}"}`;
    const resUtf8Large = parseExternalColorPresetJson(utf8Oversized);
    expect(resUtf8Large.ok).toBe(false);
    if (!resUtf8Large.ok) {
      expect(resUtf8Large.errors.some((e) => e.code === "PAYLOAD_TOO_LARGE")).toBe(true);
    }

    // 60KB 10,000 层嵌套 JSON：不得抛 RangeError 栈溢出，必须 Fail-Closed 返回 INVALID_JSON
    const deepNestedObj = `${'{"a":'.repeat(10000)}1${"}".repeat(10000)}`;
    expect(new TextEncoder().encode(deepNestedObj).length).toBeLessThanOrEqual(65536);
    const resDeepObj = parseExternalColorPresetJson(deepNestedObj);
    expect(resDeepObj.ok).toBe(false);
    if (!resDeepObj.ok) {
      expect(resDeepObj.errors.some((e) => e.code === "INVALID_JSON")).toBe(true);
    }

    const deepNestedArr = `{"a":${"[".repeat(10000)}1${"]".repeat(10000)}}`;
    expect(new TextEncoder().encode(deepNestedArr).length).toBeLessThanOrEqual(65536);
    const resDeepArr = parseExternalColorPresetJson(deepNestedArr);
    expect(resDeepArr.ok).toBe(false);
    if (!resDeepArr.ok) {
      expect(resDeepArr.errors.some((e) => e.code === "INVALID_JSON")).toBe(true);
    }

    for (const bad of ["{not json", "[]", "null", "123", '"hello"', ""]) {
      const res = parseExternalColorPresetJson(bad);
      expect(res.ok, `应拒绝非法载荷: ${bad}`).toBe(false);
      if (!res.ok) {
        expect(res.errors.some((e) => e.code === "INVALID_JSON")).toBe(true);
      }
    }
  });

  it("T8: 顶层与嵌套 __proto__ / constructor / prototype 及未知多余字段一律原子拦截且不污染原型", () => {
    const validStr = makeValidSeedJson();

    const topProto = `{"__proto__":{"polluted":true},${validStr.slice(1)}`;
    const rTopProto = parseExternalColorPresetJson(topProto);
    expect(rTopProto.ok).toBe(false);
    if (!rTopProto.ok) {
      expect(rTopProto.errors.some((e) => e.code === "FORBIDDEN_KEY")).toBe(true);
    }
    expect(({} as Record<string, unknown>).polluted).toBeUndefined();

    const nestedProto = makeValidFrozenJson().replace(
      '"light":{',
      '"light":{"constructor":{"evil":1},"prototype":{},',
    );
    const rNested = parseExternalColorPresetJson(nestedProto);
    expect(rNested.ok).toBe(false);
    if (!rNested.ok) {
      expect(rNested.errors.some((e) => e.code === "FORBIDDEN_KEY")).toBe(true);
    }

    const withExtraRootKey = makeValidSeedJson({ extraSneakyField: 123 });
    const rExtraRoot = parseExternalColorPresetJson(withExtraRootKey);
    expect(rExtraRoot.ok).toBe(false);
    if (!rExtraRoot.ok) {
      expect(rExtraRoot.errors.some((e) => e.code === "UNKNOWN_KEY")).toBe(true);
    }

    const frozenWithExtraSlot = JSON.stringify({
      schemaVersion: "mio.color.preset.v1",
      id: "extra_slot",
      name: "多槽测试",
      mode: "frozen",
      light: { ...THEME_PRESETS.claude.lightScheme, unexpectedSlot: "#112233" },
      dark: { ...THEME_PRESETS.claude.darkScheme },
    });
    const rExtraSlot = parseExternalColorPresetJson(frozenWithExtraSlot);
    expect(rExtraSlot.ok).toBe(false);
    if (!rExtraSlot.ok) {
      expect(rExtraSlot.errors.some((e) => e.code === "UNKNOWN_KEY")).toBe(true);
    }

    // id 为原型链保留字（constructor / prototype / __proto__）必须返回 FORBIDDEN_KEY
    for (const badId of ["constructor", "prototype", "__proto__"]) {
      const rBadId = parseExternalColorPresetJson(makeValidSeedJson({ id: badId }));
      expect(rBadId.ok, `应拦截保留字 id="${badId}"`).toBe(false);
      if (!rBadId.ok) {
        expect(rBadId.errors.some((e) => e.code === "FORBIDDEN_KEY")).toBe(true);
      }
    }
  });

  it("T9: name / id / 色槽中携带 CSS 注入、任意 HTML 标签（含 <img onerror>）与控制字符一律原子拦截", () => {
    const hostilePayloads = [
      makeValidSeedJson({ name: "Evil; background: url(https://evil.test/x.png)" }),
      makeValidSeedJson({ name: "Bad expression(alert(1))" }),
      makeValidSeedJson({ name: "<script>alert(1)</script>" }),
      makeValidSeedJson({ name: "<img src=x onerror=1>" }),
      makeValidSeedJson({ name: "Null\u0000Byte" }),
      makeValidSeedJson({ id: "bad;url(https://evil)" }),
      makeValidSeedJson({ seeds: ["#6750A4; color: red"] }),
      makeValidFrozenJson({
        light: {
          ...THEME_PRESETS.claude.lightScheme,
          primary: "url(https://evil.test/p.svg)",
        },
      }),
    ];

    for (const payload of hostilePayloads) {
      const res = parseExternalColorPresetJson(payload);
      expect(res.ok, `应拦截注入载荷: ${payload.slice(0, 80)}`).toBe(false);
      if (!res.ok) {
        expect(
          res.errors.some((e) => e.code === "CSS_INJECTION"),
          `应包含 CSS_INJECTION 错误码: ${JSON.stringify(res.errors)}`,
        ).toBe(true);
      }
    }
  });

  it("T10: 缺 1 槽（47/48）、contrastLevel 越界/非数、种子数不匹配、非法 (colorMode, spec) 与坏 schema/id/name 一律拒载", () => {
    // 1. frozen 少 1 槽 (47/48)
    const missingOneLight = { ...THEME_PRESETS.claude.lightScheme } as Record<string, string>;
    delete missingOneLight[COLOR_SCHEME_48_KEYS[47]];
    const rMissing = parseExternalColorPresetJson(
      JSON.stringify({
        schemaVersion: "mio.color.preset.v1",
        id: "missing_one",
        name: "缺一槽",
        mode: "frozen",
        light: missingOneLight,
        dark: { ...THEME_PRESETS.claude.darkScheme },
      }),
    );
    expect(rMissing.ok).toBe(false);
    if (!rMissing.ok) {
      expect(rMissing.errors.some((e) => e.code === "MISSING_SLOT")).toBe(true);
    }

    // 2. contrastLevel 越界 / 非数值
    for (const badContrast of [1.5, -1.01, "0.5", null]) {
      const r = parseExternalColorPresetJson(makeValidSeedJson({ contrastLevel: badContrast }));
      expect(r.ok).toBe(false);
      if (!r.ok) {
        expect(r.errors.some((e) => e.code === "OUT_OF_RANGE")).toBe(true);
      }
    }

    // 3. colorMode="one" 给 2 种子
    const rWrongSeeds = parseExternalColorPresetJson(
      makeValidSeedJson({ colorMode: "one", spec: "spec2025", seeds: ["#6750A4", "#E4906E"] }),
    );
    expect(rWrongSeeds.ok).toBe(false);
    if (!rWrongSeeds.ok) {
      expect(rWrongSeeds.errors.some((e) => e.code === "OUT_OF_RANGE")).toBe(true);
    }

    // 4. 非法 (colorMode, spec) 组合：("two", "spec2025"), ("three", "spec2026"), ("one", "fusion")
    for (const combo of [
      { colorMode: "two", spec: "spec2025", seeds: ["#6750A4", "#E4906E"] },
      { colorMode: "three", spec: "spec2026", seeds: ["#6750A4", "#E4906E", "#2E7D5B"] },
      { colorMode: "one", spec: "fusion", seeds: ["#6750A4"] },
    ]) {
      const r = parseExternalColorPresetJson(makeValidSeedJson(combo));
      expect(r.ok).toBe(false);
      if (!r.ok) {
        expect(r.errors.some((e) => e.code === "INVALID_MODE")).toBe(true);
      }
    }

    // 5. schemaVersion 错误 / id 格式错 / name 空串 / 色值非 #RRGGBB
    const rSchema = parseExternalColorPresetJson(makeValidSeedJson({ schemaVersion: "mio.color.preset.v2" }));
    expect(rSchema.ok).toBe(false);
    if (!rSchema.ok) expect(rSchema.errors.some((e) => e.code === "UNSUPPORTED_SCHEMA")).toBe(true);

    const rId = parseExternalColorPresetJson(makeValidSeedJson({ id: "UPPER_CASE_BAD" }));
    expect(rId.ok).toBe(false);
    if (!rId.ok) expect(rId.errors.some((e) => e.code === "INVALID_ID")).toBe(true);

    const rName = parseExternalColorPresetJson(makeValidSeedJson({ name: "   " }));
    expect(rName.ok).toBe(false);
    if (!rName.ok) expect(rName.errors.some((e) => e.code === "INVALID_NAME")).toBe(true);

    const rColor = parseExternalColorPresetJson(makeValidSeedJson({ seeds: ["#FFF"] }));
    expect(rColor.ok).toBe(false);
    if (!rColor.ok) expect(rColor.errors.some((e) => e.code === "INVALID_COLOR")).toBe(true);
  });
});
