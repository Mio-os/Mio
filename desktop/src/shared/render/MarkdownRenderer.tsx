import { memo, useMemo, useRef } from "react";
import { Streamdown } from "streamdown";
import { code } from "@streamdown/code";
import { createMathPlugin } from "@streamdown/math";
import { usePreferencesStore } from "@/store/preferencesStore";
import "./markdown.css";

const mathPlugin = createMathPlugin({ singleDollarTextMath: true });
const pluginsFull = { code, math: mathPlugin };
const pluginsCodeOnly = { code };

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

/**
 * 判断正文是否为纯自然段文本（零 Markdown / LaTeX / HTML / 自动链接 / 硬换行语法触发）：
 * 命中时可直接按空行切分为轻量 `<p>` 节点渲染，彻底绕过 Streamdown、Shiki 与 KaTeX 解析开销。
 */
export function isPlainProseText(content: string): boolean {
  if (!content) return false;
  // 先扫行内触发符：绝大多数 Markdown 正文在前几个字符即命中，免做整串 CRLF 替换拷贝。
  if (PLAIN_PROSE_INLINE_TRIGGERS_RE.test(content)) return false;
  const normalized = normalizeLineEndings(content);
  if (!normalized.trim()) return false;
  if (PLAIN_PROSE_LINK_OR_ENTITY_RE.test(normalized)) return false;
  if (PLAIN_PROSE_BLOCK_LINE_RE.test(normalized)) return false;
  if (PLAIN_PROSE_HARD_BREAK_RE.test(normalized)) return false;
  return true;
}

function splitPlainProseParagraphs(content: string): string[] {
  return normalizeLineEndings(content)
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
  // 记录首次命中的行内 Markdown 触发符坐标：流式纯追加期间 O(1) 确认仍为非纯散文，避免每 token 重扫全文。
  const inlineTriggerIdxRef = useRef(-1);
  const plainParagraphs = useMemo(() => {
    if (!renderMarkdown) return null;
    const prevIdx = inlineTriggerIdxRef.current;
    if (prevIdx >= 0 && prevIdx < content.length && PLAIN_PROSE_INLINE_TRIGGERS_RE.test(content[prevIdx])) {
      return null;
    }
    const triggerMatch = PLAIN_PROSE_INLINE_TRIGGERS_RE.exec(content);
    if (triggerMatch) {
      inlineTriggerIdxRef.current = triggerMatch.index;
      return null;
    }
    inlineTriggerIdxRef.current = -1;
    return isPlainProseText(content) ? splitPlainProseParagraphs(content) : null;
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
