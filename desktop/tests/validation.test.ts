import { describe, expect, it } from "vitest";
import { parseCodexPetManifest, parseMioPetManifest } from "@/features/pets/core/petPackSpec";
import { parseComfyWorkflowOrFallback } from "@/features/provider/ComfyWorkflowFieldset";
import {
  formatSingleLineSummary,
  parseAndValidateKnowledgeConfig,
  validateCronExpression,
  validateHttpUrl,
  validateMemoryFileName,
  validateOptionalHttpUrl,
  validateRegexPattern,
  validateSkillEntryRelPath,
  validateSkillName,
  validateWebSearchInstanceUrl,
  validateContainerEntryName,
} from "@/shared";

describe("shared/validation 表单校验原语（正反例边界）", () => {
  it("validateHttpUrl / validateOptionalHttpUrl 放行合法边界并拦截各类非法 URL", () => {
    // 正例边界
    expect(validateHttpUrl("https://api.openai.com/v1")).toBeNull();
    expect(validateHttpUrl("  http://127.0.0.1:18080/v1  ")).toBeNull();
    expect(validateHttpUrl("http://localhost:3100/mcp", "MCP 服务 URL")).toBeNull();
    expect(validateHttpUrl("http://[::1]:8080/v1")).toBeNull();
    expect(validateOptionalHttpUrl("")).toBeNull();
    expect(validateOptionalHttpUrl("   ")).toBeNull();
    expect(validateOptionalHttpUrl("https://api.deepseek.com/v1")).toBeNull();

    // 反例拦截
    expect(validateHttpUrl("")).toContain("请填写 Base URL");
    expect(validateHttpUrl("   ")).toContain("请填写 Base URL");
    expect(validateHttpUrl("bad-url", "MCP 服务 URL")).toContain("MCP 服务 URL 格式无效");
    expect(validateHttpUrl("not-a-valid-url")).toContain("Base URL 格式无效");
    expect(validateHttpUrl("not-a-url-at-all")).toContain("Base URL 格式无效");
    expect(validateHttpUrl("ftp://example.com/v1")).toContain("仅支持 http:// 或 https://");
    expect(validateHttpUrl("http://")).toContain("Base URL 格式无效");
    expect(validateHttpUrl("https://api.openai.com/v1 bad")).toContain("不能包含空格");
    expect(validateOptionalHttpUrl("not-a-valid-url")).toContain("Base URL 格式无效");
  });

  it("validateWebSearchInstanceUrl 区分 SEARXNG 必填与其他引擎可选并拦截非法地址", () => {
    // 正例边界
    expect(validateWebSearchInstanceUrl("SEARXNG", "  https://searx.example.com  ")).toBeNull();
    expect(validateWebSearchInstanceUrl("SEARXNG", "http://127.0.0.1:8080")).toBeNull();
    expect(validateWebSearchInstanceUrl("SEARXNG", "http://localhost:8080/search")).toBeNull();
    expect(validateWebSearchInstanceUrl("SEARXNG", "http://[::1]:8080")).toBeNull();
    for (const engine of ["ZHIPU", "BRAVE", "EXA", "DEEPSEEK"]) {
      expect(validateWebSearchInstanceUrl(engine, "")).toBeNull();
      expect(validateWebSearchInstanceUrl(engine, "   ")).toBeNull();
      expect(validateWebSearchInstanceUrl(engine, "https://proxy.example.com/search")).toBeNull();
    }

    // 反例拦截
    expect(validateWebSearchInstanceUrl("SEARXNG", "")).toBe("请填写 SearXNG 实例地址");
    expect(validateWebSearchInstanceUrl("SEARXNG", "   ")).toBe("请填写 SearXNG 实例地址");
    expect(validateWebSearchInstanceUrl("SEARXNG", "invalid-url")).toBe(
      "SearXNG 实例地址 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
    );
    expect(validateWebSearchInstanceUrl("SEARXNG", "ftp://searx.example.com")).toBe(
      "SearXNG 实例地址 格式无效：仅支持 http:// 或 https:// 协议（当前为 ftp://）",
    );
    expect(validateWebSearchInstanceUrl("SEARXNG", "https://a b.com")).toBe(
      "SearXNG 实例地址 格式无效：不能包含空格或换行",
    );
    expect(validateWebSearchInstanceUrl("SEARXNG", "http://")).toContain(
      "SearXNG 实例地址 格式无效",
    );
    for (const engine of ["ZHIPU", "BRAVE", "EXA", "DEEPSEEK"]) {
      expect(validateWebSearchInstanceUrl(engine, "invalid-url")).toBe(
        "搜索引擎实例地址 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
      );
    }
  });

  it("validateRegexPattern 放行合法 /pattern/flags 与裸模式，拦截非法语法与非法标志", () => {
    // 正例边界
    expect(validateRegexPattern("/<think>[\\s\\S]*?<\\/think>/gi")).toBeNull();
    expect(validateRegexPattern("\\d+")).toBeNull();
    expect(validateRegexPattern("/foo/gimsu")).toBeNull();
    expect(validateRegexPattern("/bar/")).toBeNull();

    // 反例拦截
    expect(validateRegexPattern("")).toContain("不能为空");
    expect(validateRegexPattern("   ")).toContain("不能为空");
    expect(validateRegexPattern("[unclosed(")).toContain("语法错误");
    expect(validateRegexPattern("/[unclosed(/g")).toContain("语法错误");
    expect(validateRegexPattern("/abc/z")).toContain("不支持的标志");
    expect(validateRegexPattern("/abc/gg")).toContain("修饰符重复");
    expect(validateRegexPattern("//")).toContain("不能为空");
  });

  it("validateSkillName / validateSkillEntryRelPath 拦截路径穿越与非 kebab-case 并放行合法边界", () => {
    // 正例
    expect(validateSkillName("qa-wave3-skill")).toBeNull();
    expect(validateSkillName("a")).toBeNull();
    expect(validateSkillName("a".repeat(64))).toBeNull();
    expect(validateSkillEntryRelPath("scripts/run.py", "file")).toBeNull();
    expect(validateSkillEntryRelPath("notes.md", "file")).toBeNull();

    // 反例
    expect(validateSkillName("")).toContain("请填写技能名称");
    expect(validateSkillName("../evil-path")).toContain("kebab-case");
    expect(validateSkillName("Bad_Skill")).toContain("kebab-case");
    expect(validateSkillName("Bad Name")).toContain("kebab-case");
    expect(validateSkillName("bundled")).toContain("bundled");
    expect(validateSkillName("a".repeat(65))).toContain("64");
    expect(validateSkillEntryRelPath("../escape.py", "file")).toContain("上级路径");
    expect(validateSkillEntryRelPath("sub\\a.py", "file")).toContain("反斜杠");
    expect(validateSkillEntryRelPath("C:a.py", "file")).toContain("盘符");
  });

  it("parseAndValidateKnowledgeConfig 严禁静默夹紧并精确放行合法边界", () => {
    // 正例边界
    expect(
      parseAndValidateKnowledgeConfig({ name: "知识库", topK: "1", threshold: "0", dimensions: "" }),
    ).toEqual({
      ok: true,
      values: { name: "知识库", topK: 1, threshold: 0, dimensions: null },
      errors: {},
    });
    expect(
      parseAndValidateKnowledgeConfig({
        name: "标准库",
        topK: "50",
        threshold: "1",
        dimensions: "1536",
      }),
    ).toEqual({
      ok: true,
      values: { name: "标准库", topK: 50, threshold: 1, dimensions: 1536 },
      errors: {},
    });

    // 反例拦截：负维度、0 维度、越界 TopK/阈值、空串均不静默 clamp
    const badAll = parseAndValidateKnowledgeConfig({
      name: "  ",
      topK: "-5",
      threshold: "9.9",
      dimensions: "-10",
    });
    expect(badAll.ok).toBe(false);
    if (!badAll.ok) {
      expect(badAll.errors.name).toContain("请填写知识库名称");
      expect(badAll.errors.topK).toContain("1 到 50");
      expect(badAll.errors.threshold).toContain("0 到 1");
      expect(badAll.errors.dimensions).toContain("1 到 65536");
    }

    const zeroDim = parseAndValidateKnowledgeConfig({
      name: "KB",
      topK: "5",
      threshold: "0.5",
      dimensions: "0",
    });
    expect(zeroDim.ok).toBe(false);
    if (!zeroDim.ok) {
      expect(zeroDim.errors.dimensions).toContain("正整数");
    }

    const emptyNums = parseAndValidateKnowledgeConfig({
      name: "KB",
      topK: "",
      threshold: "",
      dimensions: "",
    });
    expect(emptyNums.ok).toBe(false);
    if (!emptyNums.ok) {
      expect(emptyNums.errors.topK).toContain("请填写召回 TopK");
      expect(emptyNums.errors.threshold).toContain("请填写相似度阈值");
    }
  });

  it("validateMemoryFileName / validateContainerEntryName 拦截路径穿越与控制字符并放行合法名", () => {
    // 正例
    expect(validateMemoryFileName("coding-style.md")).toBeNull();
    expect(validateMemoryFileName("用户偏好.md")).toBeNull();
    expect(validateMemoryFileName("x".repeat(128))).toBeNull();
    expect(validateContainerEntryName("hello.py", "file")).toBeNull();
    expect(validateContainerEntryName(".env", "file")).toBeNull();
    expect(validateContainerEntryName("scripts", "dir")).toBeNull();

    // 反例
    for (const bad of ["", "   ", ".", "..", "../evil.md", "a/b.md", "a\\b.md", ".hidden", "C:a.md", "a\nb.md"]) {
      expect(validateMemoryFileName(bad)).not.toBeNull();
    }
    expect(validateMemoryFileName("x".repeat(129))).toContain("128");

    for (const bad of ["", "   ", ".", "..", "../escape.py", "sub/a.py", "sub\\a.py", "C:a.py", "a\0b.py"]) {
      expect(validateContainerEntryName(bad, "file")).not.toBeNull();
    }
    expect(validateContainerEntryName("../escape", "dir")).toContain("文件夹名非法");
  });

  it("validateCronExpression 与 Rust CronExpr::parse 对齐拦截非法表达式并放行合法 5 段 Cron", () => {
    // 正例边界
    expect(validateCronExpression("*/15 * * * *")).toBeNull();
    expect(validateCronExpression("0 9 * * 1-5")).toBeNull();
    expect(validateCronExpression("0,30 8-18/2 1 1,6 0,7")).toBeNull();

    // 反例拦截
    expect(validateCronExpression("")).toContain("请填写 5 段 Cron 表达式");
    expect(validateCronExpression("invalid-cron")).toBe(
      "Cron 表达式必须是 5 段（分 时 日 月 周）：invalid-cron",
    );
    expect(validateCronExpression("60 * * * *")).toContain("越界");
    expect(validateCronExpression("*/0 * * * *")).toContain("步长");
    expect(validateCronExpression("0 25 * * *")).toContain("越界");
  });

  it("formatSingleLineSummary 保持短回复完整并折叠空白", () => {
    expect(formatSingleLineSummary("[Mio-Mock 回复]\n你好，服务连通正常！")).toBe(
      "[Mio-Mock 回复] 你好，服务连通正常！",
    );
    expect(formatSingleLineSummary("   ")).toBe("");
    const long = "a".repeat(150);
    expect(formatSingleLineSummary(long, 120)).toBe(`${"a".repeat(120)}…`);
  });

  it("parseComfyWorkflowOrFallback / pet manifest parsers throw readable Chinese errors on malformed JSON or arrays", () => {
    expect(() => parseComfyWorkflowOrFallback("{bad json", null)).toThrow("工作流 JSON 格式无效");
    expect(() => parseComfyWorkflowOrFallback("[1,2,3]", null)).toThrow("工作流必须是 JSON 对象");
    expect(parseComfyWorkflowOrFallback("{}", null)).toBeNull();

    const emptyFiles = new Set<string>();
    expect(() => parseMioPetManifest("{bad", emptyFiles)).toThrow("manifest.json 格式无效");
    expect(() => parseMioPetManifest("[1,2]", emptyFiles)).toThrow("manifest.json 格式无效");
    expect(() => parseCodexPetManifest("{bad", emptyFiles)).toThrow("pet.json 格式无效");
    expect(() => parseCodexPetManifest("[1,2]", emptyFiles)).toThrow("pet.json 格式无效");
  });
});
