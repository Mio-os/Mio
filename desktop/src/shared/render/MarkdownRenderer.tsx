import { memo } from "react";
import { Streamdown } from "streamdown";
import { code } from "@streamdown/code";
import { createMathPlugin } from "@streamdown/math";
import { usePreferencesStore } from "@/store/preferencesStore";
import "./markdown.css";

const mathPlugin = createMathPlugin({ singleDollarTextMath: true });
const pluginsFull = { code, math: mathPlugin };
const pluginsCodeOnly = { code };

interface MarkdownRendererProps {
  content: string;
  streaming?: boolean;
}

/**
 * 流式块级记忆化 Markdown 渲染器（响应设置页 Markdown / 公式开关与全局字体变量）。
 */
export const MarkdownRenderer = memo(function MarkdownRenderer({
  content,
  streaming = false,
}: MarkdownRendererProps) {
  const renderMarkdown = usePreferencesStore((s) => s.renderMarkdown);
  const renderLatex = usePreferencesStore((s) => s.renderLatex);

  if (!renderMarkdown) {
    return (
      <div className="mio-ink-assistant whitespace-pre-wrap break-words text-[var(--mio-chat-font-size)] leading-[1.72]">
        {content}
      </div>
    );
  }

  return (
    <div className="mio-markdown mio-ink-assistant">
      <Streamdown isAnimating={streaming} plugins={renderLatex ? pluginsFull : pluginsCodeOnly}>
        {content}
      </Streamdown>
    </div>
  );
});
