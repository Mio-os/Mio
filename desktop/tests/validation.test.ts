import { describe, expect, it } from "vitest";
import {
  formatSingleLineSummary,
  validateHttpUrl,
  validateOptionalHttpUrl,
  validateRegexPattern,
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

  it("formatSingleLineSummary 保持短回复完整并折叠空白", () => {
    expect(formatSingleLineSummary("[Mio-Mock 回复]\n你好，服务连通正常！")).toBe(
      "[Mio-Mock 回复] 你好，服务连通正常！",
    );
    expect(formatSingleLineSummary("   ")).toBe("");
    const long = "a".repeat(150);
    expect(formatSingleLineSummary(long, 120)).toBe(`${"a".repeat(120)}…`);
  });
});
