import { cleanup, render } from "@testing-library/react";
import { afterEach, describe, expect, it } from "vitest";
import { isPlainProseText, MarkdownRenderer } from "@/shared";
import { usePreferencesStore } from "@/store/preferencesStore";

afterEach(() => {
  cleanup();
  usePreferencesStore.setState({ renderMarkdown: true, renderLatex: true });
});

describe("Slice B: MarkdownRenderer 纯文本快路径（含全部 5 类边界反例）", () => {
  it("正例：多段中英文纯散文直走快路径，且快路径 <p> 保持默认 whitespace-normal（无 whitespace-pre-wrap）", () => {
    const prose = [
      "第一段：今天我们评估了 3 个方案（第 1 段说明），包括“方案A”、'方案B' 与 well-known 做法。",
      "段内单换行应与 Streamdown 一致走正常折行。",
      "",
      "Second paragraph: plain English prose with colons, numbers like 2026, and R&D notes!",
    ].join("\n");

    expect(isPlainProseText(prose)).toBe(true);

    const { container } = render(<MarkdownRenderer content={prose} />);
    const wrapper = container.querySelector('[data-markdown-fast-path="plain"]');
    expect(wrapper).not.toBeNull();
    const paragraphs = wrapper!.querySelectorAll("p");
    expect(paragraphs).toHaveLength(2);
    expect(paragraphs[0]).not.toHaveClass("whitespace-pre-wrap");
    expect(paragraphs[1]).not.toHaveClass("whitespace-pre-wrap");
    expect(paragraphs[0].textContent).toContain("第一段：今天我们评估了 3 个方案");
    expect(paragraphs[1].textContent).toBe(
      "Second paragraph: plain English prose with colons, numbers like 2026, and R&D notes!",
    );
  });

  const markdownFallbackCases: Array<[string, string]> = [
    ["inline code", "使用 `pnpm test` 运行单元测试"],
    ["fenced code", "```ts\nconst x = 1;\n```"],
    ["bold", "这是 **加粗** 文本"],
    ["italic", "这是 *斜体* 文本"],
    ["underscore emphasis", "这是 _斜体_ 文本"],
    ["heading", "# 一级标题"],
    ["markdown link", "查看 [官方文档](https://example.com)"],
    ["bare https url", "请访问 https://example.com/docs 获取详情"],
    ["bare http url", "测试地址 http://localhost:8080/health"],
    ["bare email autolink", "请联系 dev.team+mio@example.org 确认细节"],
    ["xmpp autolink", "可通过 xmpp:alice@example.com 联系"],
    ["table", "| 列1 | 列2 |\n| --- | --- |\n| a | b |"],
    ["blockquote", "> 这是一段引用文字"],
    ["inline math", "能量公式 $E = mc^2$ 很著名"],
    ["strikethrough", "这是 ~~删除线~~ 内容"],
    ["unordered dash list", "- 第一项\n- 第二项"],
    ["unordered plus list", "+ 第一项\n+ 第二项"],
    ["empty dash list item EOL", "-\n后续内容"],
    ["empty plus list item EOL", "+\n后续内容"],
    ["empty ordered list item EOL", "1.\n后续内容"],
    ["ordered dot list", "1. 第一步\n2. 第二步"],
    ["ordered paren list", "1) 第一步\n2) 第二步"],
    ["raw html", "<div>嵌入 HTML</div>"],
    ["latex backslash", "公式 \\frac{1}{2} 需要渲染"],
    ["horizontal rule", "上文\n\n---\n\n下文"],
    ["spaced thematic break", "上文\n\n- - -\n\n下文"],
    ["CRLF setext dash", "标题行\r\n---"],
    ["CRLF setext equals", "标题行\r\n==="],
    ["single equals setext", "标题行\n="],
    ["single dash setext", "标题行\n-"],
    ["4-space indented code", "    const indented = true;"],
    ["5-space indented code", "     const fiveSpaces = true;"],
    ["spaces-plus-tab indented code", "  \tconst tabAfterSpaces = true;"],
    ["CommonMark 2-space hard break", "第一行强制折行  \n第二行"],
    ["whitespace-only string", "   \n\t  \r\n  "],
    ["empty string", ""],
  ];

  it.each(markdownFallbackCases)(
    "反例：含 %s 必须回退完整 Streamdown，绝不误入纯文本快路径",
    (_label, sample) => {
      expect(isPlainProseText(sample)).toBe(false);
      const { container } = render(<MarkdownRenderer content={sample} />);
      expect(container.querySelector('[data-markdown-fast-path="plain"]')).toBeNull();
      expect(container.querySelector('[data-markdown-fast-path="streamdown"]')).not.toBeNull();
    },
  );
});
