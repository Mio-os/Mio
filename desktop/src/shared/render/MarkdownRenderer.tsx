import { memo, useMemo } from "react";
import { Streamdown } from "streamdown";
import { createCodePlugin, type ThemeInput } from "@streamdown/code";
import { createMathPlugin } from "@streamdown/math";
import { usePreferencesStore } from "@/store/preferencesStore";
import "./markdown.css";

/**
 * 100% 绑定 StylePack `--mio-code-*` CSS 变量的 Shiki 主题注册表（零静态 github-light/dark 十六进制色）：
 * 切主题、切明暗或切至 `dev_eink` 纯灰阶包时即时通过 CSS 变量重绘，零 Shiki 重初始化开销。
 */
export const MIO_SHIKI_THEME: ThemeInput = {
  name: "mio-stylepack",
  type: "dark",
  fg: "var(--mio-code-fallback)",
  bg: "transparent",
  tokenColors: [
    {
      scope: ["comment", "punctuation.definition.comment", "string.comment"],
      settings: { foreground: "var(--mio-code-comment)", fontStyle: "italic" },
    },
    {
      scope: [
        "keyword",
        "storage",
        "storage.type",
        "storage.modifier",
        "constant.language.null",
        "constant.language.undefined",
      ],
      settings: { foreground: "var(--mio-code-keyword)", fontStyle: "bold" },
    },
    {
      scope: ["constant.language.boolean"],
      settings: { foreground: "var(--mio-code-boolean)", fontStyle: "bold" },
    },
    {
      scope: ["string", "string.quoted", "string.template", "punctuation.definition.string"],
      settings: { foreground: "var(--mio-code-string)" },
    },
    {
      scope: ["constant.numeric", "constant.character", "constant.other"],
      settings: { foreground: "var(--mio-code-number)" },
    },
    {
      scope: ["entity.name.function", "support.function", "meta.function-call"],
      settings: { foreground: "var(--mio-code-function)" },
    },
    {
      scope: [
        "entity.name.type",
        "entity.name.class",
        "entity.name.interface",
        "entity.other.inherited-class",
        "support.type",
        "support.class",
      ],
      settings: { foreground: "var(--mio-code-class-name)" },
    },
    {
      scope: ["keyword.operator", "storage.type.function.arrow"],
      settings: { foreground: "var(--mio-code-operator)" },
    },
    {
      scope: ["punctuation", "meta.brace", "meta.delimiter"],
      settings: { foreground: "var(--mio-code-punctuation)" },
    },
    {
      scope: [
        "variable.other.property",
        "variable.other.object.property",
        "support.type.property-name",
        "meta.object-literal.key",
      ],
      settings: { foreground: "var(--mio-code-property)" },
    },
    {
      scope: ["variable", "variable.parameter", "variable.other.readwrite"],
      settings: { foreground: "var(--mio-code-variable)" },
    },
    {
      scope: ["entity.name.tag", "support.class.component", "meta.tag"],
      settings: { foreground: "var(--mio-code-tag)" },
    },
    {
      scope: ["entity.other.attribute-name"],
      settings: { foreground: "var(--mio-code-attr-name)" },
    },
    {
      scope: ["string.quoted.double.html", "string.quoted.single.html", "meta.attribute string"],
      settings: { foreground: "var(--mio-code-attr-value)" },
    },
  ],
};

export const mioCodePlugin = createCodePlugin({
  themes: [MIO_SHIKI_THEME, MIO_SHIKI_THEME],
});

const mathPlugin = createMathPlugin({ singleDollarTextMath: true });
const pluginsFull = { code: mioCodePlugin, math: mathPlugin };
const pluginsCodeOnly = { code: mioCodePlugin };

// 任何行内/块级 Markdown、LaTeX、HTML 触发字符（命中即走完整 Streamdown）
const PLAIN_PROSE_INLINE_TRIGGERS_RE = /[`*_#[\]|>$~\\<]/;
// GFM 自动链接（含裸邮箱、xmpp:）与 HTML 实体
const PLAIN_PROSE_LINK_OR_ENTITY_RE =
  /(?:https?:\/\/|\bwww\.|\bmailto:|\bxmpp:|[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}|&(?:#\d+|#x[0-9a-fA-F]+|[a-zA-Z][a-zA-Z0-9]+);)/i;
// 行首缩进代码块（4+空格或 0-3 空格+Tab）、无序/有序列表（含行尾空项）、Setext 标题（含单 =/-）与分隔线
const PLAIN_PROSE_BLOCK_LINE_RE =
  /^(?: {4}| {0,3}\t)[ \t]*\S|^[ \t]*(?:[-+]|\d{1,9}[.)])(?:[ \t]|$)|^[ \t]*(?:=+|-+)[ \t]*$|^[ \t]*(?:-[ \t]*){3,}$/m;
// CommonMark 双空格硬换行（行尾 2+ 空格接换行）
const PLAIN_PROSE_HARD_BREAK_RE = / {2,}\n/;

function normalizeLineEndings(content: string): string {
  return content.includes("\r") ? content.replace(/\r\n?/g, "\n") : content;
}

function checkPlainProseNormalized(content: string): string | null {
  if (!content) return null;
  // 先扫行内触发符：绝大多数 Markdown 正文在前几个字符即命中，免做整串 CRLF 替换拷贝。
  if (PLAIN_PROSE_INLINE_TRIGGERS_RE.test(content)) return null;
  const normalized = normalizeLineEndings(content);
  if (!normalized.trim()) return null;
  if (PLAIN_PROSE_LINK_OR_ENTITY_RE.test(normalized)) return null;
  if (PLAIN_PROSE_BLOCK_LINE_RE.test(normalized)) return null;
  if (PLAIN_PROSE_HARD_BREAK_RE.test(normalized)) return null;
  return normalized;
}

/**
 * 判断正文是否为纯自然段文本（零 Markdown / LaTeX / HTML / 自动链接 / 硬换行语法触发）：
 * 命中时可直接按空行切分为轻量 `<p>` 节点渲染，彻底绕过 Streamdown、Shiki 与 KaTeX 解析开销。
 */
export function isPlainProseText(content: string): boolean {
  return checkPlainProseNormalized(content) !== null;
}

function splitPlainProseParagraphs(normalized: string): string[] {
  return normalized
    .split(/\n[ \t]*\n+/)
    .map((p) => p.replace(/^\n+|\n+$/g, ""))
    .filter((p) => p.trim().length > 0);
}

interface MarkdownRendererProps {
  content: string;
  streaming?: boolean;
}

/**
 * 流式块级记忆化 Markdown 渲染器（响应设置页 Markdown / 公式开关与全局字体变量；纯散文走轻量快路径）。
 */
export const MarkdownRenderer = memo(function MarkdownRenderer({
  content,
  streaming = false,
}: MarkdownRendererProps) {
  const renderMarkdown = usePreferencesStore((s) => s.renderMarkdown);
  const renderLatex = usePreferencesStore((s) => s.renderLatex);
  const plainParagraphs = useMemo(() => {
    if (!renderMarkdown) return null;
    const normalized = checkPlainProseNormalized(content);
    return normalized !== null ? splitPlainProseParagraphs(normalized) : null;
  }, [renderMarkdown, content]);

  if (!renderMarkdown) {
    return (
      <div
        style={{
          fontFamily: "var(--mio-chat-font-family)",
          fontWeight: "var(--mio-chat-font-weight)" as never,
        }}
        className="mio-ink-assistant select-text whitespace-pre-wrap break-words text-[length:var(--mio-chat-font-size)] leading-[1.72]"
      >
        {content}
      </div>
    );
  }

  if (plainParagraphs !== null) {
    return (
      <div className="mio-markdown mio-ink-assistant" data-markdown-fast-path="plain">
        {plainParagraphs.map((paragraph, idx) => (
          <p key={idx}>{paragraph}</p>
        ))}
      </div>
    );
  }

  return (
    <div className="mio-markdown mio-ink-assistant" data-markdown-fast-path="streamdown">
      <Streamdown isAnimating={streaming} plugins={renderLatex ? pluginsFull : pluginsCodeOnly}>
        {content}
      </Streamdown>
    </div>
  );
});
